package monada.neuron.evaluation.numerics;

import java.util.Arrays;

/**
 * An exact, bounded table of {@code StrictMath} sine and cosine pairs (issue #231). Direct mapped and keyed by the raw
 * bits of the angle: a hit returns the stored pair, a miss computes it and replaces the slot, so no value is ever
 * interpolated and the size never grows. Owned by one caller and not thread safe.
 */
public final class RotationMemo {

    private final long[] keys;
    private final double[] sines;
    private final double[] cosines;
    private final int shift;

    /** @param slots a power of two in {@code [2, 4096]} */
    public RotationMemo(int slots) {
        if (slots < 2 || slots > 4096 || Integer.bitCount(slots) != 1) {
            throw new IllegalArgumentException("slots must be a power of two in [2, 4096], was " + slots);
        }
        keys = new long[slots];
        sines = new double[slots];
        cosines = new double[slots];
        shift = 64 - Integer.numberOfTrailingZeros(slots);
        // Key 0 is +0.0, whose pair is (0, 1), so an untouched slot is a correct entry.
        Arrays.fill(cosines, 1.0);
    }

    /** Writes {@code sin(x)} to {@code out[0]} and {@code cos(x)} to {@code out[1]}. */
    public void sinCos(double x, double[] out) {
        long key = Double.doubleToRawLongBits(x);
        int slot = (int) (key * 0x9E3779B97F4A7C15L >>> shift);
        if (keys[slot] != key) {
            sines[slot] = StrictMath.sin(x);
            cosines[slot] = StrictMath.cos(x);
            keys[slot] = key;
        }
        out[0] = sines[slot];
        out[1] = cosines[slot];
    }
}
