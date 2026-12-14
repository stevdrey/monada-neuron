package monada.neuron.evaluation.jmh;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.evaluation.numerics.FdlibmTrig;
import monada.neuron.evaluation.numerics.RotationMemo;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Sine and cosine candidates of issue #231 over 4,096 prepared angles, per angle. Each method has its own loop, so no
 * call site sees two candidates. The sum keeps every result alive and costs the same in each loop; {@link #identity}
 * measures it alone. Protocol: {@code docs/experiments/numerical-kernel-v1.md}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(2)
@State(Scope.Benchmark)
@OperationsPerInvocation(TrigKernelBenchmark.ANGLES)
public class TrigKernelBenchmark {

    static final int ANGLES = 4096;

    @Param({"ZERO", "SMALL", "SMALL_POLLUTED", "POSE", "REPEATED"})
    private String distribution;

    private final double[] pair = new double[2];
    private final RotationMemo memo = new RotationMemo(512);
    private double[] angles;

    @Setup(Level.Trial)
    public void setup() {
        if (distribution.equals("SMALL_POLLUTED")) {
            // Trains the profile of every method with angles that need a reduction, then measures small ones.
            angles = angles("POSE");
            double sum = 0;
            for (int i = 0; i < 2_000; i++) {
                sum += strictPair() + strictSin() + strictCos() + zeroFastPair() + memoPair() + portPair()
                        + portSharedPair() + mathPair();
            }
            if (Double.isNaN(sum)) {
                throw new IllegalStateException("finite angles gave NaN");
            }
        }
        angles = angles(distribution);
    }

    private double[] angles(String name) {
        SplittableRandom random = new SplittableRandom(231);
        double[] distinct = new double[64];
        for (int i = 0; i < distinct.length; i++) {
            distinct[i] = random.nextDouble(-Math.PI, Math.PI);
        }
        double[] values = new double[ANGLES];
        for (int i = 0; i < ANGLES; i++) {
            values[i] = switch (name) {
                case "ZERO" -> 0.0;
                case "SMALL", "SMALL_POLLUTED" -> random.nextDouble(-0.785, 0.785);
                case "POSE" -> random.nextDouble(-Math.PI, Math.PI);
                case "REPEATED" -> distinct[random.nextInt(distinct.length)];
                default -> throw new IllegalArgumentException("unknown distribution: " + name);
            };
        }
        return values;
    }

    @Benchmark
    public double identity() {
        double sum = 0;
        for (double x : angles) {
            sum += x;
        }
        return sum;
    }

    @Benchmark
    public double strictSin() {
        double sum = 0;
        for (double x : angles) {
            sum += StrictMath.sin(x);
        }
        return sum;
    }

    @Benchmark
    public double strictCos() {
        double sum = 0;
        for (double x : angles) {
            sum += StrictMath.cos(x);
        }
        return sum;
    }

    @Benchmark
    public double strictPair() {
        double sum = 0;
        for (double x : angles) {
            sum += StrictMath.sin(x) + StrictMath.cos(x);
        }
        return sum;
    }

    @Benchmark
    public double zeroFastPair() {
        double sum = 0;
        for (double x : angles) {
            sum += x == 0 ? x + 1.0 : StrictMath.sin(x) + StrictMath.cos(x);
        }
        return sum;
    }

    @Benchmark
    public double memoPair() {
        double sum = 0;
        for (double x : angles) {
            memo.sinCos(x, pair);
            sum += pair[0] + pair[1];
        }
        return sum;
    }

    @Benchmark
    public double portSin() {
        double sum = 0;
        for (double x : angles) {
            sum += FdlibmTrig.sin(x);
        }
        return sum;
    }

    @Benchmark
    public double portCos() {
        double sum = 0;
        for (double x : angles) {
            sum += FdlibmTrig.cos(x);
        }
        return sum;
    }

    @Benchmark
    public double portPair() {
        double sum = 0;
        for (double x : angles) {
            sum += FdlibmTrig.sin(x) + FdlibmTrig.cos(x);
        }
        return sum;
    }

    @Benchmark
    public double portSharedPair() {
        double sum = 0;
        for (double x : angles) {
            FdlibmTrig.sinCos(x, pair);
            sum += pair[0] + pair[1];
        }
        return sum;
    }

    @Benchmark
    public double mathPair() {
        double sum = 0;
        for (double x : angles) {
            sum += Math.sin(x) + Math.cos(x);
        }
        return sum;
    }
}
