package monada.neuron.visual;

/**
 * The named plane of an {@link RgbaImage} a spectrum was computed from (contract {@code visual-geometry/1} Sections
 * 3.3 and 6.1, issue #148).
 *
 * <p>A channel is provenance, not a position and not a wavelength: {@link #R}, {@link #G} and {@link #B} are display
 * primaries in the image's color space, and {@link #A} is the straight alpha plane, which is
 * {@link ColorSpace#LINEAR} by definition.
 */
public enum ImageChannel {

    /** The red color plane. */
    R,

    /** The green color plane. */
    G,

    /** The blue color plane. */
    B,

    /** The straight, linear alpha plane. */
    A
}
