package monada.neuron.evaluation.jmh;

import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.Contour;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.SignedDistanceField;
import monada.neuron.visual.Transform2D;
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
 * Latency and allocation of the contour and signed distance field views of issue #145, single thread, at 32x32 and
 * 64x64.
 *
 * <p>Workloads, built in setup from analytic renders (no fixture file): {@code circle} (one ring), {@code ring} (a
 * circle with a concentric hole: one outer and one hole ring) and {@code noise} (half the pixels lit at random, the
 * worst case: hundreds of rings and the most edges). {@code trace} is {@link Contour#of}, which traces and then
 * validates by filling and tracing again; {@code rasterize} fills an existing contour; {@code field} samples
 * {@link SignedDistanceField#of}. Contract {@code visual-geometry/1} Section 9.2 sets no budget for these operations;
 * the numbers are reported. Run with {@code -prof gc} for {@code gc.alloc.rate.norm}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@State(Scope.Benchmark)
public class ContourBenchmark {

    @Param({"32", "64"})
    private int size;

    @Param({"circle", "ring", "noise"})
    private String workload;

    private BinaryMask mask;
    private Contour contour;

    @Setup(Level.Trial)
    public void setup() {
        double unit = 1.0 / 4096;
        switch (workload) {
            case "circle" -> mask = render(new Circle(0.5, 0.5, 0.5));
            case "ring" -> mask = render(new Composite(List.of(new Circle(0.5, 0.5, 0.5)),
                    List.of(new Circle(0.5, 0.5, 1229 * unit))));
            case "noise" -> {
                SplittableRandom random = new SplittableRandom(145);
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
        contour = ok(Contour.of(mask));
    }

    @Benchmark
    public Result<Contour> trace() {
        return Contour.of(mask);
    }

    @Benchmark
    public Result<BinaryMask> rasterize() {
        return contour.rasterize(size);
    }

    @Benchmark
    public Result<SignedDistanceField> field() {
        return SignedDistanceField.of(contour, size);
    }

    private BinaryMask render(ShapePrimitive shape) {
        VisualGeometry geometry = ok(VisualGeometry.canonicalize(shape)).geometry();
        return ok(new ShapeHypothesis(geometry, new Transform2D(0.03, -0.02, 0.85, 0), 1, 0).render(size));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
