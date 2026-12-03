package monada.neuron.evaluation.color;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #147: the conversion rows of hypothesis H-A1 of contract {@code visual-geometry/1} on every RGB image of
 * {@code visual-fixtures/1}.
 *
 * <p>This file reads every split, the test split included, because the checks are lossless: they select nothing and
 * score no fitted parameter (Section 8.10).
 */
class ColorEvaluationTest {

    private static List<ColorEvaluation.Evaluated> evaluated;

    @BeforeAll
    static void evaluateEveryImage() {
        ColorEvaluation evaluation = new ColorEvaluation();
        evaluated = evaluation.evaluate(evaluation.cases(VisualFixtureCorpus.open().loadEverySplitForLosslessChecks()));
    }

    @Test
    void theConversionRowsOfHA1HoldOnEveryImageOfEverySplit() {
        assertEquals(96, evaluated.size(), "48 RGB ids at 32 and 64");
        for (ColorEvaluation.Evaluated e : evaluated) {
            ColorEvaluation.Lossless l = e.lossless();
            assertAll(e.imageCase().label(),
                    () -> assertTrue(l.identityBytes(), "decode then encode"),
                    () -> assertTrue(l.linearBytes(), "decode, linear, encode"),
                    () -> assertTrue(l.roundTripBytes(), "decode, linear, sRGB, encode"),
                    () -> assertTrue(l.maxRoundTripError() <= ColorEvaluation.SRGB_FIRST_TOLERANCE, "round trip"),
                    () -> assertEquals(0.0, l.maxReferenceError(), "reference"),
                    () -> assertEquals(0, l.alignmentMismatches(), "channel order and pixel alignment"),
                    () -> assertTrue(l.goldMismatches() <= 0, "flat gold"),
                    () -> assertTrue(l.holds()));
        }
    }

    @Test
    void theFlatGoldAndTheTransparentPixelsAreActuallyExercised() {
        List<ColorEvaluation.Lossless> gold = evaluated.stream().map(ColorEvaluation.Evaluated::lossless)
                .filter(l -> l.goldMismatches() >= 0).toList();
        int transparent = evaluated.stream().mapToInt(e -> e.lossless().transparentPixels()).sum();

        assertEquals(26, gold.size(), "13 flat ids at 32 and 64");
        // Two fully transparent ids at 32 and 64 alone give 2 · (32² + 64²); any texture or gradient alpha adds more.
        assertTrue(transparent >= 2 * (32 * 32 + 64 * 64), "transparent pixels " + transparent);
    }

    @Test
    void theTransferFunctionSweepMeetsBothRoundTripRowsAndShowsTheBranchStep() {
        ColorEvaluation.TransferChecks transfer = new ColorEvaluation().transferChecks();

        assertAll(
                () -> assertEquals(256, transfer.bytesIdentical()),
                () -> assertTrue(transfer.worstSrgbFirst() <= ColorEvaluation.SRGB_FIRST_TOLERANCE),
                () -> assertTrue(transfer.worstLinearFirst() <= ColorEvaluation.LINEAR_FIRST_TOLERANCE),
                () -> assertTrue(transfer.worstInBreakpointWindow() > ColorEvaluation.SRGB_FIRST_TOLERANCE,
                        "the breakpoint window must be sampled: " + transfer.worstInBreakpointWindow()),
                () -> assertEquals(0.0, transfer.maxReferenceDeviation()),
                () -> assertTrue(transfer.holds()));
    }

    @Test
    void anyFailedMeasurementRefutesTheImage() {
        ColorEvaluation.Lossless good = new ColorEvaluation.Lossless(true, true, true, 0, 0, 0, 0, -1);
        assertTrue(good.holds());
        assertAll(
                () -> assertFalse(new ColorEvaluation.Lossless(false, true, true, 0, 0, 0, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, false, true, 0, 0, 0, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, true, false, 0, 0, 0, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, true, true, 2e-12, 0, 0, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, true, true, 0, 1e-17, 0, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, true, true, 0, 0, 1, 0, -1).holds()),
                () -> assertFalse(new ColorEvaluation.Lossless(true, true, true, 0, 0, 0, 0, 1).holds()));
    }

    @Test
    void theRunnerWritesItsReportAndExitsZeroWhenTheConversionRowsHold(@TempDir Path directory) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = new ColorRunner().execute(new String[] {"--output-dir", directory.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        String report = Files.readString(directory.resolve("report.md"));

        assertAll(
                () -> assertEquals(0, status, err.toString(StandardCharsets.UTF_8)),
                () -> assertTrue(report.contains("| H-A1, conversion rows | HOLD: 96 of 96 images; determinism exact"),
                        report.lines().limit(12).toList().toString()),
                () -> assertTrue(report.contains("| sRGB bytes → linear → sRGB bytes | 256 of 256 identical")),
                () -> assertTrue(Files.readString(directory.resolve("digest.txt")).strip().matches("[0-9a-f]{64}")),
                () -> assertTrue(Files.exists(directory.resolve("latency.md"))),
                () -> assertEquals(2, new ColorRunner().execute(new String[] {"--output"}, new PrintStream(out),
                        new PrintStream(err))));
    }
}
