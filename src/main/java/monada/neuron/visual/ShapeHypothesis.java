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
     * arithmetic of Section 4.4, never a resampled witness mask. It is the {@link InstanceRasterizer} render of an
     * instance of this geometry at this pose; the instance ordinal is {@code 0}, because a hypothesis ordinal is a
     * catalogue index and not a draw order.
     *
     * @return the render; {@link VisualRejectionReason#SIZE_UNSUPPORTED} for {@code n} outside {@code [1, 64]};
     *         {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when the smaller side of the canonical box times
     *         the scale times {@code n} is below two pixels (Section 4.3)
     */
    public Result<BinaryMask> render(int n) {
        return new InstanceRasterizer().render(new ShapeInstance(geometry, pose, 0), n);
    }
}
