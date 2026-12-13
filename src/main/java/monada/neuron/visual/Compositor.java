// ABOUTME: The compositor of issue #150: paints a list of layers into one deterministic RGBA image.
// ABOUTME: Draws by ordinal with source over blending in linear light, allocating nothing per layer or per pixel.
package monada.neuron.visual;

import java.util.List;

/**
 * Composes {@link Layer layers} into one {@link RgbaImage} (contract {@code visual-geometry/1} Sections 4.4, 5 and 7).
 *
 * <p><b>Coverage.</b> A pixel belongs to a layer when its center, mapped through the inverse pose, is inside the
 * closed canonical shape: the decision of {@link CenterRuleRasterizer}, the same one {@link InstanceRasterizer} makes.
 * A layer that crosses an edge is clipped there, and a layer wholly outside the raster draws nothing.
 *
 * <p><b>Order.</b> Layers are drawn by {@link ShapeInstance#ordinal()} ascending; layers with equal ordinals are drawn
 * in list order. A later layer is drawn over an earlier one.
 *
 * <p><b>Color.</b> Each fill is converted to linear light, premultiplied by its alpha and blended source over onto a
 * transparent black canvas: {@code c = src · a + c · (1 − a)} per channel and {@code A = a + A · (1 − a)}, left to
 * right in {@code double}. The result is unpremultiplied (a pixel with alpha {@code 0} gets color {@code 0}) and
 * converted to the requested color space, so the returned image has straight alpha like every {@link RgbaImage}. A
 * {@link Texture} is read with nearest neighbour sampling in the canonical space of its shape, and its texel alpha
 * multiplies the appearance alpha. A layer with alpha {@code 0} draws nothing.
 *
 * <p><b>Reuse and memory.</b> A render reads each layer's geometry by reference and never copies, rebuilds or changes
 * one. Besides the four output sample arrays the compositor itself allocates a small fixed amount (under 1 KiB),
 * whatever the number of layers. One cost lies outside it: for a layer with a rotation other than zero the JDK's
 * {@code StrictMath.sin} and {@code cos} can allocate 64 bytes of scratch (JDK 27), so only unrotated layers are free
 * of allocation by construction. The list is read by index and is not copied: a caller must not change it during the
 * call.
 *
 * <p>Stateless and safe to share across threads. Two calls with equal input give bit identical images.
 */
public final class Compositor {

    static final int MAX_LAYERS = 256;

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    public Compositor() {
    }

