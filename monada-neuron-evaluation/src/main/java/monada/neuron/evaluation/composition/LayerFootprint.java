// ABOUTME: Measures how many bytes stay reachable per set of layers, from the class histogram of the running JVM.
// ABOUTME: Run by hand; its TSV rows go into docs/benchmarks/visual-composition.md (issue #150, spec 0017 AC-22).
package monada.neuron.evaluation.composition;

import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.management.JMException;
import javax.management.ObjectName;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.Flat;
import monada.neuron.visual.Layer;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.VisualGeometry;

/**
 * Retained size of the benchmark's {@code lifecycle} layers: {@code 1}, {@code 8} and {@code 256} layers on the turned
 * squares composite, with one shared geometry or one rebuilt per layer. It holds many copies of a case, reads the
 * total bytes of live objects from {@code gcClassHistogram} with and without them, and divides the difference by the
 * number of copies. The histogram command collects garbage first, so only reachable objects count. The palette
 * colors are shared and not counted.
 *
 * <p>Output: one TSV row per case on standard output. Exit status {@code 2} when this JVM offers no class histogram.
 */
public final class LayerFootprint {

    private static final String LAYER_CLASS = Layer.class.getName();

    private final CompositionWorkloads workloads = new CompositionWorkloads();

    /** Shared palette fills, built once so no copy pays for a color. */
    private final Flat[] fills = new Flat[8];

    public LayerFootprint() {
        for (int k = 0; k < fills.length; k++) {
            fills[k] = workloads.palette(k);
        }
    }

    public static void main(String[] args) {
        System.exit(new LayerFootprint().execute(System.out, System.err));
    }

    int execute(PrintStream out, PrintStream err) {
        if (histogram().isEmpty()) {
            err.println("this JVM offers no class histogram (DiagnosticCommand gcClassHistogram)");
            return 2;
        }
        // The first measurement also pays for classes and caches the JVM loads once, so one is thrown away.
        retainedPerCopy(8, true, 1000);
        out.println("layers\tgeometry\tcopies\tretained_bytes_per_copy\tretained_bytes_per_layer");
        for (int layers : new int[] {1, 8, 256}) {
            for (boolean rebuilt : new boolean[] {false, true}) {
                int copies = layers == 256 ? 100 : 1000;
                long bytes = retainedPerCopy(layers, rebuilt, copies);
                out.println(layers + "\t" + (rebuilt ? "rebuilt" : "shared") + "\t" + copies + "\t" + bytes + "\t"
                        + bytes / layers);
            }
        }
        out.println("one_layer_object_bytes\t" + layerObjectBytes());
        return 0;
    }

    /** The layers of one copy: rotated, flat, on the turned squares, shared or rebuilt per layer. */
    List<Layer> build(int count, boolean rebuilt) {
        ShapePrimitive primitive = workloads.turnedSquares();
        VisualGeometry shared = rebuilt ? null : workloads.canonical(primitive);
        List<Layer> layers = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            layers.add(new Layer(new ShapeInstance(rebuilt ? workloads.canonical(primitive) : shared,
                    workloads.pose(k % 256, true), k), new Appearance(fills[k % fills.length], 1)));
        }
        return layers;
    }

    long retainedPerCopy(int layers, boolean rebuilt, int copies) {
        Object[] held = new Object[copies];
        long before = totalBytes(histogram().orElseThrow());
        for (int i = 0; i < copies; i++) {
            held[i] = build(layers, rebuilt);
        }
        long after = totalBytes(histogram().orElseThrow());
        // Read after the second histogram, so the copies are reachable while it runs.
        if (held[copies - 1] == null) {
            throw new IllegalStateException("the copies were not kept");
        }
        return (after - before) / copies;
    }

    /** The shallow size of one {@link Layer} object, from the histogram line of its class. */
    long layerObjectBytes() {
        List<Layer> held = build(1000, false);
        String histogram = histogram().orElseThrow();
        for (String line : histogram.lines().toList()) {
            String[] columns = line.trim().split("\\s+");
            if (columns.length >= 4 && columns[3].equals(LAYER_CLASS)) {
                long instances = Long.parseLong(columns[1]);
                long bytes = Long.parseLong(columns[2]);
                return held.isEmpty() ? 0 : bytes / instances;
            }
        }
        throw new IllegalStateException("the histogram has no line for " + LAYER_CLASS);
    }

    /** The {@code Total} line of a class histogram: instances, then bytes. */
    long totalBytes(String histogram) {
        for (String line : histogram.lines().toList()) {
            String[] columns = line.trim().split("\\s+");
            if (columns.length >= 3 && columns[0].equals("Total")) {
                return Long.parseLong(columns[2]);
            }
        }
        throw new IllegalStateException("the histogram has no Total line");
    }

    private Optional<String> histogram() {
        try {
            Object result = ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                    new Object[] {new String[0]}, new String[] {String[].class.getName()});
            return Optional.of((String) result);
        } catch (JMException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
