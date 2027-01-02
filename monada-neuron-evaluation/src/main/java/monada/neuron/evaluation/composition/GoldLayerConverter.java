// ABOUTME: Turns the gold layers of a shape render fixture into core layers the compositor can draw (issue #150).
// ABOUTME: The one place where corpus gold values become monada.neuron.visual types for the composition evaluation.
package monada.neuron.evaluation.composition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import monada.neuron.evaluation.visual.GoldLayer;
import monada.neuron.evaluation.visual.GoldShape;
import monada.neuron.evaluation.visual.GoldTransform;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Canonicalized;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.Fill;
import monada.neuron.visual.Flat;
import monada.neuron.visual.Layer;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.SrgbCodec;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;
import monada.neuron.visual.VisualGeometry;

/**
 * Converts corpus gold into core values (spec 0017, Value sourcing). It lives outside the fixture package because that
 * package is the gold reference and may not name a core visual type.
 *
 * <p>A gold shape is already canonical, so canonicalizing it must return the identity pose; any other pose means the
 * catalogue and the core disagree on the canonical form, and the converter stops instead of hiding it.
 */
public final class GoldLayerConverter {

    private static final double GRID = 4096.0;
    private static final Transform2D IDENTITY = new Transform2D(0, 0, 1, 0);

    /** Gives the decoded RGBA bytes of a texture fixture id at one size. */
    @FunctionalInterface
    public interface Textures {

        byte[] rgba(String fixtureId, int n);
    }

    /** The gold shape with every numerator divided by {@code 4096.0}. */
    public ShapePrimitive primitive(GoldShape shape) {
        return switch (shape) {
            case GoldShape.Circle c -> new Circle(c.cx() / GRID, c.cy() / GRID, c.r() / GRID);
            case GoldShape.Square s -> new Square(s.cx() / GRID, s.cy() / GRID, s.side() / GRID,
                    s.rotation() / GRID);
            case GoldShape.Triangle t -> new Triangle(t.x1() / GRID, t.y1() / GRID, t.x2() / GRID, t.y2() / GRID,
                    t.x3() / GRID, t.y3() / GRID);
            case GoldShape.Composite c -> new Composite(c.parts().stream().map(this::primitive).toList(),
                    c.holes().stream().map(this::primitive).toList());
        };
    }

    /**
     * The canonical geometry of a gold shape.
     *
     * @throws IllegalStateException when the core rejects the shape or returns a pose other than the identity
     */
    public VisualGeometry geometry(GoldShape shape) {
        ShapePrimitive primitive = primitive(shape);
        Canonicalized canonicalized = switch (VisualGeometry.canonicalize(primitive)) {
            case Result.Ok<Canonicalized>(Canonicalized value) -> value;
            case Result.Rejected<Canonicalized> rejected -> throw new IllegalStateException(
                    shape.print() + " was rejected: " + rejected.rejection().reason());
        };
        if (!canonicalized.pose().equals(IDENTITY)) {
            throw new IllegalStateException(shape.print() + " is not canonical: its pose is " + canonicalized.pose());
        }
        return canonicalized.geometry();
    }

    /** The gold pose as a core transform, the four doubles unchanged. */
    public Transform2D transform(GoldTransform pose) {
        return new Transform2D(pose.tx(), pose.ty(), pose.scale(), pose.rotation());
    }

    /** The annotation of a composite gold layer as core kinds; empty for a single primitive. */
    public Optional<Annotation> annotation(GoldLayer layer) {
        return layer.annotation().map(a -> new Annotation(kinds(a.parts()), kinds(a.holes())));
    }

    /**
     * The appearance of a gold layer. A flat color is {@code byte / 255.0}, a division and not a multiplication by a
     * reciprocal, so its last bit is the one the fixture renderer used.
     *
     * @param n the fixture size, which is also the size a texture fixture is taken at
     */
    public Appearance appearance(GoldLayer layer, int n, Textures textures) {
        Fill fill = switch (layer.fill()) {
            case GoldLayer.Flat flat -> new Flat(flat.r() / 255.0, flat.g() / 255.0, flat.b() / 255.0);
            case GoldLayer.Texture texture -> new Texture(image(textures.rgba(texture.fixtureId(), n), n,
                    texture.fixtureId()));
        };
        return new Appearance(fill, layer.alpha());
    }

    /**
     * The layers of one shape render id in {@code gold_layers} order: layer {@code i} gets ordinal {@code i}, and
     * layers with equal gold shapes share one geometry object.
     */
    public List<Layer> layers(List<GoldLayer> gold, int n, Textures textures) {
        Map<GoldShape, VisualGeometry> geometries = new HashMap<>();
        List<Layer> layers = new ArrayList<>(gold.size());
        for (int i = 0; i < gold.size(); i++) {
            GoldLayer layer = gold.get(i);
            VisualGeometry geometry = geometries.computeIfAbsent(layer.geometry(), this::geometry);
            layers.add(new Layer(new ShapeInstance(geometry, transform(layer.transform()), i),
                    appearance(layer, n, textures)));
        }
        return List.copyOf(layers);
    }

    /** A coverage render of the corpus ({@code 0} or {@code 255} per pixel, raster order) as a core mask. */
    public BinaryMask mask(byte[] coverage, int n) {
        if (coverage.length != n * n) {
            throw new IllegalArgumentException("coverage must hold " + n * n + " bytes, held " + coverage.length);
        }
        long[] words = new long[(n * n + 63) >>> 6];
        for (int i = 0; i < coverage.length; i++) {
            if (coverage[i] != 0) {
                words[i >>> 6] |= 1L << i;
            }
        }
        return switch (BinaryMask.of(n, n, words)) {
            case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
            case Result.Rejected<BinaryMask> rejected -> throw new IllegalArgumentException(
                    "a " + n + "x" + n + " coverage is not a mask: " + rejected.rejection().reason());
        };
    }

    private RgbaImage image(byte[] rgba, int n, String fixtureId) {
        return switch (SrgbCodec.decode(rgba, n, n)) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> image;
            case Result.Rejected<RgbaImage> rejected -> throw new IllegalStateException(
                    "texture " + fixtureId + " at " + n + " does not decode: " + rejected.rejection().reason());
        };
    }

    private List<PrimitiveKind> kinds(List<String> names) {
        return names.stream().map(name -> PrimitiveKind.valueOf(name.toUpperCase(Locale.ROOT))).toList();
    }
}
