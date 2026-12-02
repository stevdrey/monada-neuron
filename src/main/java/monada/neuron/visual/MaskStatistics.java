package monada.neuron.visual;

import java.util.Arrays;

/**
 * The foreground statistics of one square mask that the primitive fitter needs, computed in one {@code O(N²)} scan
 * plus linear passes for connectivity: a flat {@code boolean} raster for constant time pixel reads inside a pose
 * window, the pixel count, the bounding box, the centroid of the pixel centers, and the 8 connected foreground
 * components (contract {@code visual-geometry/1} Section 4.5).
 *
 * <p>At most {@code 64 x 64} pixels, so every array here is at most 4096 entries; the component labelling uses an
 * explicit {@code int} queue, not recursion. Package private and immutable after construction.
 */
final class MaskStatistics {

    private static final int[] DX8 = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] DY8 = {-1, -1, -1, 0, 0, 1, 1, 1};

    final int n;
    final boolean[] foreground;
    final int count;
    final int minX;
    final int maxX;
    final int minY;
    final int maxY;
    /** Mean pixel center, unit coordinates; {@code NaN} when empty. */
    final double centroidX;
    final double centroidY;

    MaskStatistics(int n, boolean[] foreground) {
        this.n = n;
        this.foreground = foreground;
        int cnt = 0;
        int x0 = n;
        int x1 = -1;
        int y0 = n;
        int y1 = -1;
        long sumX = 0;
        long sumY = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (foreground[y * n + x]) {
                    cnt++;
                    x0 = Math.min(x0, x);
                    x1 = Math.max(x1, x);
                    y0 = Math.min(y0, y);
                    y1 = Math.max(y1, y);
                    sumX += x;
                    sumY += y;
                }
            }
        }
        this.count = cnt;
        this.minX = x0;
        this.maxX = x1;
        this.minY = y0;
        this.maxY = y1;
        this.centroidX = cnt == 0 ? Double.NaN : ((double) sumX / cnt + 0.5) / n;
        this.centroidY = cnt == 0 ? Double.NaN : ((double) sumY / cnt + 0.5) / n;
    }

    static MaskStatistics of(BinaryMask mask) {
        int n = mask.width();
        boolean[] foreground = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                foreground[y * n + x] = mask.get(x, y);
            }
        }
        return new MaskStatistics(n, foreground);
    }

    boolean isEmpty() {
        return count == 0;
    }

    /** Bounding box width in pixels; {@code 0} when empty. */
    int boxWidth() {
        return count == 0 ? 0 : maxX - minX + 1;
    }

    /** Bounding box height in pixels; {@code 0} when empty. */
    int boxHeight() {
        return count == 0 ? 0 : maxY - minY + 1;
    }

    /** Bounding box center in unit coordinates (pixel edges, not centers). */
    double boxCenterX() {
        return (minX + maxX + 1) / 2.0 / n;
    }

    double boxCenterY() {
        return (minY + maxY + 1) / 2.0 / n;
    }

    /**
     * Labels the 8 connected foreground components in raster order of their first pixel.
     *
     * @return one label per pixel, {@code -1} for background, components numbered from {@code 0}; the number of
     *         components is the largest label plus one
     */
    int[] componentLabels() {
        int[] labels = new int[n * n];
        Arrays.fill(labels, -1);
        int[] queue = new int[n * n];
        int next = 0;
        for (int start = 0; start < n * n; start++) {
            if (!foreground[start] || labels[start] >= 0) {
                continue;
            }
            int head = 0;
            int tail = 0;
            queue[tail++] = start;
            labels[start] = next;
            while (head < tail) {
                int pixel = queue[head++];
                int px = pixel % n;
                int py = pixel / n;
                for (int k = 0; k < 8; k++) {
                    int qx = px + DX8[k];
                    int qy = py + DY8[k];
                    if (qx >= 0 && qx < n && qy >= 0 && qy < n) {
                        int q = qy * n + qx;
                        if (foreground[q] && labels[q] < 0) {
                            labels[q] = next;
                            queue[tail++] = q;
                        }
                    }
                }
            }
            next++;
        }
        return labels;
    }

    /** The number of 8 connected foreground components. */
    int componentCount() {
        int largest = -1;
        for (int label : componentLabels()) {
            largest = Math.max(largest, label);
        }
        return largest + 1;
    }

    /**
     * The foreground with every enclosed background component filled: a 4 connected background component with no
     * pixel on the raster border (Section 4.5). Rings, frames and triangle frames become their solid outline.
     */
    boolean[] filled() {
        boolean[] open = new boolean[n * n];
        int[] queue = new int[n * n];
        int tail = 0;
        for (int i = 0; i < n; i++) {
            tail = seed(open, queue, tail, i, 0);
            tail = seed(open, queue, tail, i, n - 1);
            tail = seed(open, queue, tail, 0, i);
            tail = seed(open, queue, tail, n - 1, i);
        }
        int head = 0;
        while (head < tail) {
            int pixel = queue[head++];
            int px = pixel % n;
            int py = pixel / n;
            tail = seed(open, queue, tail, px - 1, py);
            tail = seed(open, queue, tail, px + 1, py);
            tail = seed(open, queue, tail, px, py - 1);
            tail = seed(open, queue, tail, px, py + 1);
        }
        boolean[] result = new boolean[n * n];
        for (int i = 0; i < n * n; i++) {
            result[i] = foreground[i] || !open[i];
        }
        return result;
    }

    private int seed(boolean[] open, int[] queue, int tail, int x, int y) {
        if (x < 0 || x >= n || y < 0 || y >= n) {
            return tail;
        }
        int pixel = y * n + x;
        if (foreground[pixel] || open[pixel]) {
            return tail;
        }
        open[pixel] = true;
        queue[tail] = pixel;
        return tail + 1;
    }

    /** The largest 8 connected component (ties to the first in raster order), or this mask when it has none. */
    MaskStatistics largestComponent() {
        int[] labels = componentLabels();
        int components = 0;
        for (int label : labels) {
            components = Math.max(components, label + 1);
        }
        if (components <= 1) {
            return this;
        }
        int[] sizes = new int[components];
        for (int label : labels) {
            if (label >= 0) {
                sizes[label]++;
            }
        }
        int best = 0;
        for (int c = 1; c < components; c++) {
            if (sizes[c] > sizes[best]) {
                best = c;
            }
        }
        boolean[] only = new boolean[n * n];
        for (int i = 0; i < n * n; i++) {
            only[i] = labels[i] == best;
        }
        return new MaskStatistics(n, only);
    }

    /**
     * The pixel center deepest inside the foreground by a 3-4 chamfer distance to the nearest background pixel
     * (two raster passes, {@code O(N²)}); outside the raster does not count as background, so a part clipped by
     * the frame keeps its depth. Ties go to the first pixel in raster order.
     *
     * @return {@code {x, y, depth}}: the pixel center in unit coordinates and the depth in unit lengths, or
     *         {@code null} when empty
     */
    double[] deepestPoint() {
        if (count == 0) {
            return null;
        }
        int infinity = Integer.MAX_VALUE / 4;
        int[] d = new int[n * n];
        for (int i = 0; i < n * n; i++) {
            d[i] = foreground[i] ? infinity : 0;
        }
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                if (d[i] == 0) {
                    continue;
                }
                int best = d[i];
                if (x > 0) {
                    best = Math.min(best, d[i - 1] + 3);
                }
                if (y > 0) {
                    best = Math.min(best, d[i - n] + 3);
                    if (x > 0) {
                        best = Math.min(best, d[i - n - 1] + 4);
                    }
                    if (x < n - 1) {
                        best = Math.min(best, d[i - n + 1] + 4);
                    }
                }
                d[i] = best;
            }
        }
        for (int y = n - 1; y >= 0; y--) {
            for (int x = n - 1; x >= 0; x--) {
                int i = y * n + x;
                if (d[i] == 0) {
                    continue;
                }
                int best = d[i];
                if (x < n - 1) {
                    best = Math.min(best, d[i + 1] + 3);
                }
                if (y < n - 1) {
                    best = Math.min(best, d[i + n] + 3);
                    if (x < n - 1) {
                        best = Math.min(best, d[i + n + 1] + 4);
                    }
                    if (x > 0) {
                        best = Math.min(best, d[i + n - 1] + 4);
                    }
                }
                d[i] = best;
            }
        }
        int deepest = -1;
        for (int i = 0; i < n * n; i++) {
            if (foreground[i] && (deepest < 0 || d[i] > d[deepest])) {
                deepest = i;
            }
        }
        // A foreground with no background pixel anywhere has no finite depth; fall back to the box.
        double depth = d[deepest] >= infinity ? Math.min(boxWidth(), boxHeight()) / 2.0 : d[deepest] / 3.0;
        return new double[] {(deepest % n + 0.5) / n, (deepest / n + 0.5) / n, depth / n};
    }
}
