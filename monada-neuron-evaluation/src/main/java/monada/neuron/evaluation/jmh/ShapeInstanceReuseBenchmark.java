// ABOUTME: JMH comparison of instances that share one geometry by reference against a geometry copy or a raster each.
// ABOUTME: Measures in memory reuse only (issue #146, spec 0015 AC-13); it makes no claim about storage or disk.
package monada.neuron.evaluation.jmh;

import java.util.concurrent.TimeUnit;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Canonicalized;
import monada.neuron.visual.Circle;
import monada.neuron.visual.InstanceRasterizer;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;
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

/**
 * What it costs to hold {@code geometries x instancesPerGeometry} placed shapes in three representations (issue
 * #146), and what one instance render costs.
 *
 * <p>Arms: {@code instancesByReference} builds every {@link ShapeInstance} on geometries canonicalized once in
 * setup; {@code geometryCopyPerInstance} canonicalizes a fresh geometry for every instance, the only way to copy
 * one, which includes its 64x64 witness mask; {@code rasterPerInstance} keeps one rendered {@link BinaryMask} per
 * instance and no geometry at all; {@code renderOneInstance} is a single {@link InstanceRasterizer} render. Only the
 * raster and render arms read {@code size}. Poses are the eight non circle gold transforms of contract
 * {@code visual-geometry/1} Section 8.4, in order and repeated. Run with {@code -prof gc}: the measured number is
 * {@code gc.alloc.rate.norm}, which counts short lived objects too, so it bounds retained bytes from above.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@Threads(1)
@State(Scope.Benchmark)
public class ShapeInstanceReuseBenchmark {

    private static final double GRID = 4096.0;

    /** {@code tx, ty, scale, rotation} of Section 8.4 poses 1 to 8 for a non circle. */
    private static final double[][] POSES = {
            {0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x0.0p0},
            {0x1.999999999999ap-3, -0x1.999999999999ap-4, 0x1.8p-1, 0x0.0p0},
            {0x0.0p0, 0x0.0p0, 0x1.8p-2, 0x0.0p0},
            {0x0.0p0, 0x0.0p0, 0x1.8p-3, 0x0.0p0},
            {0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x1.0c152382d7365p-1},
            {0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x1.921fb54442d18p-1},
            {0x1.999999999999ap-4, 0x1.999999999999ap-4, 0x1.8p-2, 0x1.0c152382d7365p-2},
            {0x1.999999999999ap-2, 0x0.0p0, 0x1.8p-1, 0x0.0p0}};

    @Param({"1", "5"})
    int geometries;

    @Param({"1", "8", "64", "256"})
    int instancesPerGeometry;

    @Param({"32", "64"})
    int size;

    private final InstanceRasterizer rasterizer = new InstanceRasterizer();
    private ShapePrimitive[] primitives;
    private VisualGeometry[] shared;
    private ShapeInstance single;

    @Setup(Level.Trial)
    public void setup() {
        Triangle t3 = triangle(1475, 1065, 4096, 3031, 0, 3031);
        primitives = switch (geometries) {
            case 1 -> new ShapePrimitive[] {t3};
            case 5 -> new ShapePrimitive[] {new Circle(0.5, 0.5, 0.5), new Square(0.5, 0.5, 1, 0),
                    triangle(2048, 275, 4096, 3821, 0, 3821), triangle(2048, 1024, 4096, 3072, 0, 3072), t3};
            default -> throw new IllegalArgumentException("geometries must be 1 or 5, was " + geometries);
        };
        shared = new VisualGeometry[primitives.length];
        for (int g = 0; g < primitives.length; g++) {
            shared[g] = canonical(primitives[g]);
        }
        single = new ShapeInstance(canonical(t3), pose(4), 0);
    }

    private Triangle triangle(long x1, long y1, long x2, long y2, long x3, long y3) {
        return new Triangle(x1 / GRID, y1 / GRID, x2 / GRID, y2 / GRID, x3 / GRID, y3 / GRID);
    }

    private VisualGeometry canonical(ShapePrimitive primitive) {
        return switch (VisualGeometry.canonicalize(primitive)) {
            case Result.Ok<Canonicalized>(Canonicalized canonicalized) -> canonicalized.geometry();
            case Result.Rejected<Canonicalized> rejected ->
                    throw new IllegalStateException(primitive + " was rejected: " + rejected.rejection());
        };
    }

    private Transform2D pose(int index) {
        double[] p = POSES[index % POSES.length];
        return new Transform2D(p[0], p[1], p[2], p[3]);
    }

    /** Arm 1: every instance refers to one of the geometries built in setup. */
    @Benchmark
    public ShapeInstance[] instancesByReference() {
        ShapeInstance[] instances = new ShapeInstance[geometries * instancesPerGeometry];
        for (int i = 0; i < instances.length; i++) {
            instances[i] = new ShapeInstance(shared[i / instancesPerGeometry], pose(i), i);
        }
        return instances;
    }

    /** Arm 2: every instance gets its own freshly canonicalized geometry. */
    @Benchmark
    public ShapeInstance[] geometryCopyPerInstance() {
        ShapeInstance[] instances = new ShapeInstance[geometries * instancesPerGeometry];
        for (int i = 0; i < instances.length; i++) {
            instances[i] = new ShapeInstance(canonical(primitives[i / instancesPerGeometry]), pose(i), i);
        }
        return instances;
    }

    /** Arm 3: every instance is kept as its rendered mask at {@code size}, with no geometry. */
    @Benchmark
    public BinaryMask[] rasterPerInstance() {
        BinaryMask[] masks = new BinaryMask[geometries * instancesPerGeometry];
        for (int i = 0; i < masks.length; i++) {
            ShapeInstance instance = new ShapeInstance(shared[i / instancesPerGeometry], pose(i), i);
            masks[i] = switch (rasterizer.render(instance, size)) {
                case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
                case Result.Rejected<BinaryMask> rejected ->
                        throw new IllegalStateException("instance " + i + " was rejected: " + rejected.rejection());
            };
        }
        return masks;
    }

    /** Arm 4: one render of {@code T3} at pose 5 (turned 30 degrees) at {@code size}. */
    @Benchmark
    public Result<BinaryMask> renderOneInstance() {
        return rasterizer.render(single, size);
    }
}
