package monada.neuron.visual;

/**
 * One fitted explanation of a mask: a canonical geometry and the pose that places it (contract
 * {@code visual-geometry/1} Sections 3.3 and 4.9). A hypothesis is a geometric fit, never a recognition: its geometry
 * carries no label and its score is only how well the posed geometry covers the mask.
 *
 * @param geometry the canonical geometry; never null
 * @param pose the pose that places the geometry on the mask; never null
 * @param score the IoU, at the mask's size, of the geometry rendered analytically at {@code pose} against the mask,
 *              in {@code [0, 1]}
 * @param ordinal the catalogue index of the candidate: {@code 0} circle, {@code 1} square, {@code 2} to {@code 4} the
 *                catalogue triangles {@code T1} to {@code T3}, {@code 5} a free form triangle (reserved; this
 *                reference proposes none), {@code 6} a composite from an annotated fit
 */
public record ShapeHypothesis(VisualGeometry geometry, Transform2D pose, double score, int ordinal) {

    /** The ordinal of a composite hypothesis from an annotated fit. */
    public static final int COMPOSITE_ORDINAL = 6;

    public ShapeHypothesis {
        if (geometry == null) {
            throw new IllegalArgumentException("geometry must not be null");
        }
        if (pose == null) {
            throw new IllegalArgumentException("pose must not be null");
        }
        if (!(score >= 0 && score <= 1)) {
            throw new IllegalArgumentException("score must be in [0, 1], was " + score);
        }
        if (ordinal < 0 || ordinal > COMPOSITE_ORDINAL) {
            throw new IllegalArgumentException("ordinal must be in [0, 6], was " + ordinal);
        }
        score += 0.0;
    }

    /**
     * Renders the hypothesis analytically at {@code n x n}: the canonical geometry mapped through the pose with the
     * arithmetic of Section 4.4, never a resampled witness mask.
     *
     * @return the render; {@link VisualRejectionReason#SIZE_UNSUPPORTED} for {@code n} outside {@code [1, 64]};
     *         {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when the smaller side of the canonical box times
     *         the scale times {@code n} is below two pixels (Section 4.3)
     */
    public Result<BinaryMask> render(int n) {
        if (n < 1 || n > BinaryMask.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        if (!rendersAtLeastTwoPixels(geometry, pose, n)) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE));
        }
        return new Result.Ok<>(new CenterRuleRasterizer().render(geometry.primitive(), pose, n));
    }

    /** The two pixel rule of Section 4.3 on the smaller side of the canonical bounding box. */
    static boolean rendersAtLeastTwoPixels(VisualGeometry geometry, Transform2D pose, int n) {
        return smallerSide(geometry) * pose.scale() * n >= 2;
    }

    /**
     * The smallest pose scale that passes {@link #rendersAtLeastTwoPixels}, so a pose search bounded below by it
     * never settles on a pose the two pixel rule then discards.
     */
    static double minimumScale(VisualGeometry geometry, int n) {
        double smaller = smallerSide(geometry);
        double scale = 2 / (smaller * n);
        while (smaller * scale * n < 2) {
            scale = Math.nextUp(scale);
        }
        return scale;
    }

    private static double smallerSide(VisualGeometry geometry) {
        BoundingBox box = switch (geometry.primitive()) {
            case Composite composite -> {
                BoundingBox union = BoundingBox.of(composite.parts().getFirst());
                for (ShapePrimitive part : composite.parts()) {
                    union = union.union(BoundingBox.of(part));
                }
                yield union;
            }
            case ShapePrimitive primitive -> BoundingBox.of(primitive);
        };
        return Math.min(box.maxX() - box.minX(), box.maxY() - box.minY());
    }
}
