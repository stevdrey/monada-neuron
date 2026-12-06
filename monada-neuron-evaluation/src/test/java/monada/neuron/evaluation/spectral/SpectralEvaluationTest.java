package monada.neuron.evaluation.spectral;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Dft2d;
import monada.neuron.visual.ImageChannel;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.Result;
import monada.neuron.visual.Spectrum2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #148: hypothesis H-S1 of contract {@code visual-geometry/1} on every RGB image of {@code visual-fixtures/1},
 * and the reconstructions on train and validation.
 *
 * <p>This file reads every split, the test split included, for H-S1 only, because its checks are lossless: they select
 * nothing and score no fitted parameter (Section 8.10). The reconstructions read train and validation only.
 */
class SpectralEvaluationTest {

    private static SpectralEvaluation evaluation;
    private static List<SpectralEvaluation.ImageCase> cases;
    private static List<SpectralEvaluation.Evaluated> evaluated;

    @BeforeAll
    static void evaluateEveryImage() {
        evaluation = new SpectralEvaluation();
        cases = evaluation.cases(VisualFixtureCorpus.open().loadEverySplitForLosslessChecks());
        evaluated = evaluation.evaluate(cases);
    }

    @Test
    void hS1HoldsOnEveryPlaneOfEveryImageOfEverySplit() {
        assertEquals(96, evaluated.size(), "48 RGB ids at 32 and 64");
        for (SpectralEvaluation.Evaluated e : evaluated) {
            SpectralEvaluation.Lossless l = e.lossless();
            assertAll(e.imageCase().label(),
                    () -> assertTrue(l.worstRoundTrip() <= 1, "round trip " + l.worstRoundTrip()),
                    () -> assertTrue(l.worstImaginary() <= 1, "imaginary " + l.worstImaginary()),
                    () -> assertTrue(l.worstParseval() <= SpectralEvaluation.PARSEVAL_TOLERANCE, "Parseval"),
                    () -> assertTrue(l.bytesIdentical(), "re encoded bytes"),
                    () -> assertTrue(l.worstGold() <= 1, "exact bins " + l.worstGold()),
                    () -> assertTrue(l.worstReference() <= 1, "reference " + l.worstReference()),
                    () -> assertTrue(l.dominantPairHolds(), "tone pair"),
                    () -> assertTrue(l.holds()));
        }
    }

    @Test
    void theExactBinGoldAndTheReferenceAreActuallyExercised() {
        int gold = evaluated.stream().mapToInt(e -> e.lossless().goldPlanes()).sum();
        int reference = evaluated.stream().mapToInt(e -> e.lossless().referencePlanes()).sum();

        // Section 8.9: 4 flat, 3 impulse, c-tone-06, 4 checkerboards, 6 channel probes; four planes each, two sizes.
        assertEquals(18 * 4 * 2, gold);
        // 8 tones and 4 steps, four planes each, two sizes.
        assertEquals(12 * 4 * 2, reference);
    }

    @Test
    void theGoldTablesHaveTheSectionEightNineBinCounts() {
        int n = 32;
        double[] re = new double[n * n];
        re[0] = n * n;
        Spectrum2D flatWhite = ok(Spectrum2D.of(n, n, re, new double[n * n], ColorSpace.SRGB, ImageChannel.R));

        assertAll(
                () -> assertEquals(1, evaluation.gold("c-flat-02", ImageChannel.R, n).size()),
                () -> assertEquals(0, evaluation.gold("c-flat-01", ImageChannel.G, n).size()),
                () -> assertEquals(n * n, evaluation.gold("c-imp-02", ImageChannel.B, n).size()),
                () -> assertEquals(n * n / 2, evaluation.gold("c-imp-03", ImageChannel.R, n).size()),
                () -> assertEquals(2 * 2 + 1, evaluation.gold("c-chk-02", ImageChannel.R, n).size()),
                () -> assertEquals(8 * 8 + 1, evaluation.gold("c-chk-04", ImageChannel.R, n).size()),
                () -> assertEquals(null, evaluation.gold("c-step-01", ImageChannel.R, n)),
                () -> assertEquals(n * n, flatWhite.re(0, 0)));
    }

    @Test
    void theGoldAndReferenceChecksFlagAPerturbedSpectrum() {
        int n = 32;
        double tolerance = 1e-12 * n * n;
        Map<Integer, double[]> white = evaluation.gold("c-flat-02", ImageChannel.R, n);
        double[] exact = new double[n * n];
        exact[0] = n * n;
        double[] offDc = exact.clone();
        offDc[0] += 1e-6;
        double[] extraBin = exact.clone();
        extraBin[1] = 1e-6;

        SplittableRandom random = new SplittableRandom(148);
        double[] samples = new double[64];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = random.nextDouble();
        }
        ImagePlane plane = ok(ImagePlane.of(8, 8, samples, ColorSpace.SRGB));
        Spectrum2D reference = ok(new Dft2d().forward(plane, ImageChannel.R));
        double[] shifted = reference.re();
        shifted[9] += 1e-6;
        Spectrum2D perturbed = ok(Spectrum2D.of(8, 8, shifted, reference.im(), ColorSpace.SRGB, ImageChannel.R));
        double referenceTolerance = 1e-12 * 8 * 8;

