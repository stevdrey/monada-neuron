package monada.neuron.evaluation.geometry;

import java.util.ArrayList;
import java.util.List;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Transform2D;

/**
 * The geometry metrics of contract {@code visual-geometry/1} Section 9.1, owned by issue #144: IoU, the boundary
 * set, the mean symmetric boundary distance, the Hausdorff distance and the pose error.
 *
 * <p>Written from the contract text and sharing no code with the fitter in {@code monada.neuron.visual}, so a defect
 * in the fitter's own IoU cannot hide in its evaluation. Every metric reads pixels through
 * {@link BinaryMask#get(int, int)} only. Reference implementations, not tuned: IoU is {@code O(W · H)}, the boundary
 * distances are brute force {@code O(|A| · |B|)} over boundary pixel centers, at most {@code 4096²} for 64x64.
 */
public final class GeometryMetrics {

    /**
     * Mean symmetric and Hausdorff boundary distances, in pixels.
     *
     * @param mean {@code (mean_a min_b |a - b| + mean_b min_a |a - b|) / 2}; {@code +∞} when exactly one boundary is
     *             empty
     * @param hausdorff the larger directed maximum; {@code +∞} when exactly one boundary is empty
     */
    public record BoundaryDistances(double mean, double hausdorff) {
    }

    /**
     * The pose error of a fit against its gold pose.
     *
     * @param translationPixels the distance between the posed centroids, in pixels of the raster
     * @param scaleRatio fitted scale over gold scale
     * @param rotationError the absolute rotation difference reduced to {@code [0, period / 2]}, radians
     */
    public record PoseError(double translationPixels, double scaleRatio, double rotationError) {
    }

    /** Intersection over union of two masks of one size; both empty gives {@code 1}, one empty gives {@code 0}. */
    public double iou(BinaryMask a, BinaryMask b) {
        requireSameSize(a, b);
        int intersection = 0;
        int union = 0;
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                boolean pa = a.get(x, y);
                boolean pb = b.get(x, y);
                if (pa && pb) {
                    intersection++;
                }
                if (pa || pb) {
                    union++;
                }
            }
        }
        return union == 0 ? 1 : (double) intersection / union;
    }

    /**
     * The boundary set: foreground pixel centers with at least one 4 neighbour that is background or outside the
     * raster, as {@code {x, y}} pixel indices in raster order.
     */
    public List<int[]> boundary(BinaryMask mask) {
        List<int[]> points = new ArrayList<>();
        int w = mask.width();
        int h = mask.height();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (mask.get(x, y) && (!lit(mask, x - 1, y) || !lit(mask, x + 1, y) || !lit(mask, x, y - 1)
                        || !lit(mask, x, y + 1))) {
                    points.add(new int[] {x, y});
                }
            }
        }
        return points;
    }

    /** The boundary distances of Section 9.1 in pixels; both boundaries empty gives {@code 0}. */
    public BoundaryDistances boundaryDistances(BinaryMask a, BinaryMask b) {
        requireSameSize(a, b);
        List<int[]> ba = boundary(a);
        List<int[]> bb = boundary(b);
        if (ba.isEmpty() && bb.isEmpty()) {
            return new BoundaryDistances(0, 0);
        }
        if (ba.isEmpty() || bb.isEmpty()) {
            return new BoundaryDistances(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
        }
        double[] ab = directed(ba, bb);
        double[] ba2 = directed(bb, ba);
        return new BoundaryDistances((ab[0] + ba2[0]) / 2, Math.max(ab[1], ba2[1]));
    }

    /**
     * The pose error of a fitted pose against a gold pose of the same canonical geometry on an {@code n} pixel
     * raster. Translation is compared where the two poses put the shape's centroid, not as raw {@code (tx, ty)}: a
     * pose turns about the canonical center {@code (0.5, 0.5)}, so two poses of a symmetric shape that differ by one
     * symmetry turn place the same shape with different translations.
     *
     * @param centroidX the canonical centroid x of the shape minus {@code 0.5}
     * @param centroidY the canonical centroid y of the shape minus {@code 0.5}
     * @param period the symmetry period of the shape in radians, {@code 0} for a shape without rotation
     */
    public PoseError poseError(Transform2D fitted, Transform2D gold, int n, double centroidX, double centroidY,
                               double period) {
        double[] a = fitted.apply(0.5 + centroidX, 0.5 + centroidY);
        double[] b = gold.apply(0.5 + centroidX, 0.5 + centroidY);
        double dx = (a[0] - b[0]) * n;
        double dy = (a[1] - b[1]) * n;
        double rotation = 0;
        if (period > 0) {
            double difference = Math.abs(fitted.rotation() - gold.rotation()) % period;
            rotation = Math.min(difference, period - difference);
        }
        return new PoseError(Math.sqrt(dx * dx + dy * dy), fitted.scale() / gold.scale(), rotation);
    }

    /** {@code {mean, max}} over {@code from} of the distance to the nearest point of {@code to}. */
    private double[] directed(List<int[]> from, List<int[]> to) {
        double sum = 0;
        double max = 0;
        for (int[] p : from) {
            long best = Long.MAX_VALUE;
            for (int[] q : to) {
                long dx = p[0] - q[0];
                long dy = p[1] - q[1];
                best = Math.min(best, dx * dx + dy * dy);
            }
            double distance = Math.sqrt(best);
            sum += distance;
            max = Math.max(max, distance);
        }
        return new double[] {sum / from.size(), max};
    }

    private boolean lit(BinaryMask mask, int x, int y) {
        return x >= 0 && x < mask.width() && y >= 0 && y < mask.height() && mask.get(x, y);
    }

    private void requireSameSize(BinaryMask a, BinaryMask b) {
        if (a.width() != b.width() || a.height() != b.height()) {
            throw new IllegalArgumentException("masks of different sizes: " + a + " and " + b);
        }
    }
}
