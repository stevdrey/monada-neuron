// ABOUTME: Builds the fixed layer lists of the composition benchmark, runner and footprint (issue #150, spec 0017).
// ABOUTME: One definition of each workload, so the three tools measure the same layers.
package monada.neuron.evaluation.composition;

import java.util.ArrayList;
import java.util.List;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Canonicalized;
import monada.neuron.visual.Circle;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Composite;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.Flat;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.InstanceRasterizer;
import monada.neuron.visual.Layer;
import monada.neuron.visual.PrimitiveFitter;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;
import monada.neuron.visual.VisualGeometry;

/**
 * The workloads of spec 0017, table <i>Value sourcing</i>, rows "Benchmark". Layer {@code k} of an {@code n} layer
 * workload sits at {@code Transform2D(tx, ty, 0.25, rotation)} with {@code tx = -0.3 + 0.6 * ((k * 37) % 100) / 99}
 * and {@code ty = -0.3 + 0.6 * ((k * 61) % 100) / 99}, has ordinal {@code k} and palette color {@code k % 8}. The
 * rotated variant uses rotation {@code 1 + k / 256.0}: every angle is past 45 degrees and all are distinct.
 */
public final class CompositionWorkloads {

    /** The three fills of the benchmark: opaque flat, half transparent flat, and a 64x64 sRGB gradient texture. */
    public enum FillKind { FLAT, ALPHA, TEXTURE }

    private static final double GRID = 4096.0;
    private static final int FITS_PER_SHAPE = 40;

    /** Eight sRGB byte triples, in pose order (spec 0017, "fills of the eight layers of AC-14"). */
    private static final int[][] PALETTE = {
            {255, 0, 0}, {0, 160, 0}, {0, 0, 255}, {255, 200, 0},
            {0, 200, 200}, {200, 0, 200}, {128, 128, 128}, {255, 255, 255}};

    private final InstanceRasterizer rasterizer = new InstanceRasterizer();

    /** Palette color {@code k % 8} as an opaque flat fill. */
    public Flat palette(int k) {
        int[] rgb = PALETTE[k % PALETTE.length];
        return new Flat(rgb[0] / 255.0, rgb[1] / 255.0, rgb[2] / 255.0);
    }

    public ShapePrimitive circle() {
        return new Circle(0.5, 0.5, 0.5);
    }

    public ShapePrimitive square() {
        return new Square(0.5, 0.5, 1, 0);
    }

    /** The catalogue triangle {@code T2}. */
    public ShapePrimitive triangle() {
        return new Triangle(2048 / GRID, 1024 / GRID, 4096 / GRID, 3072 / GRID, 0 / GRID, 3072 / GRID);
    }

    /** The gold geometry of {@code m-cmp-23}: two squares side by side. */
    public ShapePrimitive twoSquares() {
        return new Composite(List.of(new Square(1024 / GRID, 2048 / GRID, 2048 / GRID, 0),
                new Square(3072 / GRID, 2048 / GRID, 2048 / GRID, 0)), List.of());
    }

    /** Two squares, each turned inside the composite, so the compiled test of the geometry holds two pairs. */
    public ShapePrimitive turnedSquares() {
        return new Composite(List.of(new Square(1024 / GRID, 2048 / GRID, 1024 / GRID, 5000 / GRID),
                new Square(3072 / GRID, 2048 / GRID, 1024 / GRID, 3000 / GRID)), List.of());
    }

    /** A fresh canonical geometry of {@code primitive}; two calls give equal geometries that are two objects. */
    public VisualGeometry canonical(ShapePrimitive primitive) {
        return switch (VisualGeometry.canonicalize(primitive)) {
            case Result.Ok<Canonicalized>(Canonicalized canonicalized) -> canonicalized.geometry();
            case Result.Rejected<Canonicalized> rejected -> throw new IllegalStateException(
                    primitive + " was rejected: " + rejected.rejection().reason());
        };
    }

    /** The pose of layer {@code k}. */
    public Transform2D pose(int k, boolean rotated) {
        return pose(k, rotated, 0, 0);
    }

    /** The pose of layer {@code k}, moved by {@code dx} along x and turned by {@code turn} more radians. */
    public Transform2D pose(int k, boolean rotated, double dx, double turn) {
        double tx = -0.3 + 0.6 * ((k * 37) % 100) / 99;
        double ty = -0.3 + 0.6 * ((k * 61) % 100) / 99;
        return new Transform2D(tx + dx, ty, 0.25, (rotated ? 1 + k / 256.0 : 0) + turn);
    }

    /** Pose {@code p} of the eight non circle poses of contract Section 8.4, {@code p} from 1 to 8. */
    public Transform2D eightPose(int p) {
        var gold = CompositionEvaluation.POSES.get(p - 1);
        return new Transform2D(gold.tx(), gold.ty(), gold.scale(), gold.rotation());
    }

