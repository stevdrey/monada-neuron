// ABOUTME: One placement of a canonical shape: a shared geometry reference, a pose and a draw order (issue #146).
// ABOUTME: Its pose operations return a new instance on the same geometry, or a typed rejection.
package monada.neuron.visual;

/**
 * One placement of a canonical geometry (contract {@code visual-geometry/1} Sections 2.1 and 3.3). Many instances
 * share one {@link VisualGeometry} by reference; an instance never copies the primitive and carries no color, label
 * or mask. Equality is the record's own: the geometry by its exact canonical primitive, then the transform, then the
 * ordinal.
 *
 * @param geometry the canonical geometry, shared by reference; never null
 * @param transform the pose that places the geometry; never null
 * @param ordinal the draw order among instances, any {@code int}; ties keep list order
 */
public record ShapeInstance(VisualGeometry geometry, Transform2D transform, int ordinal) {

    public ShapeInstance {
        if (geometry == null) {
            throw new IllegalArgumentException("geometry must not be null");
        }
        if (transform == null) {
            throw new IllegalArgumentException("transform must not be null");
        }
    }

    /**
     * The same geometry and ordinal, moved by {@code (dx, dy)}: the translation becomes {@code tx + dx},
     * {@code ty + dy}; the scale and the rotation stay.
     *
     * @return the moved instance, or {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when either sum leaves
     *         {@code [-1, 2]}
     * @throws IllegalArgumentException when {@code dx} or {@code dy} is NaN or infinite
     */
    public Result<ShapeInstance> translatedBy(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            throw new IllegalArgumentException("dx and dy must be finite, were " + dx + " and " + dy);
        }
        double tx = transform.tx() + dx;
        double ty = transform.ty() + dy;
        if (!inTranslationRange(tx) || !inTranslationRange(ty)) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE));
        }
        return posed(new Transform2D(tx, ty, transform.scale(), transform.rotation()));
    }

    /**
     * The same geometry and ordinal, scaled about the instance's own center: the scale becomes
     * {@code scale * factor}; the translation and the rotation stay. Uniform only, because a stretch or a mirror
     * changes the shape and not the instance (Section 4.7).
     *
     * @return the scaled instance, or {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when the product is
     *         {@code 0} or infinite
     * @throws IllegalArgumentException when {@code factor} is NaN, infinite, zero or negative
     */
    public Result<ShapeInstance> scaledBy(double factor) {
        if (!(factor > 0 && factor < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("factor must be finite and greater than zero, was " + factor);
        }
        double scale = transform.scale() * factor;
        if (!(scale > 0 && scale < Double.POSITIVE_INFINITY)) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE));
        }
        return posed(new Transform2D(transform.tx(), transform.ty(), scale, transform.rotation()));
    }

    /**
     * The same geometry and ordinal, turned about the instance's own center, positive clockwise on screen: the
     * rotation becomes the sum wrapped into {@code (-π, π]}; the translation and the scale stay. The stored angle is
     * the one asked for, never folded to the shape's symmetry period, and repeated calls accumulate rounding in it.
     *
     * @return the turned instance; always {@link Result.Ok}, as every finite angle has a value in the range
     * @throws IllegalArgumentException when {@code radians} is NaN or infinite
     */
    public Result<ShapeInstance> rotatedBy(double radians) {
        if (!Double.isFinite(radians)) {
            throw new IllegalArgumentException("radians must be finite, was " + radians);
        }
        // IEEEremainder is exact and bounded by half the divisor, so only the lower bound needs moving.
        double rotation = Math.IEEEremainder(transform.rotation() + radians, 2 * Math.PI);
        if (rotation <= -Math.PI) {
            rotation = Math.PI;
        }
        return posed(new Transform2D(transform.tx(), transform.ty(), transform.scale(), rotation));
    }

    private boolean inTranslationRange(double value) {
        return value >= Transform2D.MIN_TRANSLATION && value <= Transform2D.MAX_TRANSLATION;
    }

    private Result<ShapeInstance> posed(Transform2D pose) {
        return new Result.Ok<>(new ShapeInstance(geometry, pose, ordinal));
    }
}
