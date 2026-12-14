package monada.neuron.evaluation.jmh;

import java.util.concurrent.TimeUnit;
import monada.neuron.evaluation.numerics.SyntheticComposition;
import monada.neuron.evaluation.numerics.TrigArm;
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
 * Whole lifecycles of the synthetic composition of issue #231: layer construction, preparation, rotation changes and
 * every render are inside one operation. It is not the compositor of issue #150. Protocol:
 * {@code docs/experiments/numerical-kernel-v1.md}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(2)
@State(Scope.Benchmark)
public class SyntheticCompositionBenchmark {

    @Param({"STRICT", "ZERO_FAST", "PREPARED", "MEMO", "PORT", "PORT_SHARED", "PREPARED_PORT", "MATH"})
    private TrigArm arm;

    /** {@code layers:renders:changed percent:size:poses}. */
    @Param({"1:1:0:32:UNIQUE", "8:1:0:64:UNIQUE", "8:100:0:64:UNIQUE", "8:100:100:64:UNIQUE", "10:100:50:32:UNIQUE",
            "100:10:10:32:UNIQUE", "256:1:0:64:UNIQUE", "256:10:100:64:UNIQUE", "8:1000:0:32:UNIQUE",
            "8:100:0:64:CONTRACT"})
    private String workload;

    private SyntheticComposition composition;

    @Setup(Level.Trial)
    public void setup() {
        composition = composition(arm);
        long expected = composition(TrigArm.STRICT).run();
        if (arm.compatible() && composition.run() != expected) {
            throw new IllegalStateException(arm + " does not paint the pixels of StrictMath on " + workload);
        }
    }

    private SyntheticComposition composition(TrigArm trig) {
        String[] parts = workload.split(":");
        return new SyntheticComposition(trig, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]), Integer.parseInt(parts[3]), parts[4].equals("CONTRACT"));
    }

    @Benchmark
    public long lifecycle() {
        return composition.run();
    }
}
