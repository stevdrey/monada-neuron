package monada.neuron.evaluation.numerics;

/**
 * The pixel work of the synthetic compositions of issue #231: opaque layers painted in order into four planes. The pixel
 * test is the arithmetic of {@code visual-geometry/1} Section 4.4, limited to the box of the posed unit square.
 */
final class SyntheticPainter {

    private static final double CENTER = 0.5;

    /** The canonical shapes layers cycle through. */
    enum Kind {
        CIRCLE, TRIANGLE, TURNED_SQUARE, CIRCLE_AND_TURNED_SQUARE;

        boolean hasSquare() {
            return this == TURNED_SQUARE || this == CIRCLE_AND_TURNED_SQUARE;
        }
    }

    private final int size;

    SyntheticPainter(int size) {
        this.size = size;
    }

    /** Paints one opaque layer over {@code planes}; {@code index} is its place in the draw order. */
    void paint(double[][] planes, Kind kind, double tx, double ty, double scale, int index, double sin, double cos,
               double squareSin, double squareCos) {
        int n = size;
        double half = scale * (Math.abs(cos) + Math.abs(sin)) / 2;
        int minX = Math.max(0, (int) Math.floor((CENTER + tx - half) * n - 0.5) - 1);
        int maxX = Math.min(n - 1, (int) Math.ceil((CENTER + tx + half) * n - 0.5) + 1);
        int minY = Math.max(0, (int) Math.floor((CENTER + ty - half) * n - 0.5) - 1);
        int maxY = Math.min(n - 1, (int) Math.ceil((CENTER + ty + half) * n - 0.5) + 1);
        double shade = (index + 1) / 256.0;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                double qx = (x + 0.5) / n - CENTER - tx;
                double qy = (y + 0.5) / n - CENTER - ty;
                double u = (qx * cos + qy * sin) / scale + CENTER;
                double v = (-qx * sin + qy * cos) / scale + CENTER;
                if (u >= 0 && u <= 1 && v >= 0 && v <= 1 && contains(kind, u, v, squareSin, squareCos)) {
                    int p = y * n + x;
                    planes[0][p] = shade;
                    planes[1][p] = 1 - shade;
                    planes[2][p] = shade * 0.5;
                    planes[3][p] = 1;
                }
            }
        }
    }

    private boolean contains(Kind kind, double u, double v, double s, double c) {
        return switch (kind) {
            case CIRCLE -> circle(u, v, 0.5, 0.5, 0.5);
            // The catalogue triangle T3 on the 1/4096 grid.
            case TRIANGLE -> edge(1475, 1065, 4096, 3031, u, v) && edge(4096, 3031, 0, 3031, u, v)
                    && edge(0, 3031, 1475, 1065, u, v);
            case TURNED_SQUARE -> square(u, v, 0.5, 0.5, 0.7, s, c);
            case CIRCLE_AND_TURNED_SQUARE -> circle(u, v, 0.25, 0.5, 0.25) || square(u, v, 0.7, 0.5, 0.4, s, c);
        };
    }

    private boolean circle(double u, double v, double cx, double cy, double r) {
        return (u - cx) * (u - cx) + (v - cy) * (v - cy) <= r * r;
    }

    private boolean square(double u, double v, double cx, double cy, double side, double s, double c) {
        double dx = u - cx;
        double dy = v - cy;
        return Math.abs(dx * c + dy * s) <= side / 2 && Math.abs(-dx * s + dy * c) <= side / 2;
    }

    private boolean edge(int ax, int ay, int bx, int by, double u, double v) {
        double unit = 1.0 / 4096;
        return (bx - ax) * unit * (v - ay * unit) - (by - ay) * unit * (u - ax * unit) >= 0;
    }

    /** Reads one plane, which holds the index of the top layer of every pixel. */
    long checksum(double[][] planes) {
        long sum = 0;
        for (double value : planes[0]) {
            sum = sum * 31 + (long) (value * 256);
        }
        return sum;
    }
}
