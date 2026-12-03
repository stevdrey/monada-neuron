package monada.neuron.visual;

/**
 * How the samples of an {@link ImagePlane} encode intensity (contract {@code visual-geometry/1} Sections 3.3 and 5).
 *
 * <p>A color space names a transfer function, not a wavelength: the {@code R}, {@code G} and {@code B} planes of an
 * {@link RgbaImage} are display primaries in one shared color space, never three monochromatic light frequencies.
 * An alpha plane is always {@link #LINEAR}.
 */
public enum ColorSpace {

    /** Samples are sRGB encoded values in {@code [0, 1]} (IEC 61966-2-1 transfer function, decoded {@code v / 255}). */
    SRGB,

    /** Samples are linear light values in {@code [0, 1]}, proportional to intensity. */
    LINEAR
}
