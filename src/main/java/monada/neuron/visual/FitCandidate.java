package monada.neuron.visual;

import java.util.List;

/**
 * One frozen catalogue candidate of contract {@code visual-geometry/1} Section 4.9: its canonical geometry, its
 * compiled inside test, and the canonical moments the fitter uses to seed a pose search. Package private and
 * immutable; the catalogue is built once.
 *
 * @param ordinal the catalogue index: {@code 0} circle, {@code 1} square, {@code 2} to {@code 4} {@code T1} to
 *                {@code T3}
 * @param kind the annotation kind the candidate can fill
 * @param geometry the canonical geometry, from {@link VisualGeometry#canonicalize}
 * @param test the compiled inside test of the canonical primitive
 * @param area the canonical area
 * @param centroidX the canonical centroid x minus {@code 0.5}
 * @param centroidY the canonical centroid y minus {@code 0.5}
 * @param corners the canonical polygon corners as {@code x0, y0, x1, y1, ...} minus {@code 0.5}, empty for the circle
 * @param minSide the smaller side of the canonical bounding box, for the two pixel rule of Section 4.3
 * @param period the rotation period searched: {@code 0} (no rotation) for the circle, {@code π/2} for the square,
 *               {@code 2π/3} for {@code T1}, {@code 2π} for the others
 */
