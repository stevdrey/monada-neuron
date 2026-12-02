package monada.neuron.visual;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The pixel edge contour arithmetic of contract {@code visual-geometry/1} Sections 4.5 and 4.6, shared by
 * {@link Contour} and {@link SignedDistanceField}: tracing a square mask into rings, filling rings back into a mask,
 * and mapping ring vertices to integer pixel corners.
 *
 * <p><b>Edges.</b> Every side of a foreground pixel whose neighbour is background, or outside the raster, is one
 * directed unit edge with the foreground pixel on its right, in {@code y} down screen terms: a top side runs east, a
 * right side south, a bottom side west and a left side north. Every unit edge belongs to exactly one ring.
 *
 * <p><b>Saddles.</b> A corner where two foreground pixels touch only diagonally has two incoming and two outgoing
 * edges. Foreground is 8 connected, so the walk turns left there, onto the edge of the other diagonal pixel: the two
 * pixels stay in one ring, which touches itself at that corner, and the two background pixels, which are not 4
 * connected through the corner, stay apart. Every other corner has at most one outgoing edge, so tracing has no other
 * choice to make and does not depend on where a ring is entered.
 *
 * <p><b>Cost.</b> Tracing is {@code O(N²)}: one pass to mark edges on the {@code (N + 1)²} corners, one 8 connected
 * labelling pass, one walk over the edges and a sort of the rings ({@code R log R}, {@code R <= N² / 2}). Filling is
 * {@code O(N² + E)} with a per row difference array over the vertical edges. Working memory is a few {@code byte} and
 * {@code int} arrays of {@code (N + 1)²} entries, at most about 17 KiB at 64x64, plus the rings themselves.
 * Single threaded, deterministic, no hashing.
 */
final class PixelContours {

    private static final int EAST = 0;
    private static final int SOUTH = 1;
    private static final int WEST = 2;
    private static final int NORTH = 3;
    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DY = {0, 1, 0, -1};

