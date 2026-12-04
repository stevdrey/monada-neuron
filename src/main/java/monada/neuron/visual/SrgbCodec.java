package monada.neuron.visual;

/**
 * The sRGB transfer functions and the 8 bit codec of contract {@code visual-geometry/1} Section 5: the only place in
 * the package where samples change color space or precision.
 *
 * <p><b>Transfer functions</b> (IEC 61966-2-1 constants, {@link StrictMath}, so results are bit identical everywhere):
 * <ul>
 *   <li>sRGB to linear: {@code c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)};</li>
 *   <li>linear to sRGB: {@code c <= 0.04045 / 12.92 ? 12.92 · c : 1.055 · pow(c, 1 / 2.4) - 0.055}.</li>
 * </ul>
 * The two branches do not meet exactly: the power branch at {@code 0.04045} is about {@code 2.33e-9} above the linear
 * one, a step inherent to the published constants. Round trips are therefore exact to {@code 1e-12} starting from
 * sRGB and to {@code 1e-8} starting from linear (contract Section 9.2). Outputs are clamped into {@code [0, 1]}, which
 * moves only a result one rounding step above {@code 1}, and {@code -0.0} comes back as {@code +0.0}.
 *
 * <p><b>8 bit codec.</b> Bytes are interleaved {@code R, G, B, A}, four per pixel, row major with no padding (pixel
 * {@code (x, y)} starts at {@code 4 · (y · width + x)}), sRGB color with straight alpha, as PNG stores them. Decoding
 * is {@code v / 255} per channel into an {@link ColorSpace#SRGB} image whose alpha plane is
 * {@link ColorSpace#LINEAR}; it never linearizes and never premultiplies. Encoding is
 * {@code clamp(floor(c · 255 + 0.5), 0, 255)} per channel, after converting linear color planes to sRGB; alpha is
 * quantized as stored. Decoding then encoding returns the input bytes, transparent pixels included.
 *
 * <p>The methods are static because the codec is stateless: it holds no tables and no configuration.
 */
public final class SrgbCodec {

    /** The sRGB breakpoint below which the decoding function is linear. */
    static final double SRGB_BREAKPOINT = 0.04045;

    /** The image of {@link #SRGB_BREAKPOINT} under the linear branch. */
    static final double LINEAR_BREAKPOINT = SRGB_BREAKPOINT / 12.92;

    private static final int CHANNELS = 4;

    private SrgbCodec() {
    }

    /**
     * The sRGB decoding function.
     *
     * @param c an sRGB value in {@code [0, 1]}
     * @return the linear value in {@code [0, 1]}
     * @throws IllegalArgumentException when {@code c} is NaN, infinite or outside {@code [0, 1]}
     */
    public static double toLinear(double c) {
        return linear(requireUnit(c));
    }

    /**
     * The sRGB encoding function.
     *
     * @param c a linear value in {@code [0, 1]}
     * @return the sRGB value in {@code [0, 1]}
     * @throws IllegalArgumentException when {@code c} is NaN, infinite or outside {@code [0, 1]}
     */
    public static double toSrgb(double c) {
        return srgb(requireUnit(c));
    }

    /**
     * Quantizes one value to a byte, {@code clamp(floor(c · 255 + 0.5), 0, 255)}.
     *
     * @param c a value in {@code [0, 1]}
     * @return the byte value in {@code [0, 255]}
     * @throws IllegalArgumentException when {@code c} is NaN, infinite or outside {@code [0, 1]}
     */
    public static int toByte(double c) {
        return quantize(requireUnit(c));
    }