record FitCandidate(int ordinal, PrimitiveKind kind, VisualGeometry geometry, CenterRuleRasterizer.PointTest test,
                    double area, double centroidX, double centroidY, double[] corners, double minSide,
                    double period) {

    static final int CIRCLE = 0;
    static final int SQUARE = 1;

    /** The catalogue in ordinal order (Section 4.8 item 4 for the triangle numerators). */
    static final List<FitCandidate> CATALOGUE = List.of(
            circle(),
            polygon(SQUARE, PrimitiveKind.SQUARE, new Square(0.5, 0.5, 1, 0),
                    new double[] {0, 0, 1, 0, 1, 1, 0, 1}, Math.PI / 2),
            triangle(2, 2048, 275, 4096, 3821, 0, 3821, 2 * Math.PI / 3),
            triangle(3, 2048, 1024, 4096, 3072, 0, 3072, 2 * Math.PI),
            triangle(4, 1475, 1065, 4096, 3031, 0, 3031, 2 * Math.PI));

    private static FitCandidate circle() {
        VisualGeometry geometry = canonical(new Circle(0.5, 0.5, 0.5));
        return new FitCandidate(CIRCLE, PrimitiveKind.CIRCLE, geometry,
                new CenterRuleRasterizer().compile(geometry.primitive()), Math.PI / 4, 0, 0, new double[0], 1, 0);
    }

    private static FitCandidate triangle(int ordinal, long x1, long y1, long x2, long y2, long x3, long y3,
                                         double period) {
        double s = DyadicGrid.STEPS_PER_UNIT;
        Triangle triangle = new Triangle(x1 / s, y1 / s, x2 / s, y2 / s, x3 / s, y3 / s);
        return polygon(ordinal, PrimitiveKind.TRIANGLE, triangle,
                new double[] {x1 / s, y1 / s, x2 / s, y2 / s, x3 / s, y3 / s}, period);
    }

    private static FitCandidate polygon(int ordinal, PrimitiveKind kind, ShapePrimitive primitive, double[] points,
                                        double period) {
        VisualGeometry geometry = canonical(primitive);
        int count = points.length / 2;
        // Shoelace area and centroid of the closed polygon.
        double twiceArea = 0;
        double cx = 0;
        double cy = 0;
        for (int i = 0; i < count; i++) {
            double xa = points[2 * i];
            double ya = points[2 * i + 1];
            double xb = points[2 * ((i + 1) % count)];
            double yb = points[2 * ((i + 1) % count) + 1];
            double cross = xa * yb - xb * ya;
            twiceArea += cross;
            cx += (xa + xb) * cross;
            cy += (ya + yb) * cross;
        }
        double area = Math.abs(twiceArea) / 2;
        cx /= 3 * twiceArea;
        cy /= 3 * twiceArea;
        double[] corners = new double[points.length];
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            corners[2 * i] = points[2 * i] - 0.5;
            corners[2 * i + 1] = points[2 * i + 1] - 0.5;
            minX = Math.min(minX, points[2 * i]);
            maxX = Math.max(maxX, points[2 * i]);
            minY = Math.min(minY, points[2 * i + 1]);
            maxY = Math.max(maxY, points[2 * i + 1]);
        }
        return new FitCandidate(ordinal, kind, geometry, new CenterRuleRasterizer().compile(geometry.primitive()),
                area, cx - 0.5, cy - 0.5, corners, Math.min(maxX - minX, maxY - minY), period);
    }

    private static VisualGeometry canonical(ShapePrimitive primitive) {
        return switch (VisualGeometry.canonicalize(primitive)) {
            case Result.Ok<Canonicalized>(Canonicalized canonicalized) -> canonicalized.geometry();
            case Result.Rejected<Canonicalized> rejected ->
                    throw new IllegalStateException("catalogue shape " + primitive + " does not canonicalize: "
                            + rejected.rejection().reason());
        };
    }

    /** Whether the search varies the rotation. */
    boolean rotates() {
        return period > 0;
    }

    /**
     * The box of the canonical shape turned by {@code rotation} about its center, at scale {@code 1}, as
     * {@code {centerX, centerY, width, height}} relative to {@code (0.5, 0.5)}.
     */
    double[] rotatedBox(double rotation) {
        if (corners.length == 0) {
            return new double[] {0, 0, 1, 1};
        }
        double cos = StrictMath.cos(rotation);
        double sin = StrictMath.sin(rotation);
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < corners.length; i += 2) {
            double x = corners[i] * cos - corners[i + 1] * sin;
            double y = corners[i] * sin + corners[i + 1] * cos;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        return new double[] {(minX + maxX) / 2, (minY + maxY) / 2, maxX - minX, maxY - minY};
    }

    /** The canonical primitive placed in the unit frame by a pose, snapped to the grid; for composite parts. */
    ShapePrimitive placed(double tx, double ty, double scale, double rotation) {
        Transform2D pose = new Transform2D(tx, ty, scale, rotation);
        return switch (geometry.primitive()) {
            case Circle _ -> {
                double r = DyadicGrid.snap(scale / 2);
                yield r <= 0 ? null : new Circle(DyadicGrid.snap(0.5 + tx), DyadicGrid.snap(0.5 + ty), r);
            }
            case Square _ -> {
                double side = DyadicGrid.snap(scale);
                double quarter = Math.PI / 2;
                double turn = DyadicGrid.snap(rotation - Math.floor(rotation / quarter) * quarter);
                if (!(turn >= 0 && turn < quarter)) {
                    turn = 0;
                }
                yield side <= 0 ? null
                        : new Square(DyadicGrid.snap(0.5 + tx), DyadicGrid.snap(0.5 + ty), side, turn);
            }
            case Triangle t -> {
                double[] a = pose.apply(t.x1(), t.y1());
                double[] b = pose.apply(t.x2(), t.y2());
                double[] c = pose.apply(t.x3(), t.y3());
                double ax = DyadicGrid.snap(a[0]);
                double ay = DyadicGrid.snap(a[1]);
                double bx = DyadicGrid.snap(b[0]);
                double by = DyadicGrid.snap(b[1]);
                double cx = DyadicGrid.snap(c[0]);
                double cy = DyadicGrid.snap(c[1]);
                yield DyadicGrid.shoelace(ax, ay, bx, by, cx, cy) == 0 ? null : new Triangle(ax, ay, bx, by, cx, cy);
            }
            case Composite _ -> throw new IllegalStateException("the catalogue holds no composite");
        };
    }
}
