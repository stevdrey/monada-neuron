package monada.neuron.visual;

import java.util.List;

/**
 * The single implementation of the render arithmetic of contract {@code visual-geometry/1} Section 4.4.
 *
 * <p>A pixel is foreground when its center, mapped through the inverse pose, is inside the closed canonical shape;
 * a boundary point counts as inside, and a canonical point outside the unit square is background. The arithmetic is
 * the contract's sequence in {@code double}, left to right, with {@code StrictMath} trigonometry and no fused
 * multiply add, so every renderer that wraps this class gives the same pixels. Single threaded and allocation free
 * per pixel.
 *
 * <p>Besides whole rasters, the class hands out a {@link Placement}: one compiled shape at one pose, tested pixel by
 * pixel. The primitive fitter (issue #144) scores thousands of poses with it without allocating a raster per pose,
 * and every pixel decision it makes is the decision {@link #render} makes.
 */
final class CenterRuleRasterizer {

    /**
     * Renders {@code primitive} posed by {@code pose} into an {@code n x n} mask.
     *
     * @throws IllegalArgumentException when {@code n} is outside {@code [1, 64]}; callers in this package pass a
     *                                  checked size, and a public wrapper returns a typed rejection instead
     */
    BinaryMask render(ShapePrimitive primitive, Transform2D pose, int n) {
        if (n < 1 || n > BinaryMask.MAX_SIZE) {
            throw new IllegalArgumentException("n must be in [1, 64], was " + n);
        }
        Placement placement = place(compile(primitive), pose.tx(), pose.ty(), pose.scale(), pose.rotation());
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (placement.covers(x, y, n)) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return new BinaryMask(n, n, words);
    }

    /**
     * One compiled shape at one pose. The pose values must be those of a valid {@link Transform2D}; the caller
     * guarantees it, as the fitter does by building its poses inside the transform bounds.
     */
    Placement place(PointTest shape, double tx, double ty, double scale, double rotation) {
        return new Placement(shape, tx, ty, scale, StrictMath.cos(rotation), StrictMath.sin(rotation));
    }

    /** The closed inside test of {@code primitive} in its own canonical frame. */
    PointTest compile(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle circle -> compile(circle);
            case Square square -> compile(square);
            case Triangle triangle -> compile(triangle);
            case Composite composite -> {
                PointTest[] parts = compileAll(composite.parts());
                PointTest[] holes = compileAll(composite.holes());
                yield (u, v) -> containsAny(parts, u, v) && !containsAny(holes, u, v);
            }
        };
    }

    private PointTest[] compileAll(List<ShapePrimitive> shapes) {
        PointTest[] tests = new PointTest[shapes.size()];
        for (int i = 0; i < tests.length; i++) {
            tests[i] = compile(shapes.get(i));
        }
        return tests;
    }

    private static boolean containsAny(PointTest[] tests, double u, double v) {
        for (PointTest test : tests) {
            if (test.contains(u, v)) {
                return true;
            }
        }
        return false;
    }

    private PointTest compile(Circle circle) {
        double cx = circle.cx();
        double cy = circle.cy();
        double r = circle.r();
        return (u, v) -> (u - cx) * (u - cx) + (v - cy) * (v - cy) <= r * r;
    }

    private PointTest compile(Square square) {
        double cx = square.cx();
        double cy = square.cy();
        double side = square.side();
        double c = StrictMath.cos(square.rotation());
        double s = StrictMath.sin(square.rotation());
        return (u, v) -> {
            double dx = u - cx;
            double dy = v - cy;
            return Math.abs(dx * c + dy * s) <= side / 2 && Math.abs(-dx * s + dy * c) <= side / 2;
        };
    }

    private PointTest compile(Triangle t) {
        double x1 = t.x1();
        double y1 = t.y1();
        double x2 = t.x2();
        double y2 = t.y2();
        double x3 = t.x3();
        double y3 = t.y3();
        return (u, v) -> (x2 - x1) * (v - y1) - (y2 - y1) * (u - x1) >= 0
                && (x3 - x2) * (v - y2) - (y3 - y2) * (u - x2) >= 0
                && (x1 - x3) * (v - y3) - (y1 - y3) * (u - x3) >= 0;
    }

    /** The closed inside test of one compiled canonical shape. */
    interface PointTest {

        boolean contains(double u, double v);
    }

    /**
     * A compiled shape at one pose: the per pixel test of Section 4.4 with the trigonometry of the pose evaluated
     * once.
     */
    static final class Placement {

        private final PointTest shape;
        private final double tx;
        private final double ty;
        private final double scale;
        private final double cos;
        private final double sin;

        private Placement(PointTest shape, double tx, double ty, double scale, double cos, double sin) {
            this.shape = shape;
            this.tx = tx;
            this.ty = ty;
            this.scale = scale;
            this.cos = cos;
            this.sin = sin;
        }

        /** The image of the canonical center {@code (0.5, 0.5)}, unit coordinates. */
        double centerX() {
            return Transform2D.CENTER + tx;
        }

        double centerY() {
            return Transform2D.CENTER + ty;
        }

        double scale() {
            return scale;
        }

        /** Whether the center of pixel {@code (x, y)} of an {@code n x n} raster is inside the posed shape. */
        boolean covers(int x, int y, int n) {
            double qx = (x + 0.5) / n - Transform2D.CENTER - tx;
            double qy = (y + 0.5) / n - Transform2D.CENTER - ty;
            double u = (qx * cos + qy * sin) / scale + Transform2D.CENTER;
            double v = (-qx * sin + qy * cos) / scale + Transform2D.CENTER;
            return u >= 0 && u <= 1 && v >= 0 && v <= 1 && shape.contains(u, v);
        }

        /**
         * The pixel window that holds every pixel this placement can cover in an {@code n x n} raster, as
         * {@code {minX, maxX, minY, maxY}} inclusive, or {@code null} when it misses the raster. A canonical point
         * outside the unit square is background, so the window is the box of the posed unit square, widened by one
         * pixel on every side so rounding can never cut a covered pixel off.
         */
        int[] window(int n) {
            int[] box = unclampedWindow(n);
            int minX = Math.max(0, box[0]);
            int maxX = Math.min(n - 1, box[1]);
            int minY = Math.max(0, box[2]);
            int maxY = Math.min(n - 1, box[3]);
            return minX > maxX || minY > maxY ? null : new int[] {minX, maxX, minY, maxY};
        }

        /**
         * The same window as {@link #window} without clamping to the raster: pixel indices may be negative or at
         * least {@code n}, for counting the pixel centers a placement covers beyond the frame.
         */
        int[] unclampedWindow(int n) {
            double halfWidth = scale * (Math.abs(cos) + Math.abs(sin)) / 2;
            double centerX = Transform2D.CENTER + tx;
            double centerY = Transform2D.CENTER + ty;
            return new int[] {(int) Math.floor((centerX - halfWidth) * n - 0.5) - 1,
                    (int) Math.ceil((centerX + halfWidth) * n - 0.5) + 1,
                    (int) Math.floor((centerY - halfWidth) * n - 0.5) - 1,
                    (int) Math.ceil((centerY + halfWidth) * n - 0.5) + 1};
        }
    }
}
