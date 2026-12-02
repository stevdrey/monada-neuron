package monada.neuron.evaluation.geometry;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;
import monada.neuron.visual.Result;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #145: hypothesis H-G2 of contract {@code visual-geometry/1} on every mask of {@code visual-fixtures/1}, and the
 * polygon baseline of Section 12.
 *
 * <p>This file reads every split, the test split included, because H-G2 is lossless: it selects nothing and scores no
 * fitted parameter (Section 8.10). Lossy baselines are never computed for test split masks, which a test below pins.
 */
class ContourEvaluationTest {

    private static List<ContourEvaluation.Evaluated> evaluated;

    private final PolygonBaseline polygons = new PolygonBaseline();

    @BeforeAll
    static void evaluateEveryMask() {
        ContourEvaluation evaluation = new ContourEvaluation();
        evaluated = evaluation.evaluate(evaluation.cases(VisualFixtureCorpus.open().loadEverySplitForLosslessChecks()));
    }

    @Test
    void hypothesisHG2HoldsOnEveryMaskOfEverySplit() {
        assertEquals(144, evaluated.size(), "72 mask ids at 32 and 64");
        for (ContourEvaluation.Evaluated e : evaluated) {
            ContourEvaluation.Lossless l = e.lossless();
            assertAll(e.maskCase().label(),
                    () -> assertEquals(0, l.contourMismatches(), "contour re rasterization"),
                    () -> assertTrue(l.upsampledMismatches() <= 0, "x2 resolution"),
                    () -> assertEquals(0, l.signMismatches(), "SDF sign"),
                    () -> assertEquals(0, l.zeroSamples(), "SDF zero samples"),
                    () -> assertTrue(l.maxReferenceError() <= ContourEvaluation.SDF_TOLERANCE, "SDF reference"),
                    () -> assertEquals(l.topology().components(), l.outerRings(), "outer rings"),
                    () -> assertEquals(l.topology().holes(), l.holeRings(), "hole rings"),
                    () -> assertTrue(l.holds()));
        }
    }

    @Test
    void lossyBaselinesAreComputedForTrainAndValidationOnlyNeverForTheTestSplit() {
        for (ContourEvaluation.Evaluated e : evaluated) {
            if (e.maskCase().split() == FixtureSplit.TEST) {
                assertNull(e.lossy(), e.maskCase().label());
            } else {
                assertNotNull(e.lossy(), e.maskCase().label());
            }
        }
    }

    @Test
    void theEightBitFieldStaysWithinHalfAQuantumAndKeepsEverySign() {
        for (ContourEvaluation.Evaluated e : evaluated) {
            if (e.lossy() != null) {
                assertTrue(e.lossy().quantizedMaxError() <= ContourEvaluation.QUANTUM / 2, e.maskCase().label());
                assertEquals(0, e.lossy().quantizedSignMismatches(), e.maskCase().label());
            }
        }
    }

    @Test
    void theEvaluationIsDeterministic() {
        ContourEvaluation evaluation = new ContourEvaluation();
        List<ContourEvaluation.MaskCase> cases = evaluated.stream().map(ContourEvaluation.Evaluated::maskCase)
                .filter(c -> c.split() == FixtureSplit.VALIDATION).toList();
        List<ContourEvaluation.Evaluated> again = evaluation.evaluate(cases);
        List<ContourEvaluation.Evaluated> first = evaluated.stream()
                .filter(e -> e.maskCase().split() == FixtureSplit.VALIDATION).toList();
        assertFalse(first.isEmpty(), "validation masks");
        assertEquals(first.size(), again.size());
        for (int i = 0; i < again.size(); i++) {
            assertEquals(first.get(i).contour(), again.get(i).contour());
            assertEquals(first.get(i).field(), again.get(i).field());
            assertEquals(first.get(i).lossless(), again.get(i).lossless());
            assertNotNull(again.get(i).lossy());
            assertEquals(first.get(i).lossy(), again.get(i).lossy());
        }
    }

    @Test
    void topologyCountsEightConnectedComponentsAndFourConnectedEnclosedHoles() {
        ContourEvaluation evaluation = new ContourEvaluation();

        assertAll(
                () -> assertEquals(new ContourEvaluation.Topology(1, 0), evaluation.topology(mask(3, "#..", ".#.", "..#"))),
                () -> assertEquals(new ContourEvaluation.Topology(1, 2),
                        evaluation.topology(mask(4, "####", "#.##", "##.#", "####"))),
                () -> assertEquals(new ContourEvaluation.Topology(1, 0), evaluation.topology(mask(3, "#.#", "#.#", "###"))));
    }

    @Test
    void polygonBytesFollowTheSectionTwelveLayout() {
        Contour frame = contour(mask(4, "####", "#..#", "#..#", "####"));

        // Header 4, then per ring 2 + 2 per vertex: outer 4 vertices, hole 4 vertices.
        assertEquals(4 + (2 + 8) + (2 + 8), polygons.polygonBytes(frame));
        assertEquals(4, polygons.polygonBytes(contour(mask(2, "..", ".."))));
    }

