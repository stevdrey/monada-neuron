package monada.neuron.evaluation.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Result;
import monada.neuron.visual.Transform2D;
import org.junit.jupiter.api.Test;

/** The geometry metrics of contract Section 9.1 and the reconstruction baselines of issue #144. */
class GeometryMetricsTest {

    private final GeometryMetrics metrics = new GeometryMetrics();
    private final PolygonBaseline polygons = new PolygonBaseline();

    @Test
    void iouFollowsTheEmptyMaskRules() {
        BinaryMask empty = mask("....", "....", "....", "....");
        BinaryMask half = mask("##..", "##..", "##..", "##..");
        BinaryMask quarter = mask("##..", "##..", "....", "....");

        assertEquals(1.0, metrics.iou(empty, empty));
        assertEquals(0.0, metrics.iou(empty, half));
        assertEquals(0.5, metrics.iou(half, quarter));
        assertThrows(IllegalArgumentException.class, () -> metrics.iou(half, mask("##", "##")));
    }

    @Test
    void theBoundaryIsTheForegroundTouchingBackgroundOrTheFrame() {
        BinaryMask block = mask(
                "#####",
                "#####",
                "#####",
                "#####",
                "#####");

        assertEquals(16, metrics.boundary(block).size());
        List<int[]> boundary = metrics.boundary(mask(".....", ".###.", ".###.", ".###.", "....."));
        assertEquals(8, boundary.size());
    }

    @Test
    void boundaryDistancesAreSymmetricMeansAndTheLargerDirectedMaximum() {
        BinaryMask a = mask("##....", "##....", "......", "......", "......", "......");
        BinaryMask b = mask("......", "......", "......", "......", "....##", "....##");

        assertEquals(new GeometryMetrics.BoundaryDistances(0, 0), metrics.boundaryDistances(a, a));
        GeometryMetrics.BoundaryDistances shifted = metrics.boundaryDistances(a, b);
        assertEquals(Math.sqrt(16 + 16), shifted.hausdorff(), 1e-12);
        BinaryMask empty = mask("......", "......", "......", "......", "......", "......");
        assertEquals(new GeometryMetrics.BoundaryDistances(0, 0), metrics.boundaryDistances(empty, empty));
        assertEquals(Double.POSITIVE_INFINITY, metrics.boundaryDistances(empty, a).hausdorff());
    }

    @Test
    void poseErrorComparesPosedCentroidsAndReducesRotationToThePeriod() {
        Transform2D gold = new Transform2D(0, 0, 0.75, 0);
        Transform2D shifted = new Transform2D(0.0625, 0, 0.75, 2 * Math.PI / 3 - 0.01);

        GeometryMetrics.PoseError error = metrics.poseError(shifted, gold, 32, 0, 0, 2 * Math.PI / 3);
        assertEquals(2.0, error.translationPixels(), 1e-12);
        assertEquals(1.0, error.scaleRatio());
        assertEquals(0.01, error.rotationError(), 1e-12);
        // Off center centroids move with the rotation: a half turn about the canonical center moves (0, 0.1) by 0.15.
        GeometryMetrics.PoseError turned = metrics.poseError(new Transform2D(0, 0, 0.75, Math.PI), gold, 32, 0, 0.1,
                2 * Math.PI);
        assertEquals(0.15 * 32, turned.translationPixels(), 1e-9);
    }

    @Test
    void theDirectMaskIsOneBitPerPixelAndTheHullOfAConvexBlockIsExact() {
        BinaryMask block = mask("......", ".###..", ".###..", ".###..", "......", "......");
        BinaryMask ell = mask("#.....", "#.....", "#.....", "######", "......", "......");

        assertEquals(5, polygons.directMaskBytes(block));
        assertEquals(512, polygons.directMaskBytes(ok(BinaryMask.of(64, 64, new long[64]))));
        PolygonBaseline.Polygon hull = polygons.convexHull(block);
        assertEquals(1.0, hull.iou());
        assertEquals(4, hull.vertices());
        assertEquals(4 + 2 + 2 * 4, hull.bytes());
        // A concave L loses to its hull: the hull fills the inner corner.
        PolygonBaseline.Polygon lHull = polygons.convexHull(ell);
        assertEquals(true, lHull.iou() < 1);
    }

    private BinaryMask mask(String... rows) {
        int width = rows[0].length();
        long[] words = new long[(width * rows.length + 63) >>> 6];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < width; x++) {
                if (rows[y].charAt(x) == '#') {
                    int bit = y * width + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return ok(BinaryMask.of(width, rows.length, words));
    }

    private BinaryMask ok(Result<BinaryMask> result) {
        return switch (result) {
            case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
            case Result.Rejected<BinaryMask> rejected -> throw new AssertionError(rejected.toString());
        };
    }
}
