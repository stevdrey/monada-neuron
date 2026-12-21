// ABOUTME: JMH benchmark of the compositor of issue #150: render allocation and latency, baselines and lifecycle cost.
// ABOUTME: Its render rows are the gate evidence of V5 for the allocation budget (spec 0017, AC-13 and AC-22).
package monada.neuron.evaluation.jmh;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import monada.neuron.evaluation.composition.CompositionWorkloads;
import monada.neuron.evaluation.composition.DirectMaskFill;
import monada.neuron.evaluation.geometry.GeometryMetrics;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Compositor;
import monada.neuron.visual.Layer;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.VisualGeometry;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

/**
 * What one {@link Compositor#render} costs at 64x64, and what it is compared with. Settings are those of contract
 * {@code visual-geometry/1} Section 9.2: 2 forks, 5 warm up and 5 measurement iterations of one second, average
 * time, one thread. Run with {@code -prof gc}; the allocation number is {@code gc.alloc.rate.norm}.
 *
 * <p>Arms, each with its own state so parameters do not multiply across arms:
 * <ul>
 * <li>{@code render} and {@code renderScene}: one render of layers built in setup. Every row gates the allocation
 * budget of V5, the four output arrays plus 1 KiB.</li>
 * <li>{@code directMaskFill}: the reference that keeps one mask per layer. A baseline, reported.</li>
 * <li>{@code geometryCopyPerLayer}: a geometry canonicalized again for every layer inside the timed call, then the
 * render. The allocation control: at 256 layers it must land over the budget, which shows the measurement can see a
 * copied geometry.</li>
 * <li>{@code lifecycle}: everything from canonicalizing to the last render, reported and never gated.</li>
 * <li>{@code outputPlanes}: four {@code new double[4096]}, the plane allowance of the budget, measured in the same
 * kind of fork as the rows it is subtracted from.</li>
 * <li>{@code maskIou}: one IoU of two 64x64 masks, read against the {@code 0.1 ms} budget.</li>
 * </ul>
 *
 * <p>The profile {@code fitted} runs the primitive fitter in the trial setup before the layers are built, because the
 * JDK's trigonometry scratch was first seen in a JVM where the fitter had run (ADR 0054). {@code clean} does not.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@Threads(1)
@State(Scope.Benchmark)
public class CompositorBenchmark {

    static final int SIZE = 64;
    static final int REPEATS = 100;

    private final Compositor compositor = new Compositor();
    private final DirectMaskFill reference = new DirectMaskFill();
    private final CompositionWorkloads workloads = new CompositionWorkloads();
    private final GeometryMetrics metrics = new GeometryMetrics();

    /** The arm {@code render}: layers on one shared circle. */
    @State(Scope.Benchmark)
    public static class RenderState {

        @Param({"1", "10", "100", "256"})
        int layers;

        @Param({"flat", "alpha", "texture"})
        String fill;

        @Param({"unrotated", "rotated"})
        String pose;

        @Param({"clean", "fitted"})
        String profile;

        List<Layer> list;
        int fits;

        @Setup(Level.Trial)
        public void setup() {
            CompositionWorkloads workloads = new CompositionWorkloads();
            fits = profile.equals("fitted") ? workloads.fitAsTheFittedProfile() : 0;
            list = workloads.layers(layers, fillKind(fill), pose.equals("rotated"));
        }
    }

    /** The arm {@code renderScene}: four fixed scenes. */
    @State(Scope.Benchmark)
    public static class SceneState {

        @Param({"eightPoses", "turnedSquares", "unsorted", "mixedKinds"})
        String scene;

        @Param({"clean", "fitted"})
        String profile;

        List<Layer> list;
        int fits;

        @Setup(Level.Trial)
        public void setup() {
            CompositionWorkloads workloads = new CompositionWorkloads();
            fits = profile.equals("fitted") ? workloads.fitAsTheFittedProfile() : 0;
            list = switch (scene) {
                case "eightPoses" -> workloads.eightPoses(workloads.canonical(workloads.twoSquares()));
                case "turnedSquares" -> workloads.layersOn(
                        new VisualGeometry[] {workloads.canonical(workloads.turnedSquares())}, 256, true, false);
                case "unsorted" -> workloads.layersOn(
                        new VisualGeometry[] {workloads.canonical(workloads.circle())}, 256, true, true);
                case "mixedKinds" -> workloads.layersOn(workloads.mixedKinds(), 256, true, false);
                default -> throw new IllegalArgumentException("unknown scene " + scene);
            };
        }
    }

    /** The arms {@code directMaskFill} and {@code geometryCopyPerLayer}: unrotated layers on a circle. */
    @State(Scope.Benchmark)
    public static class BaselineState {

        @Param({"1", "10", "100", "256"})
        int layers;

        @Param({"flat", "alpha", "texture"})
        String fill;

        List<Layer> list;
        RgbaImage texture;

        @Setup(Level.Trial)
        public void setup() {
            CompositionWorkloads workloads = new CompositionWorkloads();
            list = workloads.layers(layers, fillKind(fill), false);
            texture = workloads.gradientTexture();
        }
    }

    /** The arm {@code lifecycle}: always after fitting, because preparation is where the trigonometry now happens. */
    @State(Scope.Benchmark)
    public static class LifecycleState {

        @Param({"8", "256"})
        int layers;

        @Param({"shared", "rebuilt"})
        String geometry;

        @Param({"prepare", "once", "repeated", "movingWith", "movingNew", "turningWith", "turningNew"})
        String phase;

        int fits;

        @Setup(Level.Trial)
        public void setup() {
            fits = new CompositionWorkloads().fitAsTheFittedProfile();
        }
    }

    /** The arm {@code maskIou}: the witness masks of the canonical circle and of the two squares. */
    @State(Scope.Benchmark)
    public static class IouState {

        BinaryMask circle;
        BinaryMask squares;

        @Setup(Level.Trial)
        public void setup() {
            CompositionWorkloads workloads = new CompositionWorkloads();
            circle = workloads.canonical(workloads.circle()).canonicalMask();
            squares = workloads.canonical(workloads.twoSquares()).canonicalMask();
        }
    }

    private static CompositionWorkloads.FillKind fillKind(String fill) {
        return switch (fill) {
            case "flat" -> CompositionWorkloads.FillKind.FLAT;
            case "alpha" -> CompositionWorkloads.FillKind.ALPHA;
            case "texture" -> CompositionWorkloads.FillKind.TEXTURE;
            default -> throw new IllegalArgumentException("unknown fill " + fill);
        };
    }

    @Benchmark
    public Result<RgbaImage> render(RenderState state) {
        return compositor.render(state.list, SIZE, SIZE, ColorSpace.SRGB);
    }

    @Benchmark
    public Result<RgbaImage> renderScene(SceneState state) {
        return compositor.render(state.list, SIZE, SIZE, ColorSpace.SRGB);
    }

    @Benchmark
    public RgbaImage directMaskFill(BaselineState state) {
        return reference.fill(state.list, SIZE, ColorSpace.SRGB);
    }

    @Benchmark
    public Result<RgbaImage> geometryCopyPerLayer(BaselineState state) {
        return compositor.render(copiedLayers(state), SIZE, SIZE, ColorSpace.SRGB);
    }

    /** The layers of the copy arm: equal to the shared ones, each on its own freshly canonicalized circle. */
    List<Layer> copiedLayers(BaselineState state) {
        CompositionWorkloads.FillKind fill = fillKind(state.fill);
        ShapePrimitive circle = workloads.circle();
        List<Layer> layers = new ArrayList<>(state.layers);
        for (int k = 0; k < state.layers; k++) {
            layers.add(new Layer(new ShapeInstance(workloads.canonical(circle), workloads.pose(k, false), k),
                    workloads.appearance(k, fill, state.texture)));
        }
        return layers;
    }

    @Benchmark
    public List<Layer> lifecycle(LifecycleState state, Blackhole blackhole) {
        return runLifecycle(state, blackhole::consume);
    }

    /** The body of the arm {@code lifecycle}; every render result goes to {@code sink}. */
    List<Layer> runLifecycle(LifecycleState state, Consumer<Object> sink) {
        boolean rebuilt = state.geometry.equals("rebuilt");
        List<Layer> layers = prepare(state.layers, rebuilt);
        if (state.phase.equals("prepare")) {
            return layers;
        }
        sink.accept(compositor.render(layers, SIZE, SIZE, ColorSpace.SRGB));
        if (state.phase.equals("once")) {
            return layers;
        }
        boolean turning = state.phase.startsWith("turning");
        boolean keepPair = state.phase.endsWith("With");
        for (int r = 1; r < REPEATS; r++) {
            if (!state.phase.equals("repeated")) {
                change(layers, r, turning, keepPair, rebuilt);
            }
            sink.accept(compositor.render(layers, SIZE, SIZE, ColorSpace.SRGB));
        }
        return layers;
    }

    /** Canonicalizes the turned squares, once or once per layer, and builds the rotated flat layers on them. */
    List<Layer> prepare(int count, boolean rebuilt) {
        ShapePrimitive primitive = workloads.turnedSquares();
        VisualGeometry shared = rebuilt ? null : workloads.canonical(primitive);
        List<Layer> layers = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            VisualGeometry geometry = rebuilt ? workloads.canonical(primitive) : shared;
            layers.add(new Layer(new ShapeInstance(geometry, workloads.pose(k, true), k),
                    new Appearance(workloads.palette(k), 1)));
        }
        return layers;
    }

    /**
     * Gives every layer its pose of change {@code r}: moved by {@code 0.001 * r} along x, or turned by
     * {@code 0.01 * r} more radians. {@code keepPair} goes through {@link Layer#withInstance}, which keeps the cosine
     * and the sine when the angle did not change; otherwise a new layer computes them again.
     */
    void change(List<Layer> layers, int r, boolean turning, boolean keepPair, boolean rebuilt) {
        ShapePrimitive primitive = rebuilt ? workloads.turnedSquares() : null;
        for (int k = 0; k < layers.size(); k++) {
            Layer layer = layers.get(k);
            VisualGeometry geometry = rebuilt ? workloads.canonical(primitive) : layer.instance().geometry();
            ShapeInstance instance = new ShapeInstance(geometry,
                    workloads.pose(k, true, turning ? 0 : 0.001 * r, turning ? 0.01 * r : 0), k);
            layers.set(k, keepPair ? layer.withInstance(instance) : new Layer(instance, layer.appearance()));
        }
    }

    @Benchmark
    public void outputPlanes(Blackhole blackhole) {
        blackhole.consume(new double[SIZE * SIZE]);
        blackhole.consume(new double[SIZE * SIZE]);
        blackhole.consume(new double[SIZE * SIZE]);
        blackhole.consume(new double[SIZE * SIZE]);
    }

    @Benchmark
    public double maskIou(IouState state) {
        return metrics.iou(state.circle, state.squares);
    }
}
