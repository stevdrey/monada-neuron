package monada.neuron.evaluation.geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Result;

/**
 * Two reconstruction baselines for the primitive fitter of issue #144, reported beside it and never gated.
 *
 * <ul>
 *   <li><b>Direct mask</b>: store the mask itself, one bit per pixel. IoU {@code 1} by construction; the perfect
 *       pixel bound every geometric description is compared with.</li>
 *   <li><b>Convex polygon</b>: the convex hull of the corners of every foreground pixel, re rasterized with the
 *       closed center rule. Bytes follow the polygon layout of contract Section 12 for one ring: a 4 byte header, a
 *       2 byte vertex count and 2 bytes per vertex. It stands in for Section 12's Douglas Peucker contour polygon,
 *       which needs the contours of issue #145; a convex hull is exact for convex primitives up to the pixel
 *       staircase and shows what a hole or a concavity costs a polygon that has none.</li>
 * </ul>
 * Andrew's monotone chain, {@code O(P log P)} over at most {@code 4 · 4096} corners; the re rasterization is
 * {@code O(N² · V)}.
 */
public final class PolygonBaseline {

    /**
     * @param iou the re rasterized hull against the mask
     * @param vertices the hull vertex count
     * @param bytes the stored size
     */
    public record Polygon(double iou, int vertices, int bytes) {
    }

    /** Bytes of the direct mask: one bit per pixel, rounded up to whole bytes. */
    public int directMaskBytes(BinaryMask mask) {
        return (mask.width() * mask.height() + 7) / 8;
    }

    /** The convex hull baseline; an empty mask gives an empty polygon with IoU {@code 1}. */
    public Polygon convexHull(BinaryMask mask) {
        int w = mask.width();
        int h = mask.height();
        List<long[]> corners = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (mask.get(x, y)) {
                    corners.add(new long[] {x, y});
                    corners.add(new long[] {x + 1, y});
                    corners.add(new long[] {x, y + 1});
                    corners.add(new long[] {x + 1, y + 1});
                }
            }
        }
        if (corners.isEmpty()) {
            return new Polygon(1, 0, 6);
        }
        List<long[]> hull = hull(corners);
        long[] words = new long[(w * h + 63) >>> 6];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (inside(hull, x + 0.5, y + 0.5)) {
                    int bit = y * w + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        BinaryMask polygon = switch (BinaryMask.of(w, h, words)) {
            case Result.Ok<BinaryMask>(BinaryMask m) -> m;
            case Result.Rejected<BinaryMask> rejected -> throw new IllegalStateException(rejected.toString());
        };
        return new Polygon(new GeometryMetrics().iou(polygon, mask), hull.size(), 4 + 2 + 2 * hull.size());
    }

    /** Counterclockwise in {@code y} up terms (clockwise on screen), collinear points dropped. */
    private List<long[]> hull(List<long[]> points) {
        long[][] sorted = points.toArray(new long[0][]);
        Arrays.sort(sorted, (a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        List<long[]> distinct = new ArrayList<>();
        for (long[] p : sorted) {
            if (distinct.isEmpty() || distinct.getLast()[0] != p[0] || distinct.getLast()[1] != p[1]) {
                distinct.add(p);
            }
        }
        if (distinct.size() < 3) {
            return distinct;
        }
        List<long[]> lower = chain(distinct);
        List<long[]> reversed = new ArrayList<>(distinct.reversed());
        List<long[]> upper = chain(reversed);
        List<long[]> hull = new ArrayList<>(lower.subList(0, lower.size() - 1));
        hull.addAll(upper.subList(0, upper.size() - 1));
        return hull;
    }

    private List<long[]> chain(List<long[]> points) {
        List<long[]> chain = new ArrayList<>();
        for (long[] p : points) {
            while (chain.size() >= 2 && cross(chain.get(chain.size() - 2), chain.getLast(), p) <= 0) {
                chain.removeLast();
            }
            chain.add(p);
        }
        return chain;
    }

    private long cross(long[] o, long[] a, long[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    /** The closed inside test of a convex polygon with a consistent orientation. */
    private boolean inside(List<long[]> hull, double x, double y) {
        if (hull.size() < 3) {
            return false;
        }
        for (int i = 0; i < hull.size(); i++) {
            long[] a = hull.get(i);
            long[] b = hull.get((i + 1) % hull.size());
            if ((b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]) < 0) {
                return false;
            }
        }
        return true;
    }
}
