package monada.neuron.visual;

/**
 * The per channel Haar2D decomposition of an {@link RgbaImage}: one {@link WaveletPyramid2D} per named plane, each
 * computed on its own stored samples at one depth (contract {@code visual-geometry/1} Section 6.2, issue #149).
 *
 * <p>Channels stay separate and named: there is no cross channel transform, no luminance mix and no color basis
 * change, so a change to one plane changes that plane's pyramid only. The color pyramids carry the image's color space
 * as their source; the transform never linearizes. The alpha pyramid is always of linear, straight alpha.
 *
 * @param r the pyramid of the {@code R} plane
 * @param g the pyramid of the {@code G} plane
 * @param b the pyramid of the {@code B} plane
 * @param alpha the pyramid of the straight, linear alpha plane
 */
public record RgbaWaveletPyramid(WaveletPyramid2D r, WaveletPyramid2D g, WaveletPyramid2D b,
                                 WaveletPyramid2D alpha) {

    /**
     * @throws IllegalArgumentException for a null pyramid, a pyramid from the wrong channel, pyramids of different
     *                                  sizes or depths, or color pyramids from two color spaces
     */
    public RgbaWaveletPyramid {
        if (r == null || g == null || b == null || alpha == null) {
            throw new IllegalArgumentException("pyramids must not be null");
        }
        if (r.sourceChannel() != ImageChannel.R || g.sourceChannel() != ImageChannel.G
                || b.sourceChannel() != ImageChannel.B || alpha.sourceChannel() != ImageChannel.A) {
            throw new IllegalArgumentException("pyramids must come from the R, G, B and A planes in that order, got "
                    + r.sourceChannel() + ", " + g.sourceChannel() + ", " + b.sourceChannel() + ", "
                    + alpha.sourceChannel());
        }
        if (!sameShape(r, g) || !sameShape(r, b) || !sameShape(r, alpha)) {
            throw new IllegalArgumentException("all four pyramids must have one size and one depth");
        }
        if (g.sourceColorSpace() != r.sourceColorSpace() || b.sourceColorSpace() != r.sourceColorSpace()) {
            throw new IllegalArgumentException("the color pyramids must share one source color space");
        }
    }

    /** The source color space of {@link #r()}, {@link #g()} and {@link #b()}. */
    public ColorSpace colorSpace() {
        return r.sourceColorSpace();
    }

    private static boolean sameShape(WaveletPyramid2D first, WaveletPyramid2D second) {
        return first.width() == second.width() && first.height() == second.height()
                && first.levels() == second.levels();
    }
}
