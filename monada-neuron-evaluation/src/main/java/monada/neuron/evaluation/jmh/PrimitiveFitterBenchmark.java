package monada.neuron.evaluation.jmh;

import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.PrimitiveFitter;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.ShapePrimitive;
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
import org.openjdk.jmh.annotations.Warmup;

/**
 * Latency and allocation of one {@link PrimitiveFitter} call (issue #144), single thread, at 32x32 and 64x64.
 *
 * <p>Workloads, built in setup from analytic renders (no fixture file): {@code circle} (a posed circle, the cheapest
 * kind), {@code triangle} (the scalene {@code T3} turned 100 degrees, five candidates with a full rotation scan),
 * {@code composite} (a circle and a triangle, annotated) and {@code noise} (half the pixels lit at random, the worst
 * case: every pose search runs over a full raster and finds nothing). Contract {@code visual-geometry/1} Section 9.2
 * sets no latency budget for the fitter; the numbers are reported. Run with {@code -prof gc} for
 * {@code gc.alloc.rate.norm}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@State(Scope.Benchmark)
public class PrimitiveFitterBenchmark {

    @Param({"32", "64"})
    private int size;

    @Param({"circle", "triangle", "composite", "noise"})
    private String workload;

    private PrimitiveFitter fitter;
    private BinaryMask mask;
    private Annotation annotation;

    @Setup(Level.Trial)
    public void setup() {
        fitter = new PrimitiveFitter(FitThresholds.SELECTED);
        double unit = 1.0 / 4096;
        switch (workload) {
            case "circle" -> mask = render(new Circle(0.5, 0.5, 0.5), new Transform2D(0.07, -0.11, 0.62, 0));
            case "triangle" -> mask = render(new Triangle(1475 * unit, 1065 * unit, 1.0, 3031 * unit, 0, 3031 * unit),
                    new Transform2D(0.05, 0.02, 0.68, Math.toRadians(100)));
            case "composite" -> {
                mask = render(new Composite(List.of(new Circle(900 * unit, 0.5, 900 * unit),
                        new Triangle(2400 * unit, 1200 * unit, 1.0, 2900 * unit, 2400 * unit, 2900 * unit)), List.of()),
                        new Transform2D(0.02, -0.03, 0.8, 0));
                annotation = new Annotation(List.of(PrimitiveKind.CIRCLE, PrimitiveKind.TRIANGLE), List.of());
            }
            case "noise" -> {
                SplittableRandom random = new SplittableRandom(144);
                long[] words = new long[(size * size + 63) >>> 6];
                for (int bit = 0; bit < size * size; bit++) {
                    if (random.nextLong() < 0) {
                        words[bit >>> 6] |= 1L << bit;
                    }
                }
                mask = ok(BinaryMask.of(size, size, words));
            }
            default -> throw new IllegalArgumentException(workload);
        }
    }

    @Benchmark
    public Result<FitResult> fit() {
        return annotation == null ? fitter.fit(mask) : fitter.fit(mask, annotation);
    }

    private BinaryMask render(ShapePrimitive shape, Transform2D pose) {
        VisualGeometry geometry = ok(VisualGeometry.canonicalize(shape)).geometry();
        Transform2D canonicalPose = ok(VisualGeometry.canonicalize(shape)).pose();
        // The requested pose applied after the canonicalizing one: R(r) s (R(rc) sc (p - c) + tc) + c + t. Every
        // workload shape is unrotated (rc = 0), so the sum of rotations needs no wrapping.
        double cos = StrictMath.cos(pose.rotation());
        double sin = StrictMath.sin(pose.rotation());
        Transform2D placed = new Transform2D(
                pose.tx() + pose.scale() * (cos * canonicalPose.tx() - sin * canonicalPose.ty()),
                pose.ty() + pose.scale() * (sin * canonicalPose.tx() + cos * canonicalPose.ty()),
                pose.scale() * canonicalPose.scale(), pose.rotation() + canonicalPose.rotation());
        return ok(new ShapeHypothesis(geometry, placed, 1, 0).render(size));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
