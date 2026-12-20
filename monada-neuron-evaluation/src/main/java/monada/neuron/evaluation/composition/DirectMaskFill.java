// ABOUTME: The direct mask fill reference of issue #150: one mask per layer, then the Section 5 blend from the masks.
// ABOUTME: Never calls Compositor and ignores ordinals, so a compositor defect cannot repeat itself in the reference.
package monada.neuron.evaluation.composition;

import java.util.List;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Flat;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.InstanceRasterizer;
import monada.neuron.visual.Layer;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.SrgbCodec;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;

/**
 * Paints layers the plain way (contract {@code visual-geometry/1} Section 9.2, "direct mask fill"): render each
 * layer to its own {@link BinaryMask} with {@link InstanceRasterizer}, then blend the masks source over in linear
 * light with the expressions of Section 5. It is what the compositor is compared with, in the runner and in the
 * benchmark.
 *
 * <p>It draws in <b>list order</b> and never reads an ordinal: the caller hands the layers over already in draw order.
 * A compositor that sorts wrongly therefore disagrees with this class instead of agreeing by construction. It holds a
 * mask per layer and maps every covered texture pixel through {@link Transform2D#applyInverse}, so it allocates per
 * layer and per pixel; that cost is the baseline the compositor is measured against.
 */
public final class DirectMaskFill {

    private final InstanceRasterizer rasterizer = new InstanceRasterizer();

    /**
     * Paints {@code layers} in list order into an {@code n x n} image in color space {@code out}.
     *
     * @throws IllegalArgumentException when a layer does not render at this size
     */
    public RgbaImage fill(List<Layer> layers, int n, ColorSpace out) {
        BinaryMask[] masks = new BinaryMask[layers.size()];
        for (int i = 0; i < masks.length; i++) {
            masks[i] = switch (rasterizer.render(layers.get(i).instance(), n)) {
                case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
                case Result.Rejected<BinaryMask> rejected -> throw new IllegalArgumentException(
                        "layer " + i + " does not render at " + n + ": " + rejected.rejection().reason());
            };
        }
        double[] r = new double[n * n];
        double[] g = new double[n * n];
        double[] b = new double[n * n];
        double[] a = new double[n * n];
        for (int i = 0; i < masks.length; i++) {
            Appearance appearance = layers.get(i).appearance();
            switch (appearance.fill()) {
                case Flat flat -> blendFlat(masks[i], flat, appearance.alpha(), n, r, g, b, a);
                case Texture texture -> blendTexture(masks[i], layers.get(i).instance().transform(), texture.image(),
                        appearance.alpha(), n, r, g, b, a);
            }
        }
        for (int i = 0; i < a.length; i++) {
            double alpha = a[i];
            r[i] = color(r[i], alpha, out);
            g[i] = color(g[i], alpha, out);
            b[i] = color(b[i], alpha, out);
        }
        return image(RgbaImage.of(plane(n, r, out), plane(n, g, out), plane(n, b, out),
                plane(n, a, ColorSpace.LINEAR)));
    }

    private void blendFlat(BinaryMask mask, Flat flat, double alpha, int n, double[] r, double[] g, double[] b,
                           double[] a) {
        double red = SrgbCodec.toLinear(flat.r());
        double green = SrgbCodec.toLinear(flat.g());
        double blue = SrgbCodec.toLinear(flat.b());
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (mask.get(x, y)) {
                    int at = y * n + x;
                    r[at] = red * alpha + r[at] * (1 - alpha);
                    g[at] = green * alpha + g[at] * (1 - alpha);
                    b[at] = blue * alpha + b[at] * (1 - alpha);
                    a[at] = alpha + a[at] * (1 - alpha);
                }
            }
        }
    }

    private void blendTexture(BinaryMask mask, Transform2D pose, RgbaImage image, double layerAlpha, int n,
                              double[] r, double[] g, double[] b, double[] a) {
        boolean srgb = image.colorSpace() == ColorSpace.SRGB;
        int width = image.width();
        int height = image.height();
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (mask.get(x, y)) {
                    double[] point = pose.applyInverse((x + 0.5) / n, (y + 0.5) / n);
                    int tx = Math.clamp((int) Math.floor(point[0] * width), 0, width - 1);
                    int ty = Math.clamp((int) Math.floor(point[1] * height), 0, height - 1);
                    double alpha = layerAlpha * image.alpha().sample(tx, ty);
                    double red = image.r().sample(tx, ty);
                    double green = image.g().sample(tx, ty);
                    double blue = image.b().sample(tx, ty);
                    if (srgb) {
                        red = SrgbCodec.toLinear(red);
                        green = SrgbCodec.toLinear(green);
                        blue = SrgbCodec.toLinear(blue);
                    }
                    int at = y * n + x;
                    r[at] = red * alpha + r[at] * (1 - alpha);
                    g[at] = green * alpha + g[at] * (1 - alpha);
                    b[at] = blue * alpha + b[at] * (1 - alpha);
                    a[at] = alpha + a[at] * (1 - alpha);
                }
            }
        }
    }

    private double color(double premultiplied, double alpha, ColorSpace out) {
        if (alpha == 0) {
            return 0;
        }
        double straight = premultiplied / alpha;
        return out == ColorSpace.SRGB ? SrgbCodec.toSrgb(straight) : straight;
    }

    private ImagePlane plane(int n, double[] samples, ColorSpace space) {
        return switch (ImagePlane.of(n, n, samples, space)) {
            case Result.Ok<ImagePlane>(ImagePlane plane) -> plane;
            case Result.Rejected<ImagePlane> rejected -> throw new IllegalArgumentException(
                    "a " + n + "x" + n + " plane was rejected: " + rejected.rejection().reason());
        };
    }

    private RgbaImage image(Result<RgbaImage> result) {
        return switch (result) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> image;
            case Result.Rejected<RgbaImage> rejected -> throw new IllegalArgumentException(
                    "the planes do not form an image: " + rejected.rejection().reason());
        };
    }
}