    @Test
    void douglasPeuckerKeepsUnitStepCornersAndDropsCornersWithinHalfAPixelOfTheChord() {
        // A 45 degree unit staircase: every outer corner is 0.71 px from the diagonal chord, so it stays.
        Contour staircase = contour(mask(4,
                "#...",
                "##..",
                "###.",
                "####"));
        PolygonBaseline.Simplified kept = polygons.douglasPeucker(staircase, 4);
        // A digital disc: its long shallow runs have corners within 0.5 px of the chords, which go.
        int n = 32;
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double dx = x + 0.5 - 16;
                double dy = y + 0.5 - 16;
                if (dx * dx + dy * dy <= 14 * 14) {
                    words[(y * n + x) >>> 6] |= 1L << (y * n + x);
                }
            }
        }
        BinaryMask disc = ok(BinaryMask.of(n, n, words));
        Contour discContour = contour(disc);
        PolygonBaseline.Simplified dropped = polygons.douglasPeucker(discContour, n);

        assertAll(
                () -> assertEquals(10, staircase.rings().getFirst().vertexCount()),
                () -> assertEquals(8, kept.vertices(), "8 of 10 corners lie more than 0.5 px from their chord"),
                () -> assertEquals(staircase.rasterize(4), new Result.Ok<>(kept.mask())),
                () -> assertEquals(4 + 2 + 2 * kept.vertices(), kept.bytes()),
                () -> assertTrue(dropped.vertices() < discContour.rings().getFirst().vertexCount(),
                        dropped.vertices() + " of " + discContour.rings().getFirst().vertexCount()),
                () -> assertEquals(disc, dropped.mask()),
                () -> assertEquals(1, dropped.rings()));
    }

    @Test
    void douglasPeuckerRejectsASizeWhoseCornersDoNotHoldTheVertices() {
        // Traced at 4: the vertex 1/4 is no corner of a 3x3 raster, and 1/4 at 2 would silently snap.
        Contour pixel = contour(mask(4, "....", ".#..", "....", "...."));

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> polygons.douglasPeucker(pixel, 3)),
                () -> assertThrows(IllegalArgumentException.class, () -> polygons.douglasPeucker(pixel, 2)),
                () -> assertEquals(pixel.rasterize(8), new Result.Ok<>(polygons.douglasPeucker(pixel, 8).mask())));
    }

    @Test
    void douglasPeuckerAtHalfAPixelReproducesSeededRandomBlobsExactlyAnObservationNotAGuarantee() {
        SplittableRandom random = new SplittableRandom(145);
        ContourEvaluation evaluation = new ContourEvaluation();
        for (int trial = 0; trial < 300; trial++) {
            int n = 4 + random.nextInt(61);
            BinaryMask mask = blobs(random, n);
            PolygonBaseline.Simplified simplified = polygons.douglasPeucker(contour(mask), n);
            assertEquals(mask, simplified.mask(), "trial " + trial + ", n " + n);
            assertEquals(evaluation.topology(mask), evaluation.topology(simplified.mask()));
        }
    }

    @Test
    void theRunnerWritesItsReportAndExitsZeroWhenHG2Holds(@TempDir Path directory) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = new ContourRunner().execute(new String[] {"--output-dir", directory.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        String report = Files.readString(directory.resolve("report.md"));

        assertAll(
                () -> assertEquals(0, status, err.toString(StandardCharsets.UTF_8)),
                () -> assertTrue(report.contains("| H-G2 | HOLDS: 144 of 144"), report.lines().limit(12).toList()
                        .toString()),
                () -> assertTrue(report.contains("x2 resolution check on 72 of 144 masks"), report.lines().limit(12)
                        .toList().toString()),
                () -> assertTrue(Files.readString(directory.resolve("digest.txt")).strip().matches("[0-9a-f]{64}")),
                () -> assertTrue(Files.exists(directory.resolve("latency.md"))),
                () -> assertEquals(2, new ContourRunner().execute(new String[] {"--output"}, new PrintStream(out),
                        new PrintStream(err))));
    }

    /** Unions and differences of up to six random ellipses. */
    private BinaryMask blobs(SplittableRandom random, int n) {
        int count = 1 + random.nextInt(6);
        double[][] ellipses = new double[count][];
        for (int i = 0; i < count; i++) {
            ellipses[i] = new double[] {random.nextDouble() * n, random.nextDouble() * n, 0.5 + random.nextDouble() * n / 3,
                    0.5 + random.nextDouble() * n / 3, random.nextDouble() * 3, random.nextInt(3)};
        }
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                boolean inside = false;
                for (double[] e : ellipses) {
                    double dx = x + 0.5 - e[0];
                    double dy = y + 0.5 - e[1];
                    double u = dx * Math.cos(e[4]) + dy * Math.sin(e[4]);
                    double v = -dx * Math.sin(e[4]) + dy * Math.cos(e[4]);
                    if (u * u / (e[2] * e[2]) + v * v / (e[3] * e[3]) <= 1) {
                        inside = e[5] != 0;
                    }
                }
                if (inside) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }

    private BinaryMask mask(int n, String... rows) {
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (rows[y].charAt(x) == '#') {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }

    private Contour contour(BinaryMask mask) {
        return ok(Contour.of(mask));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError(rejected.toString());
        };
    }
}
