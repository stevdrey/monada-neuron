package monada.neuron.evaluation.jmh;

import java.util.concurrent.TimeUnit;
import monada.neuron.evaluation.numerics.RotationLifecycle;
import monada.neuron.evaluation.numerics.RotationLifecycle.Representation;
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
 * Representations of a rotated layer (issue #231, amendment 2): the whole lifecycle, and its construction and one render
 * apart. Protocol: {@code docs/experiments/numerical-kernel-v1-amendment-2.md}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
@State(Scope.Benchmark)
public class RotationLifecycleBenchmark {

    /** {@code representation:kernel}. */
    @Param({"PLAIN:STRICT", "PLAIN:PORT", "PLAIN:PORT_SHARED", "PREPARED_POSE:STRICT", "PREPARED_SHARED:STRICT",
            "PREPARED_OWN:STRICT"})
    private String variant;

    /** {@code layers:renders:changed percent}; construction and one render read only the layers. */
    @Param({"1:1:0", "1:100:0", "1:100:100", "8:1:0", "8:100:0", "8:100:100", "256:1:0", "256:10:0", "256:10:100"})
    private String workload;

    private RotationLifecycle lifecycle;
    private Object[] layers;

    @Setup(Level.Trial)
    public void setup() {
        long expected = lifecycle(Representation.PLAIN, TrigArm.STRICT).run();
        // All representations run in every fork, so no variant starts with a cleaner profile than another.
        for (Representation representation : Representation.values()) {
            check(lifecycle(representation, TrigArm.STRICT), expected);
        }
        String[] parts = variant.split(":");
        lifecycle = lifecycle(Representation.valueOf(parts[0]), TrigArm.valueOf(parts[1]));
        check(lifecycle, expected);
        layers = lifecycle.construct();
    }

    private RotationLifecycle lifecycle(Representation representation, TrigArm arm) {
        String[] parts = workload.split(":");
        return new RotationLifecycle(representation, arm, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]), 64);
    }

    private void check(RotationLifecycle candidate, long expected) {
        if (candidate.run() != expected) {
            throw new IllegalStateException(variant + " does not paint the pixels of the baseline on " + workload);
        }
    }

    @Benchmark
    public long lifecycle() {
        return lifecycle.run();
    }

    @Benchmark
    public Object[] construct() {
        return lifecycle.construct();
    }

    @Benchmark
    public double[][] render() {
        return lifecycle.renderOnce(layers);
    }
}
