package monada.neuron.evaluation.geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;
import monada.neuron.visual.Result;

/**
 * The polygon and mask reconstruction baselines of contract Section 12, reported and never gated.
 *
 * <ul>
 *   <li><b>Direct mask</b>: store the mask itself, one bit per pixel. IoU {@code 1} by construction; the perfect
 *       pixel bound every geometric description is compared with.</li>
 *   <li><b>Convex polygon</b>: the convex hull of the corners of every foreground pixel, re rasterized with the
 *       closed center rule. Bytes follow the polygon layout of contract Section 12 for one ring: a 4 byte header, a
 *       2 byte vertex count and 2 bytes per vertex. Issue #144 reported it before contours existed; a convex hull is
 *       exact for convex primitives up to the pixel staircase and shows what a hole or a concavity costs a polygon
 *       that has none. Andrew's monotone chain, {@code O(P log P)} over at most {@code 4 · 4096} corners; the re
 *       rasterization is {@code O(N² · V)}.</li>
 *   <li><b>Douglas Peucker polygon</b> (issue #145): Section 12's baseline proper. Each ring of the pixel
 *       {@link Contour} is split at its start vertex and at the vertex farthest from it (ties: lowest index), and
 *       each chain is simplified at {@code ε = 0.5 px} (a vertex is kept when its distance to the chord segment
 *       exceeds {@code ε}; ties: lowest index). The rings are re rasterized with the nonzero winding rule at pixel
 *       centers, in exact integer arithmetic on doubled coordinates; a center on a diagonal edge is decided by the
 *       half open crossing rule, so the result is deterministic. Simplification may cross rings, collapse a ring to
 *       fewer than three vertices or close a narrow gap: those are the topology violations the report counts.
 *       {@code O(V²)} per ring in the worst case, {@code O(N² · E)} to re rasterize.</li>
 * </ul>
 */
public final class PolygonBaseline {

    /**
     * @param iou the re rasterized hull against the mask
     * @param vertices the hull vertex count
     * @param bytes the stored size
     */
    public record Polygon(double iou, int vertices, int bytes) {
    }

    /**
     * A simplified contour.
     *
     * @param mask its re rasterization at the contour's size
     * @param rings the ring count
     * @param vertices the vertices kept over all rings
     * @param bytes the stored size in the polygon layout of Section 12
     */
    public record Simplified(BinaryMask mask, int rings, int vertices, int bytes) {
    }

    /**
     * Bytes of a polygon in the layout of Section 12: a 4 byte header (2 byte ring count, flags, size), then per ring a
     * 2 byte vertex count and 2 bytes per vertex (two {@code uint8} pixel corner coordinates).
     */
    public int polygonBytes(Contour contour) {
        int bytes = 4;
        for (Contour.Ring ring : contour.rings()) {
            bytes += 2 + 2 * ring.vertexCount();
        }
        return bytes;
    }

    /**
     * The Douglas Peucker baseline of Section 12 for a contour traced at size {@code n}.
     *
     * @throws IllegalArgumentException when some vertex is not exactly a pixel corner {@code k / n} of an
     *                                  {@code n x n} raster
     */
    public Simplified douglasPeucker(Contour contour, int n) {
        List<long[]> rings = new ArrayList<>();
        int vertices = 0;
        for (Contour.Ring ring : contour.rings()) {
            long[] corners = new long[2 * ring.vertexCount()];
            for (int i = 0; i < ring.vertexCount(); i++) {
                corners[2 * i] = corner(ring.x(i), n);
                corners[2 * i + 1] = corner(ring.y(i), n);
            }
            long[] simplified = simplify(corners);
            rings.add(simplified);
            vertices += simplified.length / 2;
        }
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (winding(rings, 2L * x + 1, 2L * y + 1) != 0) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        BinaryMask mask = switch (BinaryMask.of(n, n, words)) {
            case Result.Ok<BinaryMask>(BinaryMask m) -> m;
            case Result.Rejected<BinaryMask> rejected -> throw new IllegalStateException(rejected.toString());
        };
        return new Simplified(mask, rings.size(), vertices, 4 + 2 * rings.size() + 2 * vertices);
    }

