package monada.neuron.evaluation.jmh;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Dft2d;
import monada.neuron.visual.Haar2d;
import monada.neuron.visual.ImageChannel;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.Inverse;
import monada.neuron.visual.Result;
import monada.neuron.visual.WaveletPyramid2D;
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
 * Latency and allocation of the Haar2D reference of issue #149, one plane, single thread, at full depth, at 8x8,
 * 16x16, 32x32 and 64x64, plus one rectangular power of two size (64x16, depth 4), with the DFT2D round trip of issue
 * #148 on the same plane as the baseline under identical dimensions.
 *
 * <p>Workload, built in setup (no fixture file): seeded uniform noise in {@code [0, 1]}. Neither transform has a data
 * dependent branch, so the content changes no timing.
 *
 * <p>Baselines: {@code copyPlane} copies the samples out of the plane, the cost of keeping the raw plane as it is;
 * {@code dftRoundTrip} is the DFT2D forward then inverse. The Haar paths: {@code forward}, {@code inverse} and
 * {@code roundTrip}. Contract {@code visual-geometry/1} Section 9.2 budgets Haar2D at levels 6 at {@code 2 ms} at 64x64
 * and fails V5 only on a 10x overrun. Run with {@code -prof gc} for {@code gc.alloc.rate.norm}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@State(Scope.Benchmark)
public class Haar2dBenchmark {

    @Param({"8x8", "16x16", "32x32", "64x64", "64x16"})
    private String size;

    private final Dft2d dft = new Dft2d();
    private Haar2d haar;
    private ImagePlane plane;
    private WaveletPyramid2D pyramid;

    @Setup(Level.Trial)
    public void setup() {
        String[] parts = size.split("x");
        int width = Integer.parseInt(parts[0]);
        int height = Integer.parseInt(parts[1]);
        haar = new Haar2d(Integer.numberOfTrailingZeros(Math.min(width, height)));
        SplittableRandom random = new SplittableRandom(149);
        double[] samples = new double[width * height];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = random.nextDouble();
        }
        plane = ok(ImagePlane.of(width, height, samples, ColorSpace.SRGB));
        pyramid = ok(haar.forward(plane, ImageChannel.R));
    }

    @Benchmark
    public double[] copyPlane() {
        return plane.samples();
    }

    @Benchmark
    public Result<WaveletPyramid2D> forward() {
        return haar.forward(plane, ImageChannel.R);
    }

    @Benchmark
    public Result<Inverse> inverse() {
        return haar.inverse(pyramid);
    }

    @Benchmark
    public Result<Inverse> roundTrip() {
        return haar.inverse(ok(haar.forward(plane, ImageChannel.R)));
    }

    @Benchmark
    public Result<Inverse> dftRoundTrip() {
        return dft.inverse(ok(dft.forward(plane, ImageChannel.R)));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
