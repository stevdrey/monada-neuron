package monada.neuron.evaluation.numerics;

/*
 * The sine and cosine algorithms below are a Java port of k_sin.c, k_cos.c, s_sin.c, s_cos.c and e_rem_pio2.c of
 * fdlibm 5.3, taken from https://www.netlib.org/fdlibm/ and not from the JDK sources. Their notice:
 *
 * ====================================================
 * Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
 *
 * Developed at SunSoft, a Sun Microsystems, Inc. business.
 * Permission to use, copy, modify, and distribute this
 * software is freely granted, provided that this notice
 * is preserved.
 * ====================================================
 */

/**
 * Experimental sine and cosine with the bits of {@link StrictMath} and no allocation (issue #231). Evaluation only: no
 * production code may call it without a separate decision.
 *
 * <p>{@code StrictMath} is specified to return what fdlibm returns, and Java arithmetic is strict IEEE 754, so running
 * the operations of fdlibm in their order gives its bits. The one change is where the reduced argument lives: the C
 * code and the JDK pass a two element array to the reduction, and here each function keeps the two parts in locals or
 * in the caller's array. Arguments above {@link #REDUCTION_LIMIT_HIGH_WORD} (about {@code 2^19 * pi/2}), infinities
 * and NaN go to {@code StrictMath} unchanged, so the third, table driven reduction of fdlibm is not ported.
 *
 * <p>Stateless. The scratch array of {@link #sinCos} belongs to the caller and must not be shared between threads.
 */
public final class FdlibmTrig {

    private static final int HIGH_WORD_MASK = 0x7fffffff;
    /** High word of pi/4: at or below it no reduction happens. */
    static final int QUARTER_PI_HIGH_WORD = 0x3fe921fb;
    /** High word of 3pi/4: below it fdlibm takes exactly one pi/2 and refines at most once. */
    private static final int THREE_QUARTER_PI_HIGH_WORD = 0x4002d97c;
    /** High word of 2^19 * pi/2, the last argument this class reduces itself. */
    static final int REDUCTION_LIMIT_HIGH_WORD = 0x413921fb;

    private static final double S1 = -1.66666666666666324348e-01;
    private static final double S2 = 8.33333333332248946124e-03;
    private static final double S3 = -1.98412698298579493134e-04;
    private static final double S4 = 2.75573137070700676789e-06;
    private static final double S5 = -2.50507602534068634195e-08;
    private static final double S6 = 1.58969099521155010221e-10;

    private static final double C1 = 4.16666666666666019037e-02;
    private static final double C2 = -1.38888888888741095749e-03;
    private static final double C3 = 2.48015872894767294178e-05;
    private static final double C4 = -2.75573143513906633035e-07;
    private static final double C5 = 2.08757232129817482790e-09;
    private static final double C6 = -1.13596475577881948265e-11;

    private static final double INV_PIO2 = 6.36619772367581382433e-01;
    private static final double PIO2_1 = 1.57079632673412561417e+00;
    private static final double PIO2_1T = 6.07710050650619224932e-11;
    private static final double PIO2_2 = 6.07710050630396597660e-11;
    private static final double PIO2_2T = 2.02226624879595063154e-21;
    private static final double PIO2_3 = 2.02226624871116645580e-21;
    private static final double PIO2_3T = 8.47842766036889956997e-32;

    /** High words of n * pi/2 for n in [1, 32]; an argument that matches one may lose bits to cancellation. */
    private static final int[] NPIO2_HIGH_WORD = {
            0x3FF921FB, 0x400921FB, 0x4012D97C, 0x401921FB, 0x401F6A7A, 0x4022D97C, 0x4025FDBB, 0x402921FB,
            0x402C463A, 0x402F6A7A, 0x4031475C, 0x4032D97C, 0x40346B9C, 0x4035FDBB, 0x40378FDB, 0x403921FB,
            0x403AB41B, 0x403C463A, 0x403DD85A, 0x403F6A7A, 0x40407E4C, 0x4041475C, 0x4042106C, 0x4042D97C,
            0x4043A28C, 0x40446B9C, 0x404534AC, 0x4045FDBB, 0x4046C6CB, 0x40478FDB, 0x404858EB, 0x404921FB};

    private FdlibmTrig() {
    }

    /** {@code StrictMath.sin(x)}, bit for bit. */
    public static double sin(double x) {
        int ix = highWord(x) & HIGH_WORD_MASK;
        if (ix <= QUARTER_PI_HIGH_WORD) {
            return kernelSin(x, 0.0, false);
        }
        if (ix > REDUCTION_LIMIT_HIGH_WORD) {
            return StrictMath.sin(x);
        }
        double value = reducedSin(Math.abs(x), ix, 0);
        return x < 0 ? -value : value;
    }

    /** {@code StrictMath.cos(x)}, bit for bit. */
    public static double cos(double x) {
        int ix = highWord(x) & HIGH_WORD_MASK;
        if (ix <= QUARTER_PI_HIGH_WORD) {
            return kernelCos(x, 0.0);
        }
        if (ix > REDUCTION_LIMIT_HIGH_WORD) {
            return StrictMath.cos(x);
        }
        return reducedSin(Math.abs(x), ix, 1);
    }