    /** One closed ring of integer corners, split at vertex 0 and its farthest vertex, each chain simplified. */
    private long[] simplify(long[] ring) {
        int count = ring.length / 2;
        int far = 0;
        long farthest = -1;
        for (int i = 1; i < count; i++) {
            long dx = ring[2 * i] - ring[0];
            long dy = ring[2 * i + 1] - ring[1];
            if (dx * dx + dy * dy > farthest) {
                farthest = dx * dx + dy * dy;
                far = i;
            }
        }
        boolean[] keep = new boolean[count];
        keep[0] = true;
        keep[far] = true;
        chains(ring, far, keep);
        int kept = 0;
        for (boolean k : keep) {
            kept += k ? 1 : 0;
        }
        long[] simplified = new long[2 * kept];
        int next = 0;
        for (int i = 0; i < count; i++) {
            if (keep[i]) {
                simplified[next++] = ring[2 * i];
                simplified[next++] = ring[2 * i + 1];
            }
        }
        return simplified;
    }

    /**
     * Douglas Peucker on the chains {@code [0, far]} and {@code [far, count]} (index {@code count} is vertex 0 again),
     * with an explicit stack of {@code (from, to)} ranges instead of recursion, so a long ring cannot overflow the
     * thread stack. The kept set does not depend on the order ranges are processed in.
     */
    private void chains(long[] ring, int far, boolean[] keep) {
        int count = ring.length / 2;
        // Every push splits a range at a distinct interior vertex, so at most count + 2 ranges are pending.
        int[] stack = new int[2 * (count + 2)];
        int top = 0;
        stack[top++] = 0;
        stack[top++] = far;
        stack[top++] = far;
        stack[top++] = count;
        while (top > 0) {
            int to = stack[--top];
            int from = stack[--top];
            if (to - from < 2) {
                continue;
            }
            double ax = ring[2 * from];
            double ay = ring[2 * from + 1];
            double bx = ring[2 * (to % count)];
            double by = ring[2 * (to % count) + 1];
            int best = -1;
            double bestDistance = 0.5;
            for (int i = from + 1; i < to; i++) {
                double d = segmentDistance(ring[2 * i], ring[2 * i + 1], ax, ay, bx, by);
                if (d > bestDistance) {
                    bestDistance = d;
                    best = i;
                }
            }
            if (best < 0) {
                continue;
            }
            keep[best] = true;
            stack[top++] = from;
            stack[top++] = best;
            stack[top++] = best;
            stack[top++] = to;
        }
    }

    /** The exact pixel corner {@code k} of a vertex value {@code k / n}, as {@code Contour.rasterize} requires. */
    private long corner(double value, int n) {
        long k = Math.round(value * n);
        if (k < 0 || k > n || (double) k / n != value) {
            throw new IllegalArgumentException("vertex " + value + " is not a pixel corner of a " + n + "x" + n
                    + " raster");
        }
        return k;
    }

    private double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double vx = bx - ax;
        double vy = by - ay;
        double length = vx * vx + vy * vy;
        double t = length == 0 ? 0 : Math.clamp(((px - ax) * vx + (py - ay) * vy) / length, 0.0, 1.0);
        double dx = px - (ax + t * vx);
        double dy = py - (ay + t * vy);
        return StrictMath.sqrt(dx * dx + dy * dy);
    }

    /**
     * The winding number of a point in doubled coordinates (a pixel center is odd, a corner even) over the rings,
     * with Sunday's half open crossing rule: an upward edge counts when the point is strictly left of it, a downward
     * edge when strictly right, so a point on an edge is decided the same way every time.
     */
    private int winding(List<long[]> rings, long px, long py) {
        int winding = 0;
        for (long[] ring : rings) {
            int count = ring.length / 2;
            if (count < 3) {
                continue;
            }
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                long ax = 2 * ring[2 * i];
                long ay = 2 * ring[2 * i + 1];
                long bx = 2 * ring[2 * j];
                long by = 2 * ring[2 * j + 1];
                long side = (bx - ax) * (py - ay) - (px - ax) * (by - ay);
                if (ay <= py && by > py && side > 0) {
                    winding++;
                } else if (ay > py && by <= py && side < 0) {
                    winding--;
                }
            }
        }
        return winding;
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
