package monada.neuron.evaluation.numerics;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Where a layer keeps its rotation pairs, as whole lifecycles with the same poses and pixel work (issue #231, amendment
 * 2). It is a model for evaluation and not the compositor of issue #150.
 *
 * <p>Layers refer to one of four geometries. {@link Representation#PLAIN} holds no prepared value, so it is the fair
 * baseline for retained memory. The angles of a geometry never change; a change of a layer replaces its pose only.
 */
public final class RotationLifecycle {

    /** What a layer keeps between renders. */
    public enum Representation {
        /** Nothing: every render computes the pair of the pose and of the square. */
        PLAIN,
        /** The pair of the pose. */
        PREPARED_POSE,
        /** The pair of the pose, and a reference to a compiled geometry that all layers of that geometry share. */
        PREPARED_SHARED,
        /** Negative control: a compiled geometry for each layer, built again whenever the pose changes. */
        PREPARED_OWN
    }

    record Geometry(SyntheticPainter.Kind kind, double squareRotation) {
    }

    /** A geometry with the pair of its square, zero when it has none. */
    record CompiledGeometry(Geometry geometry, double sin, double cos) {
    }

    sealed interface Layer {
    }

    record PlainLayer(Geometry geometry, double tx, double ty, double scale, double rotation) implements Layer {
    }

    record PosedLayer(Geometry geometry, double tx, double ty, double scale, double rotation, double sin, double cos)
            implements Layer {
    }

    record CompiledLayer(CompiledGeometry geometry, double tx, double ty, double scale, double rotation, double sin,
                         double cos) implements Layer {
    }

    private final Representation representation;
    private final TrigArm arm;
    private final int renders;
    private final int changed;
    private final int size;
    private final SyntheticPainter painter;
    private final Geometry[] geometries;
    private final double[] rotations;
    private final double[] txs;
    private final double[] tys;
    private final double[] scales;

    /**
     * @param arm            the kernel; not {@link TrigArm#MEMO}, which needs a table
     * @param changedPercent share of the layers given a new rotation before every render but the first, rounded up
     */
    public RotationLifecycle(Representation representation, TrigArm arm, int layerCount, int renders,
                             int changedPercent, int size) {
        if (arm == TrigArm.MEMO || layerCount < 1 || renders < 1 || changedPercent < 0 || changedPercent > 100) {
            throw new IllegalArgumentException("unsupported lifecycle");
        }
        this.representation = representation;
        this.arm = arm;
        this.renders = renders;
        this.changed = (layerCount * changedPercent + 99) / 100;
        this.size = size;
        this.painter = new SyntheticPainter(size);
        SplittableRandom random = new SplittableRandom(231);
        SyntheticPainter.Kind[] kinds = SyntheticPainter.Kind.values();
        geometries = new Geometry[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            geometries[i] = new Geometry(kinds[i], random.nextDouble(0, Math.PI / 2));
        }
        rotations = random.doubles(layerCount + (long) changed * (renders - 1), -Math.PI, Math.PI).toArray();
        txs = random.doubles(layerCount, -0.3, 0.3).toArray();
        tys = random.doubles(layerCount, -0.3, 0.3).toArray();
        scales = random.doubles(layerCount, 0.2, 0.7).toArray();
    }

    /** One lifecycle: build every layer from raw poses, then render and change layers. Returns a checksum. */
    public long run() {
        double[] pair = new double[2];
        CompiledGeometry[] shared = compileShared(pair);
        Layer[] layers = build(shared, pair);
        int nextRotation = layers.length;
        int nextLayer = 0;
        long checksum = 0;
        for (int r = 0; r < renders; r++) {
            for (int c = 0; r > 0 && c < changed; c++) {
                layers[nextLayer] = layer(nextLayer, rotations[nextRotation++], shared, pair);
                nextLayer = nextLayer + 1 == layers.length ? 0 : nextLayer + 1;
            }
            checksum = checksum * 31 + painter.checksum(render(layers, pair));
        }
        return checksum;
    }

    /** Only the construction of the layers, preparation included. */
    public Object[] construct() {
        double[] pair = new double[2];
        return build(compileShared(pair), pair);
    }

    /** One render of layers from {@link #construct}. */
    public double[][] renderOnce(Object[] layers) {
        return render((Layer[]) layers, new double[2]);
    }

    /** The layer at {@code i} after a change of its pose alone. */
    Layer repose(Layer[] layers, int i, double rotation) {
        double[] pair = new double[2];
        CompiledGeometry[] shared = new CompiledGeometry[geometries.length];
        for (Layer layer : layers) {
            if (layer instanceof CompiledLayer compiled) {
                shared[compiled.geometry.geometry.kind.ordinal()] = compiled.geometry;
            }
        }
        return layer(i, rotation, shared, pair);
    }

    /** The distinct objects a caller keeps alive through {@code layers}: layers, geometries and compiled geometries. */
    Set<Object> retained(Object[] layers) {
        Set<Object> objects = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object layer : layers) {
            objects.add(layer);
            switch ((Layer) layer) {
                case PlainLayer plain -> objects.add(plain.geometry);
                case PosedLayer posed -> objects.add(posed.geometry);
                case CompiledLayer compiled -> {
                    objects.add(compiled.geometry);
                    objects.add(compiled.geometry.geometry);
                }
            }
        }
        return objects;
    }

    private CompiledGeometry[] compileShared(double[] pair) {
        if (representation != Representation.PREPARED_SHARED) {
            return null;
        }
        // Only the geometries some layer uses.
        CompiledGeometry[] shared = new CompiledGeometry[Math.min(geometries.length, txs.length)];
        for (int i = 0; i < shared.length; i++) {
            shared[i] = compile(geometries[i], pair);
        }
        return shared;
    }

    private CompiledGeometry compile(Geometry geometry, double[] pair) {
        if (!geometry.kind.hasSquare()) {
            return new CompiledGeometry(geometry, 0, 0);
        }
        arm.sinCos(geometry.squareRotation, null, pair);
        return new CompiledGeometry(geometry, pair[0], pair[1]);
    }

    private Layer[] build(CompiledGeometry[] shared, double[] pair) {
        Layer[] layers = new Layer[txs.length];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = layer(i, rotations[i], shared, pair);
        }
        return layers;
    }

    private Layer layer(int i, double rotation, CompiledGeometry[] shared, double[] pair) {
        Geometry geometry = geometries[i % geometries.length];
        if (representation == Representation.PLAIN) {
            return new PlainLayer(geometry, txs[i], tys[i], scales[i], rotation);
        }
        arm.sinCos(rotation, null, pair);
        double sin = pair[0];
        double cos = pair[1];
        if (representation == Representation.PREPARED_POSE) {
            return new PosedLayer(geometry, txs[i], tys[i], scales[i], rotation, sin, cos);
        }
        CompiledGeometry compiled = representation == Representation.PREPARED_SHARED
                ? shared[i % geometries.length] : compile(geometry, pair);
        return new CompiledLayer(compiled, txs[i], tys[i], scales[i], rotation, sin, cos);
    }

    private double[][] render(Layer[] layers, double[] pair) {
        double[][] planes = new double[4][size * size];
        for (int i = 0; i < layers.length; i++) {
            switch (layers[i]) {
                case PlainLayer l -> {
                    arm.sinCos(l.rotation, null, pair);
                    paint(planes, l.geometry, l.tx, l.ty, l.scale, i, pair[0], pair[1], pair);
                }
                case PosedLayer l -> paint(planes, l.geometry, l.tx, l.ty, l.scale, i, l.sin, l.cos, pair);
                case CompiledLayer l -> painter.paint(planes, l.geometry.geometry.kind, l.tx, l.ty, l.scale, i, l.sin,
                        l.cos, l.geometry.sin, l.geometry.cos);
            }
        }
        return planes;
    }

    /** Paints a layer whose geometry keeps no pair, computing it when the geometry has a square. */
    private void paint(double[][] planes, Geometry geometry, double tx, double ty, double scale, int index, double sin,
                       double cos, double[] pair) {
        if (geometry.kind.hasSquare()) {
            arm.sinCos(geometry.squareRotation, null, pair);
        } else {
            Arrays.fill(pair, 0);
        }
        painter.paint(planes, geometry.kind, tx, ty, scale, index, sin, cos, pair[0], pair[1]);
    }
}
