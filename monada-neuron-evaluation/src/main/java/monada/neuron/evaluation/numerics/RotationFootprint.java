package monada.neuron.evaluation.numerics;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import monada.neuron.evaluation.numerics.RotationLifecycle.CompiledGeometry;
import monada.neuron.evaluation.numerics.RotationLifecycle.CompiledLayer;
import monada.neuron.evaluation.numerics.RotationLifecycle.Geometry;
import monada.neuron.evaluation.numerics.RotationLifecycle.PlainLayer;
import monada.neuron.evaluation.numerics.RotationLifecycle.PosedLayer;
import monada.neuron.evaluation.numerics.RotationLifecycle.Representation;

/**
 * Bytes a caller keeps alive for the layers of {@link RotationLifecycle} (issue #231, amendment 2). The size of each
 * record is what this JVM takes from the heap for one instance, read from its allocation counter; the total counts every
 * distinct object once. It leaves out the array of layers, which every representation needs.
 */
public final class RotationFootprint {

    private static final int SAMPLES = 4096;

    private final ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private final Map<Class<?>, Long> sizes = new HashMap<>();

    public RotationFootprint() {
        Geometry geometry = new Geometry(SyntheticPainter.Kind.CIRCLE, 0);
        CompiledGeometry compiled = new CompiledGeometry(geometry, 0, 0);
        measure(() -> new Geometry(SyntheticPainter.Kind.CIRCLE, 0));
        measure(() -> new CompiledGeometry(geometry, 0, 0));
        measure(() -> new PlainLayer(geometry, 0, 0, 0, 0));
        measure(() -> new PosedLayer(geometry, 0, 0, 0, 0, 0, 0));
        measure(() -> new CompiledLayer(compiled, 0, 0, 0, 0, 0, 0));
    }

    /** Prints one TSV row for each representation and layer count of amendment 2. */
    public static void main(String[] args) {
        RotationFootprint footprint = new RotationFootprint();
        footprint.sizes.forEach((type, bytes) -> System.out.println("size\t" + type.getSimpleName() + "\t\t" + bytes));
        for (int layers : new int[] {1, 8, 256}) {
            for (Representation representation : Representation.values()) {
                System.out.println("retained\t" + representation + "\t" + layers + "\t"
                        + footprint.retained(representation, layers));
            }
        }
    }

    long retained(Representation representation, int layers) {
        RotationLifecycle lifecycle = new RotationLifecycle(representation, TrigArm.STRICT, layers, 1, 0, 32);
        return lifecycle.retained(lifecycle.construct()).stream().mapToLong(o -> sizes.get(o.getClass())).sum();
    }

    private void measure(Supplier<Object> source) {
        Object[] kept = new Object[SAMPLES]; // Every instance escapes into it, so none is optimized away.
        for (int round = 0; round < 2; round++) { // The first round links the code and is not read.
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < SAMPLES; i++) {
                kept[i] = source.get();
            }
            long bytes = threads.getCurrentThreadAllocatedBytes() - before;
            sizes.put(kept[0].getClass(), bytes / SAMPLES);
        }
    }
}
