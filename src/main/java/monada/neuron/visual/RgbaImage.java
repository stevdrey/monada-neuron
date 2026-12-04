package monada.neuron.visual;

/**
 * An immutable image of four named planes, {@code R}, {@code G}, {@code B} and {@code A}, of one size (contract
 * {@code visual-geometry/1} Sections 3.3 and 5).
 *
 * <p><b>Channels.</b> Channels are named planes, never positions in an array: {@link #r()}, {@link #g()},
 * {@link #b()} and {@link #alpha()}. The three color planes share one {@link ColorSpace}, which is the image's
 * {@link #colorSpace()}. They are display primaries with a transfer function, not three frequencies of light.
 *
 * <p><b>Alpha.</b> Alpha is straight (unassociated): color planes are never multiplied by alpha, and the alpha plane is
 * {@link ColorSpace#LINEAR} by definition. A pixel with alpha {@code 0} keeps the color it was given, so a transparent
 * white pixel stays white and survives a decode and encode unchanged. Premultiplication belongs to compositing
 * (contract Section 5, issue #150), which premultiplies in linear light, composites and unpremultiplies, setting the
 * color of a zero alpha result to {@code 0}; a premultiplied image is never stored in this type. Color space
 * conversions leave the alpha plane untouched and share it by reference.
 *
 * <p>An image is a value: planes are immutable, so the image holds them without copying, and two images with equal
 * planes are equal.
 */
public final class RgbaImage {

    private final ImagePlane r;
    private final ImagePlane g;
    private final ImagePlane b;
    private final ImagePlane alpha;

    private RgbaImage(ImagePlane r, ImagePlane g, ImagePlane b, ImagePlane alpha) {
        this.r = r;
        this.g = g;
        this.b = b;
        this.alpha = alpha;
    }

    /**
     * Builds an image from its four planes.
     *
     * @return {@link Result.Ok} with the image, or {@link VisualRejectionReason#COLOR_SPACE_MISMATCH} when the color
     *         planes are not all in one color space or the alpha plane is not {@link ColorSpace#LINEAR}
     * @throws IllegalArgumentException for a null plane or planes of different widths or heights
     */
    public static Result<RgbaImage> of(ImagePlane r, ImagePlane g, ImagePlane b, ImagePlane alpha) {
        if (r == null || g == null || b == null || alpha == null) {
            throw new IllegalArgumentException("planes must not be null");
        }
        if (!sameSize(r, g) || !sameSize(r, b) || !sameSize(r, alpha)) {
            throw new IllegalArgumentException("all four planes must have one size, got R " + size(r) + ", G "
                    + size(g) + ", B " + size(b) + ", A " + size(alpha));
        }
        if (g.colorSpace() != r.colorSpace() || b.colorSpace() != r.colorSpace()
                || alpha.colorSpace() != ColorSpace.LINEAR) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.COLOR_SPACE_MISMATCH));
        }
        return new Result.Ok<>(new RgbaImage(r, g, b, alpha));
    }

    /** Builds an image from planes this package has already checked. */
    static RgbaImage trusted(ImagePlane r, ImagePlane g, ImagePlane b, ImagePlane alpha) {
        return new RgbaImage(r, g, b, alpha);
    }

    public ImagePlane r() {
        return r;
    }

    public ImagePlane g() {
        return g;
    }

    public ImagePlane b() {
        return b;
    }

    /** The straight alpha plane, always {@link ColorSpace#LINEAR}. */
    public ImagePlane alpha() {
        return alpha;
    }

    /** The color space of {@link #r()}, {@link #g()} and {@link #b()}. */
    public ColorSpace colorSpace() {
        return r.colorSpace();
    }

    public int width() {
        return r.width();
    }

    public int height() {
        return r.height();
    }

    /** This image with linear color planes; the alpha plane is the same instance. */
    public RgbaImage toLinear() {
        return colorSpace() == ColorSpace.LINEAR
                ? this
                : new RgbaImage(r.toLinear(), g.toLinear(), b.toLinear(), alpha);
    }

    /** This image with sRGB color planes; the alpha plane is the same instance. */
    public RgbaImage toSrgb() {
        return colorSpace() == ColorSpace.SRGB
                ? this
                : new RgbaImage(r.toSrgb(), g.toSrgb(), b.toSrgb(), alpha);
    }

    private static boolean sameSize(ImagePlane first, ImagePlane second) {
        return first.width() == second.width() && first.height() == second.height();
    }

    private static String size(ImagePlane plane) {
        return plane.width() + "x" + plane.height();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RgbaImage image
                && r.equals(image.r)
                && g.equals(image.g)
                && b.equals(image.b)
                && alpha.equals(image.alpha);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * (31 * r.hashCode() + g.hashCode()) + b.hashCode()) + alpha.hashCode();
    }

    @Override
    public String toString() {
        return "RgbaImage[" + width() + "x" + height() + ", " + colorSpace() + ", straight alpha]";
    }
}
