package monada.neuron.evaluation.jmh;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.Result;
import monada.neuron.visual.SrgbCodec;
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
 * Latency and allocation of the color planes and conversions of issue #147, single thread, at 32x32 and 64x64.
 *
 * <p>Workloads, built in setup (no fixture file): {@code gradient} (smooth ramps over both branches of the transfer
 * function, opaque) and {@code noise} (seeded random bytes in every channel, alpha included).
 *
 * <p>Baselines, with no color space conversion: {@code copyBytes} clones the 8 bit RGBA array, the cost of keeping
 * the bytes as they are; {@code identityRoundTrip} decodes to {@code double} planes and encodes back. The conversion
 * paths: {@code decode}, {@code toLinear}, {@code toSrgb}, {@code encodeSrgb}, {@code encodeLinear} (converts each
 * sample on the way out) and {@code linearRoundTrip} (decode, convert to linear, encode). Contract
 * {@code visual-geometry/1} Section 9.2 sets no budget for these operations; the numbers are reported. Run with
 * {@code -prof gc} for {@code gc.alloc.rate.norm}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@State(Scope.Benchmark)
public class ColorConversionBenchmark {

    @Param({"32", "64"})
    private int size;

    @Param({"gradient", "noise"})
    private String workload;

    private byte[] bytes;
    private RgbaImage srgb;
    private RgbaImage linear;

    @Setup(Level.Trial)
    public void setup() {
        bytes = new byte[4 * size * size];
        switch (workload) {
            case "gradient" -> {
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int at = 4 * (y * size + x);
                        bytes[at] = (byte) (255 * x / (size - 1));
                        bytes[at + 1] = (byte) (255 * y / (size - 1));
                        bytes[at + 2] = (byte) (255 * (x + y) / (2 * size - 2));
                        bytes[at + 3] = (byte) 255;
                    }
                }
            }
            case "noise" -> new SplittableRandom(147).nextBytes(bytes);
            default -> throw new IllegalArgumentException(workload);
        }
        srgb = ok(SrgbCodec.decode(bytes, size, size));
        linear = srgb.toLinear();
    }

    @Benchmark
    public byte[] copyBytes() {
        return bytes.clone();
    }

    @Benchmark
    public byte[] identityRoundTrip() {
        return SrgbCodec.encode(ok(SrgbCodec.decode(bytes, size, size)));
    }

    @Benchmark
    public Result<RgbaImage> decode() {
        return SrgbCodec.decode(bytes, size, size);
    }

    @Benchmark
    public RgbaImage toLinear() {
        return srgb.toLinear();
    }

    @Benchmark
    public RgbaImage toSrgb() {
        return linear.toSrgb();
    }

    @Benchmark
    public byte[] encodeSrgb() {
        return SrgbCodec.encode(srgb);
    }

    @Benchmark
    public byte[] encodeLinear() {
        return SrgbCodec.encode(linear);
    }

    @Benchmark
    public byte[] linearRoundTrip() {
        return SrgbCodec.encode(ok(SrgbCodec.decode(bytes, size, size)).toLinear());
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
