package monada.neuron.evaluation.numerics;

import java.util.SplittableRandom;

/**
 * A synthetic stand in for the compositor of issue #150, which is not on the measured revision (issue #231). It is not
 * that compositor: it paints opaque layers in order into four fresh planes, and it exists to put the trigonometry of a
 * layer pose next to a realistic amount of pixel work. The pixel test is the arithmetic of {@code visual-geometry/1}
 * Section 4.4, limited to the box of the posed unit square.
 */
public final class SyntheticComposition {

    private static final double CENTER = 0.5;
    /** Rotations of Section 8.4 poses 1 to 8: five of eight are zero. */
    private static final double[] CONTRACT_ROTATIONS =
            {0, 0, 0, 0, 0x1.0c152382d7365p-1, 0x1.921fb54442d18p-1, 0x1.0c152382d7365p-2, 0};

    /** The canonical shapes layers cycle through. */
    enum Kind {
        CIRCLE, TRIANGLE, TURNED_SQUARE, CIRCLE_AND_TURNED_SQUARE;

        boolean hasSquare() {
            return this == TURNED_SQUARE || this == CIRCLE_AND_TURNED_SQUARE;
        }
    }

    /** Immutable pose, shape and, for the prepared arms, the two pairs (zero otherwise). */
    record Layer(Kind kind, double tx, double ty, double scale, double rotation, double squareRotation,
                 double sin, double cos, double squareSin, double squareCos) {
    }

    private final TrigArm arm;
    private final int layerCount;
    private final int renders;
    private final int changed;
    private final int size;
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
            checksum = checksum * 31 + checksum(render(layers, memo, pair));
        }
        return checksum;
    }

    /** The coverage plane of one layer at one pose, for comparing arms pixel by pixel. */
    double[] coverage(Kind kind, double tx, double ty, double scale, double rotation, double squareRotation) {
        double[] pose = new double[2];
        double[] square = new double[2];
        RotationMemo memo = arm == TrigArm.MEMO ? new RotationMemo(2) : null;
        arm.sinCos(rotation, memo, pose);
        arm.sinCos(squareRotation, memo, square);
        double[][] planes = new double[4][size * size];
        paint(planes, new Layer(kind, tx, ty, scale, rotation, squareRotation, 0, 0, 0, 0), 0, pose[0], pose[1],
                square[0], square[1]);
        return planes[3];
    }

    private Layer layer(int i, double rotation, RotationMemo memo, double[] pair) {
        Kind kind = Kind.values()[i & 3];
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
        int n = size;
        double[][] planes = {new double[n * n], new double[n * n], new double[n * n], new double[n * n]};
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
            paint(planes, layer, i, sin, cos, squareSin, squareCos);
        }
        return planes;
    }

    private void paint(double[][] planes, Layer layer, int index, double sin, double cos, double squareSin,
                       double squareCos) {
        int n = size;
        double half = layer.scale * (Math.abs(cos) + Math.abs(sin)) / 2;
        int minX = Math.max(0, (int) Math.floor((CENTER + layer.tx - half) * n - 0.5) - 1);
        int maxX = Math.min(n - 1, (int) Math.ceil((CENTER + layer.tx + half) * n - 0.5) + 1);
        int minY = Math.max(0, (int) Math.floor((CENTER + layer.ty - half) * n - 0.5) - 1);
        int maxY = Math.min(n - 1, (int) Math.ceil((CENTER + layer.ty + half) * n - 0.5) + 1);
        double shade = (index + 1) / 256.0;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                double qx = (x + 0.5) / n - CENTER - layer.tx;
                double qy = (y + 0.5) / n - CENTER - layer.ty;
                double u = (qx * cos + qy * sin) / layer.scale + CENTER;
                double v = (-qx * sin + qy * cos) / layer.scale + CENTER;
                if (u >= 0 && u <= 1 && v >= 0 && v <= 1 && contains(layer.kind, u, v, squareSin, squareCos)) {
                    int p = y * n + x;
                    planes[0][p] = shade;
                    planes[1][p] = 1 - shade;
                    planes[2][p] = shade * 0.5;
                    planes[3][p] = 1;
                }
            }
        }
    }

    private boolean contains(Kind kind, double u, double v, double s, double c) {
        return switch (kind) {
            case CIRCLE -> circle(u, v, 0.5, 0.5, 0.5);
            // The catalogue triangle T3 on the 1/4096 grid.
            case TRIANGLE -> edge(1475, 1065, 4096, 3031, u, v) && edge(4096, 3031, 0, 3031, u, v)
                    && edge(0, 3031, 1475, 1065, u, v);
            case TURNED_SQUARE -> square(u, v, 0.5, 0.5, 0.7, s, c);
            case CIRCLE_AND_TURNED_SQUARE -> circle(u, v, 0.25, 0.5, 0.25) || square(u, v, 0.7, 0.5, 0.4, s, c);
        };
    }

    private boolean circle(double u, double v, double cx, double cy, double r) {
        return (u - cx) * (u - cx) + (v - cy) * (v - cy) <= r * r;
    }

    private boolean square(double u, double v, double cx, double cy, double side, double s, double c) {
        double dx = u - cx;
        double dy = v - cy;
        return Math.abs(dx * c + dy * s) <= side / 2 && Math.abs(-dx * s + dy * c) <= side / 2;
    }

    private boolean edge(int ax, int ay, int bx, int by, double u, double v) {
        double unit = 1.0 / 4096;
        return (bx - ax) * unit * (v - ay * unit) - (by - ay) * unit * (u - ax * unit) >= 0;
    }

    /** Reads one plane, which holds the index of the top layer of every pixel. */
    private long checksum(double[][] planes) {
        long sum = 0;
        for (double value : planes[0]) {
            sum = sum * 31 + (long) (value * 256);
        }
        return sum;
    }
}
