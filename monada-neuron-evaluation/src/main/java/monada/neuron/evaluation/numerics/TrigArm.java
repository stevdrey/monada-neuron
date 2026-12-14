package monada.neuron.evaluation.numerics;

/** The sine and cosine candidates of {@code docs/experiments/numerical-kernel-v1.md} (issue #231). */
public enum TrigArm {
    STRICT(true),
    ZERO_FAST(true),
    /** The pair is computed once by {@code StrictMath} when a layer is built. */
    PREPARED(true),
    MEMO(true),
    PORT(true),
    PORT_SHARED(true),
    /** {@link #PREPARED}, filled by {@link #PORT_SHARED}. */
    PREPARED_PORT(true),
    /** Control: intrinsics whose bits differ from {@code StrictMath} and may differ between platforms. */
    MATH(false),
    /** Control: {@code StrictMath} moved by one ULP, which every bit comparison must catch. */
    PERTURBED(false);

    private final boolean compatible;

    TrigArm(boolean compatible) {
        this.compatible = compatible;
    }

    /** Whether the arm claims the bits of {@code StrictMath}. */
    public boolean compatible() {
        return compatible;
    }

    /** Whether a layer keeps its pair instead of computing it in every render. */
    public boolean prepared() {
        return this == PREPARED || this == PREPARED_PORT;
    }

    /**
     * Writes {@code sin(x)} to {@code out[0]} and {@code cos(x)} to {@code out[1]}.
     *
     * @param memo the caller's table, read only by {@link #MEMO}
     */
    public void sinCos(double x, RotationMemo memo, double[] out) {
        switch (this) {
            case STRICT, PREPARED -> {
                out[0] = StrictMath.sin(x);
                out[1] = StrictMath.cos(x);
            }
            case ZERO_FAST -> {
                if (x == 0) {
                    out[0] = x;
                    out[1] = 1.0;
                } else {
                    out[0] = StrictMath.sin(x);
                    out[1] = StrictMath.cos(x);
                }
            }
            case MEMO -> memo.sinCos(x, out);
            case PORT -> {
                out[0] = FdlibmTrig.sin(x);
                out[1] = FdlibmTrig.cos(x);
            }
            case PORT_SHARED, PREPARED_PORT -> FdlibmTrig.sinCos(x, out);
            case MATH -> {
                out[0] = Math.sin(x);
                out[1] = Math.cos(x);
            }
            case PERTURBED -> {
                out[0] = Math.nextUp(StrictMath.sin(x));
                out[1] = Math.nextUp(StrictMath.cos(x));
            }
        }
    }
}