        assertAll(
                () -> assertTrue(evaluation.goldError(spectrum(n, exact), white) / tolerance <= 1, "exact DC"),
                () -> assertTrue(evaluation.goldError(spectrum(n, offDc), white) / tolerance > 1, "DC off by 1e-6"),
                () -> assertTrue(evaluation.goldError(spectrum(n, extraBin), white) / tolerance > 1,
                        "an unlisted bin must be zero"),
                () -> assertTrue(evaluation.referenceError(plane, reference) / referenceTolerance <= 1, "reference"),
                () -> assertTrue(evaluation.referenceError(plane, perturbed) / referenceTolerance > 1,
                        "one part off by 1e-6"));
    }

    private Spectrum2D spectrum(int n, double[] re) {
        return ok(Spectrum2D.of(n, n, re, new double[n * n], ColorSpace.SRGB, ImageChannel.R));
    }

    @Test
    void theTruncationKeepsAtMostKRealsCountingPairsTwiceAndSelfConjugateBinsOnce() {
        int n = 8;
        double[] re = new double[n * n];
        double[] im = new double[n * n];
        re[0] = 10;            // DC, self conjugate: 1 real
        re[4] = 9;             // (4, 0), Nyquist, self conjugate: 1 real
        re[1] = 8;             // (1, 0) and its mirror (7, 0): 2 reals
        re[7] = 8;
        re[9] = 7;             // (1, 1) and (7, 7): 2 reals, would reach 6 > K
        re[63] = 7;
        re[2] = 1;             // (2, 0) and (6, 0)
        re[6] = 1;
        Spectrum2D spectrum = ok(Spectrum2D.of(n, n, re, im, ColorSpace.LINEAR, ImageChannel.R));
        boolean[] keep = evaluation.truncation(spectrum, 5);

        assertAll(
                () -> assertTrue(keep[0]),
                () -> assertTrue(keep[4]),
                () -> assertTrue(keep[1] && keep[7], "a pair is kept with its mirror"),
                () -> assertFalse(keep[9] || keep[63], "a pair that would pass K is dropped"),
                () -> assertFalse(keep[2] || keep[6], "4 reals used, a pair needs 2 of the 1 left"));
    }

    @Test
    void reconstructionsRefuseTheTestSplitAndKeepPhaseBetterThanTheyDestroyIt() {
        SpectralEvaluation.ImageCase test = cases.stream().filter(c -> c.split() == FixtureSplit.TEST).findFirst()
                .orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> evaluation.lossy(test));
        assertThrows(IllegalArgumentException.class,
                () -> new SpectralEvaluation.ImageCase(test.fixture(), FixtureSplit.TRAIN),
                "a test split fixture cannot be relabelled to reach the reconstructions");

        SpectralEvaluation.ImageCase step = cases.stream()
                .filter(c -> c.label().equals("c-step-01@32")).findFirst().orElseThrow();
        SpectralEvaluation.Lossy lossy = evaluation.lossy(step);
        assertAll(
                () -> assertEquals(SpectralEvaluation.LOSSLESS_PSNR, lossy.fullPsnr()),
                () -> assertEquals(0.0, lossy.fullRmse()),
                () -> assertTrue(lossy.keptReals() <= 3 * 32 * 32 / 8),
                () -> assertTrue(lossy.truncatedPsnr() > lossy.truncatedMagnitudePsnr(), lossy.toString()),
                () -> assertTrue(lossy.magnitudeOnlyPsnr() < SpectralEvaluation.PSNR_BAR, lossy.toString()));
    }

    @Test
    void anyFailedMeasurementRefutesTheImage() {
        SpectralEvaluation.Lossless good = new SpectralEvaluation.Lossless(0, 0, 0, true, 0, 0, 0, 0, true);
        assertTrue(good.holds());
        assertAll(
                () -> assertFalse(new SpectralEvaluation.Lossless(2e-9, 0, 0, true, 0, 0, 0, 0, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 1.01, 0, true, 0, 0, 0, 0, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 0, 1.01, true, 0, 0, 0, 0, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 0, 0, false, 0, 0, 0, 0, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 0, 0, true, 1, 1.01, 0, 0, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 0, 0, true, 0, 0, 1, 1.01, true).holds()),
                () -> assertFalse(new SpectralEvaluation.Lossless(0, 0, 0, true, 0, 0, 0, 0, false).holds()));
    }

    @Test
    void theRunnerWritesItsReportAndExitsZeroWhenHS1Holds(@TempDir Path directory) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = new SpectralRunner().execute(new String[] {"--output-dir", directory.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        String report = Files.readString(directory.resolve("report.md"));

        assertAll(
                () -> assertEquals(0, status, err.toString(StandardCharsets.UTF_8)),
                () -> assertTrue(report.contains("| H-S1 | HOLDS: 96 of 96 images, four planes each; determinism exact"),
                        report.lines().limit(12).toList().toString()),
                () -> assertTrue(report.contains("(H-S3)")),
                () -> assertTrue(Files.readString(directory.resolve("digest.txt")).strip().matches("[0-9a-f]{64}")),
                () -> assertTrue(Files.exists(directory.resolve("latency.md"))),
                () -> assertEquals(2, new SpectralRunner().execute(new String[] {"--output"}, new PrintStream(out),
                        new PrintStream(err))));
    }

    private static <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError("rejected: " + rejected);
        };
    }
}