    /**
     * Writes {@code StrictMath.sin(x)} to {@code out[0]} and {@code StrictMath.cos(x)} to {@code out[1]}, with one
     * argument reduction for both.
     */
    public static void sinCos(double x, double[] out) {
        int ix = highWord(x) & HIGH_WORD_MASK;
        if (ix <= QUARTER_PI_HIGH_WORD) {
            out[0] = kernelSin(x, 0.0, false);
            out[1] = kernelCos(x, 0.0);
            return;
        }
        if (ix > REDUCTION_LIMIT_HIGH_WORD) {
            out[0] = StrictMath.sin(x);
            out[1] = StrictMath.cos(x);
            return;
        }
        double ax = Math.abs(x);
        int n = quadrant(ax, ix);
        double r = ax - n * PIO2_1;
        double w = n * PIO2_1T;
        double head = r - w;
        if (needsSecondRound(ix, n, head)) {
            double t = r;
            w = n * PIO2_2;
            r = t - w;
            w = n * PIO2_2T - ((t - r) - w);
            head = r - w;
            if (needsThirdRound(ix, head)) {
                t = r;
                w = n * PIO2_3;
                r = t - w;
                w = n * PIO2_3T - ((t - r) - w);
                head = r - w;
            }
        }
        double tail = (r - head) - w;
        double s = kernelSin(head, tail, true);
        double c = kernelCos(head, tail);
        boolean odd = (n & 1) != 0;
        double sin = odd ? c : s;
        double cos = odd ? s : c;
        out[0] = (n & 2) != 0 ^ x < 0 ? -sin : sin;
        out[1] = (n + 1 & 2) != 0 ? -cos : cos;
    }

    /** The sine of {@code ax + shift * pi/2} for {@code ax} in (pi/4, 2^19 pi/2], so a shift of 1 gives the cosine. */
    private static double reducedSin(double ax, int ix, int shift) {
        int n = quadrant(ax, ix);
        double r = ax - n * PIO2_1;
        double w = n * PIO2_1T;
        double head = r - w;
        if (needsSecondRound(ix, n, head)) {
            double t = r;
            w = n * PIO2_2;
            r = t - w;
            w = n * PIO2_2T - ((t - r) - w);
            head = r - w;
            if (needsThirdRound(ix, head)) {
                t = r;
                w = n * PIO2_3;
                r = t - w;
                w = n * PIO2_3T - ((t - r) - w);
                head = r - w;
            }
        }
        double tail = (r - head) - w;
        int q = n + shift;
        double value = (q & 1) != 0 ? kernelCos(head, tail) : kernelSin(head, tail, true);
        return (q & 2) != 0 ? -value : value;
    }

    /** The multiple of pi/2 to take from {@code ax}. Below 3pi/4 fdlibm fixes it at 1 instead of rounding. */
    private static int quadrant(double ax, int ix) {
        return ix < THREE_QUARTER_PI_HIGH_WORD ? 1 : (int) (ax * INV_PIO2 + 0.5);
    }

    /**
     * Whether fdlibm refines the reduction. Near pi/2 it goes straight to the second constant; there the subtraction
     * of the second round is exact, so the general formula gives the same parts as its special case.
     */
    private static boolean needsSecondRound(int ix, int n, double head) {
        if (ix < THREE_QUARTER_PI_HIGH_WORD) {
            return ix == 0x3ff921fb;
        }
        return !(n < 32 && ix != NPIO2_HIGH_WORD[n - 1]) && cancelledBits(ix, head) > 16;
    }

    private static boolean needsThirdRound(int ix, double head) {
        return ix >= THREE_QUARTER_PI_HIGH_WORD && cancelledBits(ix, head) > 49;
    }

    private static int cancelledBits(int ix, double head) {
        return (ix >> 20) - ((highWord(head) >> 20) & 0x7ff);
    }

    private static int highWord(double x) {
        return (int) (Double.doubleToRawLongBits(x) >>> 32);
    }

    private static double kernelSin(double x, double y, boolean hasTail) {
        int ix = highWord(x) & HIGH_WORD_MASK;
        if (ix < 0x3e400000) {
            return x;
        }
        double z = x * x;
        double v = z * x;
        double r = S2 + z * (S3 + z * (S4 + z * (S5 + z * S6)));
        return hasTail ? x - ((z * (0.5 * y - v * r) - y) - v * S1) : x + v * (S1 + z * r);
    }

    private static double kernelCos(double x, double y) {
        int ix = highWord(x) & HIGH_WORD_MASK;
        if (ix < 0x3e400000) {
            return 1.0;
        }
        double z = x * x;
        double r = z * (C1 + z * (C2 + z * (C3 + z * (C4 + z * (C5 + z * C6)))));
        if (ix < 0x3fd33333) {
            return 1.0 - (0.5 * z - (z * r - x * y));
        }
        double qx = ix > 0x3fe90000 ? 0.28125 : Double.longBitsToDouble((long) (ix - 0x00200000) << 32);
        double hz = 0.5 * z - qx;
        double a = 1.0 - qx;
        return a - (hz - (z * r - x * y));
    }
}
