package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.SplittableRandom;

import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #145: {@link SignedDistanceField} sign, zero crossing, clipping, band, resolution and topology (contract
 * Section 4.6), checked against a brute force reference written here from the contract text.
 */
class SignedDistanceFieldTest {

    /** Contract Section 9.2: SDF value versus the brute force reference. */
    private static final double TOLERANCE = 1e-9;

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    @Test
    void aFullMaskIsMinusHalfOnTheBorderAndOnePixelMoreEachStepInClampedAtTheBand() {
        int n = 12;
        SignedDistanceField field = field(MaskArt.parse(rows(n, '#')));

        assertAll(
                () -> assertEquals(-0.5, field.distance(0, 5)),
                () -> assertEquals(-0.5, field.distance(11, 11)),
                () -> assertEquals(-1.5, field.distance(1, 5)),
                () -> assertEquals(-2.5, field.distance(2, 6)),
                () -> assertEquals(-3.5, field.distance(3, 6)),
                () -> assertEquals(-4.0, field.distance(4, 6)),
                () -> assertEquals(-4.0, field.distance(5, 5)));
    }

    @Test
    void anEmptyMaskIsPlusFourEverywhereAtEverySize() {
        Contour empty = ok(Contour.of(MaskArt.parse("..", "..")));

        for (int n : new int[] {1, 2, 17, 64}) {
            SignedDistanceField field = ok(SignedDistanceField.of(empty, n));
            for (double distance : field.distances()) {
                assertEquals(SignedDistanceField.BAND, distance, "n " + n);
            }
            assertEquals(0, field.mask().cardinality());
        }
    }

    @Test
    void aSinglePixelIsMinusHalfWithPlusHalfAcrossEachEdgeAndTheCornerDistanceDiagonally() {
        SignedDistanceField field = field(MaskArt.parse("...", ".#.", "..."));

        assertAll(
                () -> assertEquals(-0.5, field.distance(1, 1)),
                () -> assertEquals(0.5, field.distance(1, 0)),
                () -> assertEquals(0.5, field.distance(2, 1)),
                () -> assertEquals(StrictMath.sqrt(0.5), field.distance(0, 0)),
                () -> assertEquals(StrictMath.sqrt(0.5), field.distance(2, 2)));
    }

