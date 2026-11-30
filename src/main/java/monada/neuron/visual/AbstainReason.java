package monada.neuron.visual;

/**
 * Why the primitive fitter returned no hypothesis (contract {@code visual-geometry/1} Sections 3.3 and 4.9). The
 * first four are decided before any fitting, in this order; the last two after scoring. No code may depend on the
 * ordinal of a reason.
 */
public enum AbstainReason {
    /** No foreground pixel. */
    EMPTY,
    /** The foreground bounding box is below {@code 2} pixels in width or in height. */
    TOO_SMALL,
    /** At least {@code 0.999} of the pixels are foreground. */
    FULL,
    /** No candidate reached {@code τ_fit}. */
    NO_PRIMITIVE_ABOVE_MARGIN,
    /** The top two candidates above {@code τ_fit} are closer than {@code τ_margin}. */
    AMBIGUOUS,
    /** An annotation without holes names fewer parts than the mask has 8 connected foreground components. */
    PART_COUNT_MISMATCH
}
