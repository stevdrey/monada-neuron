package monada.neuron.evaluation.numerics;

import java.util.SplittableRandom;

/**
 * A synthetic stand in for the compositor of issue #150, which is not on the measured revision (issue #231). It is not
 * that compositor: it paints opaque layers in order into four fresh planes, and it exists to put the trigonometry of a
 * layer pose next to a realistic amount of pixel work, which {@link SyntheticPainter} does.
 *
 * <p>Every arm keeps the same {@link Layer}, prepared fields included, so this class compares scratch and cycles but not
 * retained memory. {@link RotationLifecycle} compares representations.
 */
public final class SyntheticComposition {

    /** Rotations of Section 8.4 poses 1 to 8: five of eight are zero. */
    private static final double[] CONTRACT_ROTATIONS =
            {0, 0, 0, 0, 0x1.0c152382d7365p-1, 0x1.921fb54442d18p-1, 0x1.0c152382d7365p-2, 0};

    /** Immutable pose, shape and, for the prepared arms, the two pairs (zero otherwise). */
    record Layer(SyntheticPainter.Kind kind, double tx, double ty, double scale, double rotation, double squareRotation,
                 double sin, double cos, double squareSin, double squareCos) {
    }

    private final TrigArm arm;
    private final int layerCount;
    private final int renders;
    private final int changed;
    private final int size;
    private final SyntheticPainter painter;
    private final double[] rotations;
    private final double[] squareRotations;
    private final double[] txs;
    private final double[] tys;
    private final double[] scales;

    /**
     * @param changedPercent  share of the layers given a new rotation before every render but the first, rounded up
     * @param contractPoses whether pose rotations follow Section 8.4 instead of being unique and nonzero
     */
    public SyntheticComposition(TrigArm arm, int layerCount, int renders, int changedPercent, int size,
                                boolean contractPoses) {
        this.arm = arm;
        this.layerCount = layerCount;
        this.renders = renders;
        this.changed = (layerCount * changedPercent + 99) / 100;
        this.size = size;
        this.painter = new SyntheticPainter(size);
        SplittableRandom random = new SplittableRandom(231);
        int poses = layerCount + changed * (renders - 1);
        rotations = new double[poses];
        for (int i = 0; i < poses; i++) {
            rotations[i] = contractPoses ? CONTRACT_ROTATIONS[i % CONTRACT_ROTATIONS.length]
                    : random.nextDouble(-Math.PI, Math.PI);
        }
        squareRotations = new double[layerCount];
        txs = new double[layerCount];
        tys = new double[layerCount];
        scales = new double[layerCount];
        for (int i = 0; i < layerCount; i++) {
            squareRotations[i] = random.nextDouble(0, Math.PI / 2);
            txs[i] = random.nextDouble(-0.3, 0.3);
            tys[i] = random.nextDouble(-0.3, 0.3);
            scales[i] = random.nextDouble(0.2, 0.7);
        }
    }

    /** One lifecycle: build every layer from raw poses, then render and change layers. Returns a checksum. */
    public long run() {
        RotationMemo memo = arm == TrigArm.MEMO ? new RotationMemo(512) : null;
        double[] pair = new double[2];
        Layer[] layers = new Layer[layerCount];
        int nextRotation = 0;
        for (int i = 0; i < layerCount; i++) {
            layers[i] = layer(i, rotations[nextRotation++], memo, pair);
        }
        int nextLayer = 0;
        long checksum = 0;
        for (int r = 0; r < renders; r++) {
            if (r > 0) {
                for (int c = 0; c < changed; c++) {
                    layers[nextLayer] = layer(nextLayer, rotations[nextRotation++], memo, pair);
                    nextLayer = nextLayer + 1 == layerCount ? 0 : nextLayer + 1;
                }
            }
            checksum = checksum * 31 + painter.checksum(render(layers, memo, pair));
        }
        return checksum;
    }

    /** The coverage plane of one layer at one pose, for comparing arms pixel by pixel. */
    double[] coverage(SyntheticPainter.Kind kind, double tx, double ty, double scale, double rotation,
                      double squareRotation) {
        double[] pose = new double[2];
        double[] square = new double[2];
        RotationMemo memo = arm == TrigArm.MEMO ? new RotationMemo(2) : null;
        arm.sinCos(rotation, memo, pose);
        arm.sinCos(squareRotation, memo, square);
        double[][] planes = new double[4][size * size];
        painter.paint(planes, kind, tx, ty, scale, 0, pose[0], pose[1], square[0], square[1]);
        return planes[3];
    }

    private Layer layer(int i, double rotation, RotationMemo memo, double[] pair) {
        SyntheticPainter.Kind kind = SyntheticPainter.Kind.values()[i & 3];
        double sin = 0;
        double cos = 0;
        double squareSin = 0;
        double squareCos = 0;
        if (arm.prepared()) {
            arm.sinCos(rotation, memo, pair);
            sin = pair[0];
            cos = pair[1];
            if (kind.hasSquare()) {
                arm.sinCos(squareRotations[i], memo, pair);
                squareSin = pair[0];
                squareCos = pair[1];
            }
        }
        return new Layer(kind, txs[i], tys[i], scales[i], rotation, squareRotations[i], sin, cos, squareSin, squareCos);
    }

    private double[][] render(Layer[] layers, RotationMemo memo, double[] pair) {
        double[][] planes = new double[4][size * size];
        for (int i = 0; i < layers.length; i++) {
            Layer layer = layers[i];
            double sin = layer.sin;
            double cos = layer.cos;
            double squareSin = layer.squareSin;
            double squareCos = layer.squareCos;
            if (!arm.prepared()) {
                arm.sinCos(layer.rotation, memo, pair);
                sin = pair[0];
                cos = pair[1];
                if (layer.kind.hasSquare()) {
                    arm.sinCos(layer.squareRotation, memo, pair);
                    squareSin = pair[0];
                    squareCos = pair[1];
                }
            }
            painter.paint(planes, layer.kind, layer.tx, layer.ty, layer.scale, i, sin, cos, squareSin, squareCos);
        }
        return planes;
    }
}