    /**
     * The canonical rings of a square mask, in contract order: outer rings by start vertex, each followed by its holes
     * by start vertex. An empty mask has no ring.
     */
    List<Contour.Ring> trace(BinaryMask mask) {
        int n = mask.width();
        boolean[] lit = pixels(mask);
        int stride = n + 1;
        byte[] out = new byte[stride * stride];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (!lit[y * n + x]) {
                    continue;
                }
                if (y == 0 || !lit[(y - 1) * n + x]) {
                    out[y * stride + x] |= 1 << EAST;
                }
                if (x == n - 1 || !lit[y * n + x + 1]) {
                    out[y * stride + x + 1] |= 1 << SOUTH;
                }
                if (y == n - 1 || !lit[(y + 1) * n + x]) {
                    out[(y + 1) * stride + x + 1] |= 1 << WEST;
                }
                if (x == 0 || !lit[y * n + x - 1]) {
                    out[(y + 1) * stride + x] |= 1 << NORTH;
                }
            }
        }
        int[] component = components(lit, n);
        byte[] walked = new byte[out.length];
        List<Traced> traced = new ArrayList<>();
        for (int corner = 0; corner < out.length; corner++) {
            for (int direction = EAST; direction <= NORTH; direction++) {
                if ((out[corner] & (1 << direction)) != 0 && (walked[corner] & (1 << direction)) == 0) {
                    traced.add(walk(out, walked, stride, corner, direction, component, n));
                }
            }
        }
        return order(traced, n);
    }

    /**
     * Fills rings whose vertices are corners of an {@code n x n} raster with the center rule: a pixel is foreground
     * when the winding number of its center is positive. No center lies on a pixel edge, so no tie arises.
     *
     * @param corners per ring, the interleaved integer corners from {@link #corners}
     */
    BinaryMask fill(List<int[]> corners, int n) {
        int stride = n + 1;
        int[] difference = new int[n * stride];
        for (int[] ring : corners) {
            int count = ring.length / 2;
            for (int i = 0; i < count; i++) {
                int x0 = ring[2 * i];
                int y0 = ring[2 * i + 1];
                int x1 = ring[2 * ((i + 1) % count)];
                int y1 = ring[2 * ((i + 1) % count) + 1];
                if (x0 != x1) {
                    continue;
                }
                // A northbound edge has the foreground on its east side: crossing it eastwards enters a ring.
                int sign = y1 < y0 ? 1 : -1;
                for (int y = Math.min(y0, y1); y < Math.max(y0, y1); y++) {
                    difference[y * stride + x0] += sign;
                }
            }
        }
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            int winding = 0;
            for (int x = 0; x < n; x++) {
                winding += difference[y * stride + x];
                if (winding > 0) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return new BinaryMask(n, n, words);
    }

    /**
     * The vertices of every ring as integer corners of an {@code n x n} raster, interleaved {@code x, y}; {@code null}
     * when some vertex is not exactly {@code k / n} for an integer {@code k} in {@code [0, n]}. The test compares the
     * stored double with {@code (double) k / n}, the value tracing at size {@code n} stores, so it is exact even where
     * {@code (k / n) · n} rounds away from {@code k} (for example {@code (1 / 49) · 49}).
     */
    List<int[]> corners(List<Contour.Ring> rings, int n) {
        List<int[]> corners = new ArrayList<>(rings.size());
        for (Contour.Ring ring : rings) {
            int[] ints = new int[2 * ring.vertexCount()];
            for (int i = 0; i < ring.vertexCount(); i++) {
                int x = corner(ring.x(i), n);
                int y = corner(ring.y(i), n);
                if (x < 0 || y < 0) {
                    return null;
                }
                ints[2 * i] = x;
                ints[2 * i + 1] = y;
            }
            corners.add(ints);
        }
        return corners;
    }

    /**
     * Squared distances from every pixel center to the nearest segment of the rings, in half pixel units and capped
     * at {@code cap}: exact integers, so the minimum needs no tolerance. Each segment visits only the centers that
     * can come under the cap, a window of {@code (len + 2r) x 2r} pixels around it for a cap of {@code (2r)²}.
     */
    int[] squaredHalfDistances(List<int[]> corners, int n, int cap) {
        int reach = (int) Math.ceil(Math.sqrt(cap) / 2);
        int[] squared = new int[n * n];
        Arrays.fill(squared, cap);
        for (int[] ring : corners) {
            int count = ring.length / 2;
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                lower(squared, n, reach, ring[2 * i], ring[2 * i + 1], ring[2 * j], ring[2 * j + 1]);
            }
        }
        return squared;
    }

    /**
     * Lowers the squared distances of the centers within {@code reach} pixels of one axis aligned segment between
     * corners {@code (x0, y0)} and {@code (x1, y1)}. A center {@code (x + 0.5, y + 0.5)} is {@code (2x + 1, 2y + 1)}
     * in half pixels; its offset from the segment along each axis is zero inside the segment's span and the gap to the
     * nearer end outside it.
     */
    private void lower(int[] squared, int n, int reach, int x0, int y0, int x1, int y1) {
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minY = Math.min(y0, y1);
        int maxY = Math.max(y0, y1);
        int fromX = Math.max(0, minX - reach);
        int toX = Math.min(n - 1, maxX + reach - 1);
        int fromY = Math.max(0, minY - reach);
        int toY = Math.min(n - 1, maxY + reach - 1);
        for (int y = fromY; y <= toY; y++) {
            int cy = 2 * y + 1;
            int dy = Math.max(0, Math.max(2 * minY - cy, cy - 2 * maxY));
            for (int x = fromX; x <= toX; x++) {
                int cx = 2 * x + 1;
                int dx = Math.max(0, Math.max(2 * minX - cx, cx - 2 * maxX));
                int d = dx * dx + dy * dy;
                if (d < squared[y * n + x]) {
                    squared[y * n + x] = d;
                }
            }
        }
    }

    private int corner(double value, int n) {
        long k = Math.round(value * n);
        return k >= 0 && k <= n && (double) k / n == value ? (int) k : -1;
    }

    private boolean[] pixels(BinaryMask mask) {
        int n = mask.width();
        boolean[] lit = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                lit[y * n + x] = mask.get(x, y);
            }
        }
        return lit;
    }

    /** 8 connected labels of the foreground in raster order of first pixel, {@code -1} for background. */
    private int[] components(boolean[] lit, int n) {
        int[] label = new int[n * n];
        Arrays.fill(label, -1);
        int[] stack = new int[n * n];
        int next = 0;
        for (int start = 0; start < lit.length; start++) {
            if (!lit[start] || label[start] >= 0) {
                continue;
            }
            int top = 0;
            stack[top++] = start;
            label[start] = next;
            while (top > 0) {
                int pixel = stack[--top];
                int px = pixel % n;
                int py = pixel / n;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int x = px + dx;
                        int y = py + dy;
                        if (x >= 0 && y >= 0 && x < n && y < n && lit[y * n + x] && label[y * n + x] < 0) {
                            label[y * n + x] = next;
                            stack[top++] = y * n + x;
                        }
                    }
                }
            }
            next++;
        }
        return label;
    }

    /** One ring before ordering: integer corners rotated to the minimum {@code (y, x)} vertex, and its component. */
    private record Traced(int[] corners, boolean hole, int component) {

        int startY() {
            return corners[1];
        }

        int startX() {
            return corners[0];
        }
    }

    private Traced walk(byte[] out, byte[] walked, int stride, int startCorner, int startDirection, int[] component,
                        int n) {
        int[] vertices = new int[16];
        int count = 0;
        int corner = startCorner;
        int direction = startDirection;
        int previous = -1;
        long twiceArea = 0;
        do {
            walked[corner] |= (byte) (1 << direction);
            if (direction != previous) {
                if (2 * count + 2 > vertices.length) {
                    vertices = Arrays.copyOf(vertices, 2 * vertices.length);
                }
                vertices[2 * count] = corner % stride;
                vertices[2 * count + 1] = corner / stride;
                count++;
            }
            int x = corner % stride;
            int y = corner / stride;
            int nextCorner = (y + DY[direction]) * stride + x + DX[direction];
            twiceArea += (long) x * (y + DY[direction]) - (long) (x + DX[direction]) * y;
            previous = direction;
            corner = nextCorner;
            direction = leave(out[corner], direction);
        } while (corner != startCorner || direction != startDirection);
        if (direction == previous) {
            // The last edge runs straight into the first: the corner the walk started from is no vertex.
            System.arraycopy(vertices, 2, vertices, 0, 2 * count - 2);
            count--;
        }
        int[] ring = rotate(vertices, count);
        int x = startCorner % stride;
        int y = startCorner / stride;
        int pixel = switch (startDirection) {
            case EAST -> y * n + x;
            case SOUTH -> y * n + x - 1;
            case WEST -> (y - 1) * n + x - 1;
            default -> (y - 1) * n + x;
        };
        return new Traced(ring, twiceArea < 0, component[pixel]);
    }

    /** The outgoing direction at a corner reached heading {@code incoming}: the only one, or the left turn. */
    private int leave(byte outgoing, int incoming) {
        if (Integer.bitCount(outgoing) == 1) {
            return Integer.numberOfTrailingZeros(outgoing);
        }
        int left = (incoming + 3) & 3;
        if ((outgoing & (1 << left)) == 0) {
            throw new IllegalStateException("saddle without a left turn: outgoing " + outgoing + ", in " + incoming);
        }
        return left;
    }

    /** The first {@code count} vertices, rotated to start at the minimum {@code (y, x)} vertex. */
    private int[] rotate(int[] vertices, int count) {
        int start = 0;
        for (int i = 1; i < count; i++) {
            int y = vertices[2 * i + 1];
            int x = vertices[2 * i];
            int startY = vertices[2 * start + 1];
            if (y < startY || (y == startY && x < vertices[2 * start])) {
                start = i;
            }
        }
        int[] rotated = new int[2 * count];
        for (int i = 0; i < count; i++) {
            int from = (start + i) % count;
            rotated[2 * i] = vertices[2 * from];
            rotated[2 * i + 1] = vertices[2 * from + 1];
        }
        return rotated;
    }

    private List<Contour.Ring> order(List<Traced> traced, int n) {
        int components = 0;
        for (Traced ring : traced) {
            components = Math.max(components, ring.component() + 1);
        }
        Traced[] outer = new Traced[components];
        List<List<Traced>> holes = new ArrayList<>(components);
        for (int i = 0; i < components; i++) {
            holes.add(new ArrayList<>());
        }
        for (Traced ring : traced) {
            if (ring.hole()) {
                holes.get(ring.component()).add(ring);
            } else if (outer[ring.component()] != null) {
                throw new IllegalStateException("component " + ring.component() + " has two outer rings");
            } else {
                outer[ring.component()] = ring;
            }
        }
        Comparator<Traced> byStart = Comparator.comparingInt(Traced::startY).thenComparingInt(Traced::startX);
        List<Traced> outers = new ArrayList<>(Arrays.asList(outer));
        outers.sort(byStart);
        List<Contour.Ring> rings = new ArrayList<>(traced.size());
        for (Traced ring : outers) {
            rings.add(ring(ring, n));
            List<Traced> enclosed = holes.get(ring.component());
            enclosed.sort(byStart);
            for (Traced hole : enclosed) {
                rings.add(ring(hole, n));
            }
        }
        return rings;
    }

    private Contour.Ring ring(Traced traced, int n) {
        double[] xy = new double[traced.corners().length];
        for (int i = 0; i < xy.length; i++) {
            xy[i] = (double) traced.corners()[i] / n;
        }
        return new Contour.Ring(xy, traced.hole());
    }
}
