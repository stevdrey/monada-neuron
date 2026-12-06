package monada.neuron.evaluation.spectral;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Haar2d;
import monada.neuron.visual.ImageChannel;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.Result;
import monada.neuron.visual.WaveletPyramid2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #149: hypothesis H-S2 of contract {@code visual-geometry/1} on every RGB image of {@code visual-fixtures/1},
 * and the comparison with DFT2D on train and validation.
 *
 * <p>This file reads every split, the test split included, for H-S2 only, because its checks are lossless: they select
 * nothing and score no fitted parameter (Section 8.10). The comparison reads train and validation only.
 */
class WaveletEvaluationTest {

    private static WaveletEvaluation evaluation;
    private static List<SpectralEvaluation.ImageCase> cases;
    private static List<WaveletEvaluation.Evaluated> evaluated;

    @BeforeAll
    static void evaluateEveryImage() {
        evaluation = new WaveletEvaluation();
        cases = evaluation.cases(VisualFixtureCorpus.open().loadEverySplitForLosslessChecks());
        evaluated = evaluation.evaluate(cases);
    }

    @Test
    void hS2HoldsOnEveryPlaneOfEveryImageOfEverySplit() {
        assertEquals(96, evaluated.size(), "48 RGB ids at 32 and 64");
        for (WaveletEvaluation.Evaluated e : evaluated) {
            WaveletEvaluation.Lossless l = e.lossless();
            assertAll(e.imageCase().label(),
                    () -> assertTrue(l.worstRoundTrip() <= 1, "round trip " + l.worstRoundTrip()),
                    () -> assertTrue(l.worstEnergy() <= WaveletEvaluation.ENERGY_TOLERANCE, "energy"),
                    () -> assertTrue(l.bytesIdentical(), "re encoded bytes"),
                    () -> assertTrue(l.worstGold() <= 1, "subband gold " + l.worstGold()),
                    () -> assertTrue(l.firstDetailHolds(), "first non zero detail"),
                    () -> assertTrue(l.channelsIndependent(), "channels"),
                    () -> assertTrue(l.holds()));
        }
    }

    @Test
    void theSubbandGoldIsActuallyExercised() {
        int planes = evaluated.stream().mapToInt(e -> e.lossless().goldPlanes()).sum();
        // Color planes: 3 impulse, 3 step (c-step-04 has none), 4 checkerboard, 4 flat, 6 channel probes, 3 constant
        // degenerate ids and c-grad-06's flat red: 24 ids, three planes each. Alpha planes: every id but the 8 shape
        // renders, c-grad-06 and c-deg-05: 38 ids. Two sizes.
        assertEquals((24 * 3 + 38) * 2, planes);
    }

    @Test
    void theGoldFlagsAPerturbedCoefficientAndAMissingFirstDetail() {
        int n = 32;
        WaveletEvaluation.Gold impulse = evaluation.gold("c-imp-02", ImageChannel.R, n);
        double[] samples = new double[n * n];
        samples[0] = 1;
        WaveletPyramid2D exact = ok(new Haar2d(5).forward(ok(ImagePlane.of(n, n, samples, ColorSpace.SRGB)),
                ImageChannel.R));
        double[] coefficients = exact.coefficients();
        coefficients[n * n - 1] = 1e-9;     // a level 1 HH coefficient far from the impulse
        WaveletPyramid2D perturbed = ok(WaveletPyramid2D.of(n, n, 5, coefficients, ColorSpace.SRGB, ImageChannel.R));
        WaveletEvaluation.Gold step = evaluation.gold("c-step-02", ImageChannel.G, n);
        WaveletPyramid2D flat = ok(new Haar2d(5).forward(ok(ImagePlane.of(n, n, new double[n * n], ColorSpace.SRGB)),
                ImageChannel.G));

        assertAll(
                () -> assertTrue(impulse.error(exact) / WaveletEvaluation.EXACT <= 1, "exact impulse"),
                () -> assertTrue(impulse.error(perturbed) / WaveletEvaluation.EXACT > 1, "an extra coefficient"),
                () -> assertTrue(step.error(flat) <= WaveletEvaluation.EXACT, "a flat plane has the zero levels"),
                () -> assertFalse(step.firstDetailHolds(flat), "but not the first non zero HL"),
                () -> assertNull(evaluation.gold("c-step-04", ImageChannel.R, n)),
                () -> assertNull(evaluation.gold("c-shp-02", ImageChannel.A, n)),
                () -> assertNull(evaluation.gold("c-tone-01", ImageChannel.B, n)));
    }