    /**
     * Paints {@code layers} into a {@code w x h} image in color space {@code out}.
     *
     * @param layers at most 256 layers, possibly none; read by index and never changed
     * @param w the raster width, equal to {@code h} and in {@code [1, 64]}
     * @param h the raster height
     * @param out the color space of the returned color planes
     * @return the complete image, fully transparent with color {@code 0} for an empty list; or, first match wins,
     *         {@link VisualRejectionReason#SIZE_UNSUPPORTED} when {@code w != h} or {@code w} is outside
     *         {@code [1, 64]}, {@link VisualRejectionReason#CAP_EXCEEDED} for more than 256 layers, and
     *         {@link VisualRejectionReason#TRANSFORM_OUT_OF_RANGE} when any layer renders below two pixels at this
     *         size (Section 4.3). No partial image is ever returned.
     * @throws IllegalArgumentException for a null list or a null {@code out}, and, after the size and cap checks, for
     *                                  a null element anywhere in the list
     */
    public Result<RgbaImage> render(List<Layer> layers, int w, int h, ColorSpace out) {
        if (layers == null) {
            throw new IllegalArgumentException("layers must not be null");
        }
        if (out == null) {
            throw new IllegalArgumentException("out must not be null");
        }
        if (w != h || w < 1 || w > ImagePlane.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        int count = layers.size();
        if (count > MAX_LAYERS) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.CAP_EXCEEDED));
        }
        // Indexed loops only from here on: a for each loop or a stream over the list can allocate.
        for (int i = 0; i < count; i++) {
            if (layers.get(i) == null) {
                throw new IllegalArgumentException("layer " + i + " must not be null");
            }
        }
        for (int i = 0; i < count; i++) {
            ShapeInstance instance = layers.get(i).instance();
            // The expression of InstanceRasterizer.rendersAtLeastTwoPixels on the cached side, which allocates nothing.
            if (!(instance.geometry().smallerSide() * instance.transform().scale() * w >= 2)) {
                return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE));
            }
        }
        byte[] order = drawOrder(layers, count);

        double[] r = new double[w * w];
        double[] g = new double[w * w];
        double[] b = new double[w * w];
        double[] a = new double[w * w];
        CenterRuleRasterizer.Placement placement = null;
        for (int k = 0; k < count; k++) {
            Layer layer = layers.get(order == null ? k : order[k] & 0xff);
            Appearance appearance = layer.appearance();
            if (appearance.alpha() == 0) {
                continue;
            }
            ShapeInstance instance = layer.instance();
            Transform2D pose = instance.transform();
            CenterRuleRasterizer.PointTest shape = instance.geometry().pointTest();
            if (placement == null) {
                placement = rasterizer.unaimed();
            }
            placement.aim(shape, pose.tx(), pose.ty(), pose.scale(), pose.rotation());
            switch (appearance.fill()) {
                case Flat flat -> drawFlat(placement, flat, appearance.alpha(), w, r, g, b, a);
                case Texture texture -> drawTexture(placement, texture.image(), appearance.alpha(), w, r, g, b, a);
            }
        }
        unpremultiply(out, r, g, b, a);
        return new Result.Ok<>(RgbaImage.trusted(
                new ImagePlane(w, w, r, out),
                new ImagePlane(w, w, g, out),
                new ImagePlane(w, w, b, out),
                new ImagePlane(w, w, a, ColorSpace.LINEAR)));
    }

    /**
     * The list indices in draw order, or {@code null} when the list is already in draw order. A stable insertion sort
     * on at most 256 one byte indices, so equal ordinals keep list order.
     */
    private byte[] drawOrder(List<Layer> layers, int count) {
        boolean sorted = true;
        for (int i = 1; i < count && sorted; i++) {
            sorted = layers.get(i - 1).instance().ordinal() <= layers.get(i).instance().ordinal();
        }
        if (sorted) {
            return null;
        }
        byte[] order = new byte[count];
        for (int i = 0; i < count; i++) {
            int ordinal = layers.get(i).instance().ordinal();
            int at = i;
            // Integer.compare, not a subtraction: ordinals span the whole int range.
            while (at > 0 && Integer.compare(layers.get(order[at - 1] & 0xff).instance().ordinal(), ordinal) > 0) {
                order[at] = order[at - 1];
                at--;
            }
            order[at] = (byte) i;
        }
        return order;
    }

    private void drawFlat(CenterRuleRasterizer.Placement placement, Flat flat, double alpha, int n,
            double[] r, double[] g, double[] b, double[] a) {
        double red = SrgbCodec.toLinear(flat.r());
        double green = SrgbCodec.toLinear(flat.g());
        double blue = SrgbCodec.toLinear(flat.b());
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (placement.covers(x, y, n)) {
                    int at = y * n + x;
                    r[at] = red * alpha + r[at] * (1 - alpha);
                    g[at] = green * alpha + g[at] * (1 - alpha);
                    b[at] = blue * alpha + b[at] * (1 - alpha);
                    a[at] = alpha + a[at] * (1 - alpha);
                }
            }
        }
    }

    private void drawTexture(CenterRuleRasterizer.Placement placement, RgbaImage image, double layerAlpha, int n,
            double[] r, double[] g, double[] b, double[] a) {
        boolean srgb = image.colorSpace() == ColorSpace.SRGB;
        int width = image.width();
        int height = image.height();
        double[] texelR = image.r().storage();
        double[] texelG = image.g().storage();
        double[] texelB = image.b().storage();
        double[] texelA = image.alpha().storage();
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (placement.covers(x, y, n)) {
                    // covers has already required u and v inside [0, 1], so the texel index is always valid.
                    int tx = Math.min((int) Math.floor(placement.u(x, y, n) * width), width - 1);
                    int ty = Math.min((int) Math.floor(placement.v(x, y, n) * height), height - 1);
                    int texel = ty * width + tx;
                    double alpha = layerAlpha * texelA[texel];
                    double red = srgb ? SrgbCodec.toLinear(texelR[texel]) : texelR[texel];
                    double green = srgb ? SrgbCodec.toLinear(texelG[texel]) : texelG[texel];
                    double blue = srgb ? SrgbCodec.toLinear(texelB[texel]) : texelB[texel];
                    int at = y * n + x;
                    r[at] = red * alpha + r[at] * (1 - alpha);
                    g[at] = green * alpha + g[at] * (1 - alpha);
                    b[at] = blue * alpha + b[at] * (1 - alpha);
                    a[at] = alpha + a[at] * (1 - alpha);
                }
            }
        }
    }

    /**
     * Turns the premultiplied linear canvas into straight alpha color in {@code out}, in place. No clamp is needed:
     * every source value is at most {@code 1} and rounding is monotone, so an accumulated color never exceeds its
     * alpha and the quotient stays in {@code [0, 1]}.
     */
    private void unpremultiply(ColorSpace out, double[] r, double[] g, double[] b, double[] a) {
        boolean srgb = out == ColorSpace.SRGB;
        for (int i = 0; i < a.length; i++) {
            double alpha = a[i];
            if (alpha == 0) {
                r[i] = 0;
                g[i] = 0;
                b[i] = 0;
            } else if (srgb) {
                r[i] = SrgbCodec.toSrgb(r[i] / alpha);
                g[i] = SrgbCodec.toSrgb(g[i] / alpha);
                b[i] = SrgbCodec.toSrgb(b[i] / alpha);
            } else {
                r[i] = r[i] / alpha;
                g[i] = g[i] / alpha;
                b[i] = b[i] / alpha;
            }
        }
    }
}
