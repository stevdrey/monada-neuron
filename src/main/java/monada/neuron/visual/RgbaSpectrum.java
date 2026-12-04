package monada.neuron.visual;

/**
 * The per channel DFT2D of an {@link RgbaImage}: one {@link Spectrum2D} per named plane, each computed on its own
 * stored samples (contract {@code visual-geometry/1} Section 6.1, issue #148).
 *
 * <p>Channels stay separate and named: there is no cross channel transform, no luminance mix and no color basis
 * change. The color spectra carry the image's color space as their source; the transform never linearizes, so the
 * spectrum of an sRGB image describes sRGB encoded values. The alpha spectrum is always of linear, straight alpha.
 *
 * @param r the spectrum of the {@code R} plane
 * @param g the spectrum of the {@code G} plane
 * @param b the spectrum of the {@code B} plane
 * @param alpha the spectrum of the straight, linear alpha plane
 */
public record RgbaSpectrum(Spectrum2D r, Spectrum2D g, Spectrum2D b, Spectrum2D alpha) {

    /**
     * @throws IllegalArgumentException for a null spectrum, a spectrum from the wrong channel, spectra of different
     *                                  sizes, or color spectra from two color spaces
     */
    public RgbaSpectrum {
        if (r == null || g == null || b == null || alpha == null) {
            throw new IllegalArgumentException("spectra must not be null");
        }
        if (r.sourceChannel() != ImageChannel.R || g.sourceChannel() != ImageChannel.G
                || b.sourceChannel() != ImageChannel.B || alpha.sourceChannel() != ImageChannel.A) {
            throw new IllegalArgumentException("spectra must come from the R, G, B and A planes in that order, got "
                    + r.sourceChannel() + ", " + g.sourceChannel() + ", " + b.sourceChannel() + ", "
                    + alpha.sourceChannel());
        }
        if (!sameSize(r, g) || !sameSize(r, b) || !sameSize(r, alpha)) {
            throw new IllegalArgumentException("all four spectra must have one size");
        }
        if (g.sourceColorSpace() != r.sourceColorSpace() || b.sourceColorSpace() != r.sourceColorSpace()) {
            throw new IllegalArgumentException("the color spectra must share one source color space");
        }
    }

    /** The source color space of {@link #r()}, {@link #g()} and {@link #b()}. */
    public ColorSpace colorSpace() {
        return r.sourceColorSpace();
    }

    private static boolean sameSize(Spectrum2D first, Spectrum2D second) {
        return first.width() == second.width() && first.height() == second.height();
    }
}