    /**
     * Decodes interleaved 8 bit sRGB {@code R, G, B, A} bytes with straight alpha.
     *
     * @param rgba8 {@code 4 · width · height} bytes; read once, not kept; keep it unchanged until the call returns, since
     *              a concurrent write can mix old and new bytes in the result
     * @return {@link Result.Ok} with an {@link ColorSpace#SRGB} image, or {@link VisualRejectionReason#SIZE_UNSUPPORTED}
     *         when the width or height is outside {@code [1, 64]}
     * @throws IllegalArgumentException for a null array and, after the size check, for a length other than
     *                                  {@code 4 · width · height}
     */
    public static Result<RgbaImage> decode(byte[] rgba8, int width, int height) {
        if (rgba8 == null) {
            throw new IllegalArgumentException("rgba8 must not be null");
        }
        if (width < 1 || width > ImagePlane.MAX_SIZE || height < 1 || height > ImagePlane.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        // At most 64 · 64 · 4 after the size check, so the product cannot overflow.
        int pixels = width * height;
        if (rgba8.length != CHANNELS * pixels) {
            throw new IllegalArgumentException("a " + width + "x" + height + " RGBA image needs "
                    + CHANNELS * pixels + " bytes, got " + rgba8.length);
        }
        double[] r = new double[pixels];
        double[] g = new double[pixels];
        double[] b = new double[pixels];
        double[] a = new double[pixels];
        for (int i = 0, at = 0; i < pixels; i++, at += CHANNELS) {
            r[i] = (rgba8[at] & 0xff) / 255.0;
            g[i] = (rgba8[at + 1] & 0xff) / 255.0;
            b[i] = (rgba8[at + 2] & 0xff) / 255.0;
            a[i] = (rgba8[at + 3] & 0xff) / 255.0;
        }
        return new Result.Ok<>(RgbaImage.trusted(
                new ImagePlane(width, height, r, ColorSpace.SRGB),
                new ImagePlane(width, height, g, ColorSpace.SRGB),
                new ImagePlane(width, height, b, ColorSpace.SRGB),
                new ImagePlane(width, height, a, ColorSpace.LINEAR)));
    }

    /**
     * Encodes an image to interleaved 8 bit sRGB {@code R, G, B, A} bytes with straight alpha. Linear color planes are
     * converted to sRGB sample by sample on the way, with no intermediate plane.
     *
     * @return a new array of {@code 4 · width · height} bytes
     * @throws IllegalArgumentException for a null image
     */
    public static byte[] encode(RgbaImage image) {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }
        boolean linear = image.colorSpace() == ColorSpace.LINEAR;
        double[] r = image.r().storage();
        double[] g = image.g().storage();
        double[] b = image.b().storage();
        double[] a = image.alpha().storage();
        byte[] out = new byte[CHANNELS * r.length];
        for (int i = 0, at = 0; i < r.length; i++, at += CHANNELS) {
            out[at] = (byte) quantize(linear ? srgb(r[i]) : r[i]);
            out[at + 1] = (byte) quantize(linear ? srgb(g[i]) : g[i]);
            out[at + 2] = (byte) quantize(linear ? srgb(b[i]) : b[i]);
            out[at + 3] = (byte) quantize(a[i]);
        }
        return out;
    }

    /** The decoding function on a value already known to be in {@code [0, 1]}. */
    static double linear(double c) {
        double value = c <= SRGB_BREAKPOINT ? c / 12.92 : StrictMath.pow((c + 0.055) / 1.055, 2.4);
        return Math.min(value, 1.0) + 0.0;
    }

    /** The encoding function on a value already known to be in {@code [0, 1]}. */
    static double srgb(double c) {
        double value = c <= LINEAR_BREAKPOINT ? 12.92 * c : 1.055 * StrictMath.pow(c, 1 / 2.4) - 0.055;
        return Math.min(value, 1.0) + 0.0;
    }

    /** The encode rule on a value already known to be in {@code [0, 1]}. */
    static int quantize(double c) {
        return (int) Math.clamp((long) Math.floor(c * 255 + 0.5), 0, 255);
    }

    private static double requireUnit(double c) {
        if (!(c >= 0 && c <= 1)) {
            throw new IllegalArgumentException("value must be finite and in [0, 1], got " + c);
        }
        return c;
    }
}