    /** A 64x64 sRGB gradient: red grows with x, green with y, blue with both; opaque. */
    public RgbaImage gradientTexture() {
        int n = 64;
        double[] r = new double[n * n];
        double[] g = new double[n * n];
        double[] b = new double[n * n];
        double[] a = new double[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int at = y * n + x;
                r[at] = x / (double) (n - 1);
                g[at] = y / (double) (n - 1);
                b[at] = (x + y) / (double) (2 * n - 2);
                a[at] = 1;
            }
        }
        return switch (RgbaImage.of(plane(n, r, ColorSpace.SRGB), plane(n, g, ColorSpace.SRGB),
                plane(n, b, ColorSpace.SRGB), plane(n, a, ColorSpace.LINEAR))) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> image;
            case Result.Rejected<RgbaImage> rejected -> throw new IllegalStateException(
                    "the gradient texture was rejected: " + rejected.rejection().reason());
        };
    }

    /** The appearance of layer {@code k} for a fill kind; {@code texture} is read only for {@link FillKind#TEXTURE}. */
    public Appearance appearance(int k, FillKind fill, RgbaImage texture) {
        return switch (fill) {
            case FLAT -> new Appearance(palette(k), 1);
            case ALPHA -> new Appearance(palette(k), 0.5);
            case TEXTURE -> new Appearance(new Texture(texture), 1);
        };
    }

    /** {@code count} layers on one shared canonical circle. */
    public List<Layer> layers(int count, FillKind fill, boolean rotated) {
        VisualGeometry circle = canonical(circle());
        RgbaImage texture = fill == FillKind.TEXTURE ? gradientTexture() : null;
        List<Layer> layers = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            layers.add(new Layer(new ShapeInstance(circle, pose(k, rotated), k), appearance(k, fill, texture)));
        }
        return List.copyOf(layers);
    }

    /**
     * {@code count} opaque flat layers where layer {@code k} uses geometry {@code k % geometries.length} and the
     * ordinal {@code reversed ? count - 1 - k : k}.
     */
    public List<Layer> layersOn(VisualGeometry[] geometries, int count, boolean rotated, boolean reversed) {
        List<Layer> layers = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            layers.add(new Layer(new ShapeInstance(geometries[k % geometries.length], pose(k, rotated),
                    reversed ? count - 1 - k : k), new Appearance(palette(k), 1)));
        }
        return List.copyOf(layers);
    }

    /** One geometry at the eight poses, opaque palette colors, ordinal {@code p - 1} for pose {@code p}. */
    public List<Layer> eightPoses(VisualGeometry geometry) {
        List<Layer> layers = new ArrayList<>(8);
        for (int p = 1; p <= 8; p++) {
            layers.add(new Layer(new ShapeInstance(geometry, eightPose(p), p - 1),
                    new Appearance(palette(p - 1), 1)));
        }
        return List.copyOf(layers);
    }

    /** The four geometries of the scene {@code mixedKinds}: circle, square, triangle, turned squares. */
    public VisualGeometry[] mixedKinds() {
        return new VisualGeometry[] {canonical(circle()), canonical(square()), canonical(triangle()),
                canonical(turnedSquares())};
    }

    /**
     * Runs the fitter as the {@code fitted} JVM profile asks: 40 annotated fits of the two square composite at pose 1
     * and 40 plain fits of the triangle at pose 5, both masks at 64x64, with {@link FitThresholds#SELECTED}.
     *
     * @return how many of the 80 fits gave a hypothesis, so a caller can show the fitter did its work
     */
    public int fitAsTheFittedProfile() {
        PrimitiveFitter fitter = new PrimitiveFitter(FitThresholds.SELECTED);
        BinaryMask squares = mask(new ShapeInstance(canonical(twoSquares()), eightPose(1), 0));
        BinaryMask triangle = mask(new ShapeInstance(canonical(triangle()), eightPose(5), 0));
        Annotation annotation = new Annotation(List.of(PrimitiveKind.SQUARE, PrimitiveKind.SQUARE), List.of());
        int fitted = 0;
        for (int i = 0; i < FITS_PER_SHAPE; i++) {
            if (fitter.fit(squares, annotation) instanceof Result.Ok<FitResult>(FitResult.Hypotheses _)) {
                fitted++;
            }
            if (fitter.fit(triangle) instanceof Result.Ok<FitResult>(FitResult.Hypotheses _)) {
                fitted++;
            }
        }
        return fitted;
    }

    private BinaryMask mask(ShapeInstance instance) {
        return switch (rasterizer.render(instance, 64)) {
            case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
            case Result.Rejected<BinaryMask> rejected -> throw new IllegalStateException(
                    "the profile mask was rejected: " + rejected.rejection().reason());
        };
    }

    private ImagePlane plane(int n, double[] samples, ColorSpace space) {
        return switch (ImagePlane.of(n, n, samples, space)) {
            case Result.Ok<ImagePlane>(ImagePlane plane) -> plane;
            case Result.Rejected<ImagePlane> rejected -> throw new IllegalStateException(
                    "a texture plane was rejected: " + rejected.rejection().reason());
        };
    }
}
