import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import monada.neuron.visual.*;

/**
 * Follow-up of issue #231, added after the protocol: bytes allocated by rendering the eight non circle poses of
 * {@code visual-geometry/1} Section 8.4 one by one with the production {@code InstanceRasterizer}. Run it against the
 * base and the port copy of the core; the difference is the scratch of StrictMath. It is not the compositor of #150.
 *
 * <p>No pose passes pi/4, so StrictMath never reduces an argument here and C2 may remove its scratch. With the argument
 * {@code fit} the geometry is fitted first, as issue #150 plans, and the fitter calls StrictMath with large angles.
 *
 * <p>{@code java -cp <variant>/build/classes/java/main EightPoseAllocation.java [fit]}
 */
class EightPoseAllocation {

    private static final double[][] POSES = {{0, 0, 0.75, 0}, {0.2, -0.1, 0.75, 0}, {0, 0, 0.375, 0}, {0, 0, 0.1875, 0},
            {0, 0, 0.75, 0x1.0c152382d7365p-1}, {0, 0, 0.75, 0x1.921fb54442d18p-1},
            {0.1, 0.1, 0.375, 0x1.0c152382d7365p-2}, {0.4, 0, 0.75, 0}};

    static int sink;

    public static void main(String[] args) {
        if (args.length > 0) {
            fit();
        }
        measure("m-cmp-02 no square", composite(new Circle(g(2731), g(1130), g(894)),
                new Triangle(g(3351), g(1005), 1, g(1750), g(3351), g(1750)), new Circle(g(1489), g(2371), g(1489))));
        measure("m-cmp-21 one square", composite(new Circle(g(819), g(2048), g(819)),
                new Square(g(2048), g(2048), g(819), 0), new Circle(g(3277), g(2048), g(819))));
        measure("m-cmp-23 two squares", composite(new Square(g(1024), g(2048), g(2048), 0),
                new Square(g(3072), g(2048), g(2048), 0)));
    }

    private static void fit() {
        BinaryMask mask = composite(new Triangle(g(3351), g(1005), 1, g(1750), g(3351), g(1750))).canonicalMask();
        PrimitiveFitter fitter = new PrimitiveFitter(FitThresholds.SELECTED);
        for (int i = 0; i < 40; i++) {
            sink += fitter.fit(mask).hashCode();
        }
    }

    private static double g(int k) {
        return k / 4096.0;
    }

    private static VisualGeometry composite(ShapePrimitive... parts) {
        return switch (VisualGeometry.canonicalize(new Composite(List.of(parts), List.of()))) {
            case Result.Ok<Canonicalized> ok -> ok.value().geometry();
            case Result.Rejected<Canonicalized> rejected -> throw new IllegalStateException("" + rejected);
        };
    }

    private static void measure(String name, VisualGeometry geometry) {
        ShapeInstance[] instances = new ShapeInstance[POSES.length];
        for (int i = 0; i < instances.length; i++) {
            double[] p = POSES[i];
            instances[i] = new ShapeInstance(geometry, new Transform2D(p[0], p[1], p[2], p[3]), i);
        }
        InstanceRasterizer rasterizer = new InstanceRasterizer();
        var threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long bytes = 0;
        int rounds = 2000;
        for (int block = 0; block < 6; block++) {
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int r = 0; r < rounds; r++) {
                for (ShapeInstance instance : instances) {
                    sink += rasterizer.render(instance, 64).hashCode();
                }
            }
            bytes = threads.getCurrentThreadAllocatedBytes() - before;
        }
        System.out.printf("%-22s %8.1f bytes per eight renders%n", name, bytes / (double) rounds);
    }
}