    @Test
    void theHaarTruncationKeepsTheKLargestMagnitudesWithTiesByIndex() {
        double[] kept = evaluation.truncation(new double[] {0.5, -3, 2, -2, 0, 1}, 3);
        assertArrayEquals(new double[] {0, -3, 2, -2, 0, 0}, kept);
        assertArrayEquals(new double[] {0, -3, 0, 0, 0, 0}, evaluation.truncation(new double[] {0, -3, 0, 0, 0, 0}, 4));
        // A tie at the cut off: equal magnitudes are kept in ascending index order.
        assertArrayEquals(new double[] {1, 0, 0}, evaluation.truncation(new double[] {1, -1, 1}, 1));
        assertArrayEquals(new double[] {1, -1, 0}, evaluation.truncation(new double[] {1, -1, 1}, 2));
        assertArrayEquals(new double[] {0, 2, -2, 0}, evaluation.truncation(new double[] {1, 2, -2, 2}, 2));
        assertEquals(2, evaluation.realsForShare(new double[] {0.01, 3, 0, 4}), "9 + 16 of 25.0001");
        assertEquals(0, evaluation.realsForShare(new double[4]), "silence needs no coefficient");
        // Mixed costs: one self conjugate bin of energy 5 (1 real), pairs of energy 6 and 4 (2 reals each).
        // Target 5: the bin alone (1 real); ranking by energy would take the larger pair first (2 reals).
        assertEquals(1, evaluation.fewestReals(List.of(5.0), List.of(6.0, 4.0), 5));
        // Target 9: the bin and the larger pair (3 reals) beat both pairs (4 reals).
        assertEquals(3, evaluation.fewestReals(List.of(5.0), List.of(6.0, 4.0), 9));
        // Target 14.985 (99.9 % of 15): everything is needed, 5 reals.
        assertEquals(5, evaluation.fewestReals(List.of(5.0), List.of(6.0, 4.0), 0.999 * 15));
        assertEquals(0, evaluation.fewestReals(List.of(), List.of(), 0));
    }

    @Test
    void theComparisonRefusesTheTestSplitAndMatchesTheDftEvaluationOfIssue148() {
        SpectralEvaluation.ImageCase test = cases.stream().filter(c -> c.split() == FixtureSplit.TEST).findFirst()
                .orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> evaluation.lossy(test));

        SpectralEvaluation.ImageCase step = cases.stream()
                .filter(c -> c.label().equals("c-step-02@64")).findFirst().orElseThrow();
        SpectralEvaluation.ImageCase noise = cases.stream()
                .filter(c -> c.label().equals("c-deg-04@32")).findFirst().orElseThrow();
        WaveletEvaluation.Lossy stepLossy = evaluation.lossy(step);
        WaveletEvaluation.Lossy noiseLossy = evaluation.lossy(noise);
        SpectralEvaluation.Lossy dft = new SpectralEvaluation().lossy(noise);

        assertAll(
                () -> assertEquals(dft.truncatedPsnr(), noiseLossy.dftPsnr(), "same DFT truncation as issue #148"),
                () -> assertEquals(dft.keptReals(), noiseLossy.dftKeptReals()),
                () -> assertTrue(stepLossy.haarKept() <= 3 * 64 * 64 / 8),
                () -> assertTrue(stepLossy.dftKeptReals() <= 3 * 64 * 64 / 8),
                // A step is a few Haar coefficients: exact at K, and far sparser than its DFT.
                () -> assertEquals(SpectralEvaluation.LOSSLESS_PSNR, stepLossy.haarPsnr(), stepLossy.toString()),
                () -> assertEquals(0.0, stepLossy.haarChangedPixels()),
                () -> assertTrue(stepLossy.haarRealsForShare() < stepLossy.dftRealsForShare(), stepLossy.toString()));
    }

    @Test
    void anyFailedMeasurementRefutesTheImage() {
        assertTrue(new WaveletEvaluation.Lossless(0, 0, true, 0, 0, true, true).holds());
        assertAll(
                () -> assertFalse(new WaveletEvaluation.Lossless(2e-9, 0, true, 0, 0, true, true).holds()),
                () -> assertFalse(new WaveletEvaluation.Lossless(0, 1.01, true, 0, 0, true, true).holds()),
                () -> assertFalse(new WaveletEvaluation.Lossless(0, 0, false, 0, 0, true, true).holds()),
                () -> assertFalse(new WaveletEvaluation.Lossless(0, 0, true, 1, 1.01, true, true).holds()),
                () -> assertFalse(new WaveletEvaluation.Lossless(0, 0, true, 1, 0, false, true).holds()),
                () -> assertFalse(new WaveletEvaluation.Lossless(0, 0, true, 0, 0, true, false).holds()));
    }

    @Test
    void theRunnerWritesItsReportAndExitsZeroWhenHS2Holds(@TempDir Path directory) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = new WaveletRunner().execute(new String[] {"--output-dir", directory.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        String report = Files.readString(directory.resolve("report.md"));

        assertAll(
                () -> assertEquals(0, status, err.toString(StandardCharsets.UTF_8)),
                () -> assertTrue(report.contains("| H-S2 | HOLDS: 96 of 96 images, four planes each; determinism exact"),
                        report.lines().limit(12).toList().toString()),
                () -> assertTrue(report.contains("raw plane (control)")),
                () -> assertTrue(Files.readString(directory.resolve("digest.txt")).strip().matches("[0-9a-f]{64}")),
                () -> assertTrue(Files.exists(directory.resolve("latency.md"))),
                () -> assertEquals(2, new WaveletRunner().execute(new String[] {"--output"}, new PrintStream(out),
                        new PrintStream(err))));
    }

    private static <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError("rejected: " + rejected);
        };
    }
}