    @Test
    void theSignReproducesTheMaskAndTheZeroLevelLiesOnEveryContourEdge() {
        SplittableRandom random = new SplittableRandom(4506);
        for (int n = 1; n <= 64; n += 3) {
            BinaryMask mask = ContourTest.random(random, n, 2);
            SignedDistanceField field = field(mask);
            assertEquals(mask, field.mask(), "n " + n);
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    double d = field.distance(x, y);
                    assertTrue(d != 0 && Math.abs(d) <= SignedDistanceField.BAND, "n " + n + " at " + x + "," + y);
                    if (x + 1 < n && mask.get(x, y) != mask.get(x + 1, y)) {
                        assertEquals(0.0, d + field.distance(x + 1, y), "zero crossing at " + x + "," + y);
                        assertEquals(0.5, Math.abs(d));
                    }
                    if (y + 1 < n && mask.get(x, y) != mask.get(x, y + 1)) {
                        assertEquals(0.0, d + field.distance(x, y + 1), "zero crossing at " + x + "," + y);
                        assertEquals(0.5, Math.abs(d));
                    }
                }
            }
        }
    }

    @Test
    void distancesMatchTheBruteForceReferenceOnRandomAndContractShapes() {
        SplittableRandom random = new SplittableRandom(14506);
        for (int n = 1; n <= 64; n += 7) {
            for (int density : new int[] {1, 3, 6}) {
                assertMatchesReference(ContourTest.random(random, n, density));
            }
        }
        for (ShapePrimitive shape : new ShapePrimitive[] {VisualFixtures.CIRCLE, VisualFixtures.T3,
                VisualFixtures.RING, VisualFixtures.DUCK, VisualFixtures.TWO_CIRCLES_11, VisualFixtures.T1_FRAME_14}) {
            for (int n : new int[] {32, 64}) {
                assertMatchesReference(rasterizer.render(shape, new Transform2D(0.02, -0.01, 0.8, 0.4), n));
            }
        }
    }

    @Test
    void aOnePixelWideLineKeepsItsSignBecauseTheFieldIsNeverSmoothed() {
        BinaryMask line = MaskArt.parse(
                "........",
                "........",
                "........",
                "########",
                "........",
                "........",
                "........",
                "........");
        SignedDistanceField field = field(line);

        assertAll(
                () -> assertEquals(line, field.mask()),
                () -> assertEquals(-0.5, field.distance(4, 3)),
                () -> assertEquals(2.5, field.distance(4, 6)));
    }

    @Test
    void holesAndDisjointComponentsKeepTheirTopologyThroughTheField() {
        for (ShapePrimitive shape : new ShapePrimitive[] {VisualFixtures.RING, VisualFixtures.SQUARE_FRAME,
                VisualFixtures.TWO_CIRCLES_12, VisualFixtures.T1_FRAME_14}) {
            BinaryMask mask = rasterizer.render(shape, new Transform2D(0, 0, 0.9, 0), 64);
            BinaryMask reconstructed = field(mask).mask();
            assertEquals(MaskTopology.of(mask), MaskTopology.of(reconstructed), shape.toString());
            assertEquals(mask, reconstructed, shape.toString());
        }
    }

    @Test
    void sampledAtAMultipleOfTheTracedSizeTheFieldIsThatOfTheUpsampledMaskInFinerPixels() {
        BinaryMask mask = ContourTest.random(new SplittableRandom(31), 16, 2);
        Contour contour = ok(Contour.of(mask));
        SignedDistanceField fine = ok(SignedDistanceField.of(contour, 48));

        assertAll(
                () -> assertEquals(ContourTest.upsample(mask, 3), fine.mask()),
                () -> assertEquals(field(ContourTest.upsample(mask, 3)), fine));
    }

    @Test
    void sizesOutsideTheCapsAndAGridThatCannotHoldTheVerticesAreTypedRejections() {
        Contour contour = ok(Contour.of(MaskArt.parse("#.", "..")));

        assertAll(
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(SignedDistanceField.of(contour, 0))),
                () -> assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(SignedDistanceField.of(contour, 65))),
                () -> assertEquals(VisualRejectionReason.BELOW_GRID_RESOLUTION, rejection(SignedDistanceField.of(contour, 3))),
                () -> assertThrows(IllegalArgumentException.class, () -> SignedDistanceField.of(null, 4)));
    }

    @Test
    void samplesAreCopiedOutAndReadsOutsideTheRasterThrow() {
        SignedDistanceField field = field(MaskArt.parse("#.", ".."));
        double[] samples = field.distances();
        samples[0] = 3;

        assertAll(
                () -> assertEquals(-0.5, field.distances()[0]),
                () -> assertNotSame(field.distances(), field.distances()),
                () -> assertEquals(2, field.width()),
                () -> assertEquals(2, field.height()),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> field.distance(2, 0)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> field.distance(0, -1)),
                () -> assertEquals(field, field(MaskArt.parse("#.", ".."))),
                () -> assertEquals(field.hashCode(), field(MaskArt.parse("#.", "..")).hashCode()));
    }

    private void assertMatchesReference(BinaryMask mask) {
        int n = mask.width();
        Contour contour = ok(Contour.of(mask));
        SignedDistanceField field = ok(SignedDistanceField.of(contour, n));
        double[] reference = reference(contour, mask, n);
        for (int i = 0; i < reference.length; i++) {
            assertEquals(reference[i], field.distances()[i], TOLERANCE, "n " + n + " sample " + i);
        }
    }

    /**
     * Contract Section 4.6 brute force: every pixel center against every contour segment, in ring then segment
     * order, Euclidean distance in pixels with the general point to segment projection, signed by the mask and
     * clamped to the band. Shares no arithmetic with {@link SignedDistanceField}.
     */
    private double[] reference(Contour contour, BinaryMask mask, int n) {
        double[] distances = new double[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double px = x + 0.5;
                double py = y + 0.5;
                double best = Double.POSITIVE_INFINITY;
                for (Contour.Ring ring : contour.rings()) {
                    for (int i = 0; i < ring.vertexCount(); i++) {
                        int j = (i + 1) % ring.vertexCount();
                        best = Math.min(best, segment(px, py, ring.x(i) * n, ring.y(i) * n, ring.x(j) * n,
                                ring.y(j) * n));
                    }
                }
                double clamped = Math.min(best, SignedDistanceField.BAND);
                distances[y * n + x] = mask.get(x, y) ? -clamped : clamped;
            }
        }
        return distances;
    }

    private double segment(double px, double py, double ax, double ay, double bx, double by) {
        double vx = bx - ax;
        double vy = by - ay;
        double t = Math.clamp(((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy), 0.0, 1.0);
        double dx = px - (ax + t * vx);
        double dy = py - (ay + t * vy);
        return StrictMath.sqrt(dx * dx + dy * dy);
    }

    private SignedDistanceField field(BinaryMask mask) {
        return ok(SignedDistanceField.of(ok(Contour.of(mask)), mask.width()));
    }

    private String[] rows(int n, char fill) {
        String[] rows = new String[n];
        Arrays.fill(rows, String.valueOf(fill).repeat(n));
        return rows;
    }
}
