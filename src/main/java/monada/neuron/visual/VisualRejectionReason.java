package monada.neuron.visual;

/**
 * Why a well formed visual value was rejected (contract {@code visual-geometry/1} Section 7).
 *
 * <p>All seven reasons are defined here so later children add none. Issue #143 returns {@link #SIZE_UNSUPPORTED},
 * {@link #CAP_EXCEEDED}, {@link #TRANSFORM_OUT_OF_RANGE} and {@link #BELOW_GRID_RESOLUTION}; issue #145 returns
 * {@link #SIZE_UNSUPPORTED} and {@link #BELOW_GRID_RESOLUTION}; issues #147 and #148 return {@link #SIZE_UNSUPPORTED}
 * and {@link #COLOR_SPACE_MISMATCH}; issue #149 returns {@link #NOT_POWER_OF_TWO}, {@link #LEVELS_UNSUPPORTED},
 * {@link #SIZE_UNSUPPORTED} and {@link #COLOR_SPACE_MISMATCH}; issue #150 returns {@link #SIZE_UNSUPPORTED},
 * {@link #CAP_EXCEEDED} and {@link #TRANSFORM_OUT_OF_RANGE}. No code may depend on the ordinal of a reason.
 */
public enum VisualRejectionReason {
    /** A width, height or raster size outside {@code [1, 64]}. */
    SIZE_UNSUPPORTED,
    /** A transform that needs a power of two width and height received another size (Haar2D, issue #149). */
    NOT_POWER_OF_TWO,
    /**
     * A wavelet depth outside the supported levels: below {@code 1}, above {@code 6}, or with {@code 2^levels} above
     * the smaller side of the plane (issue #149).
     */
    LEVELS_UNSUPPORTED,
    /** More than 16 parts, 16 holes, 8 hypotheses or 256 layers. */
    CAP_EXCEEDED,
    /**
     * Planes or images whose color spaces do not match: color planes in two color spaces, or an alpha plane that is
     * not linear (issue #147), or an alpha spectrum whose source is not linear (issue #148).
     */
    COLOR_SPACE_MISMATCH,
    /** A pose translation outside {@code [-1, 2]}, or a render below two pixels. */
    TRANSFORM_OUT_OF_RANGE,
    /**
     * A shape that the bounded {@code 2^-12} grid cannot hold once snapped: a feature collapses to nothing, a
     * triangle does not stay canonical, or a composite hole lands beyond the {@code 2^28} numerator bound. Also a
     * contour whose vertices are not pixel corners of the requested {@code n x n} raster (issue #145).
     */
    BELOW_GRID_RESOLUTION
}
