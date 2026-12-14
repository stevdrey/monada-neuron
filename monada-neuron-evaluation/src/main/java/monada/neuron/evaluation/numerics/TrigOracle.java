package monada.neuron.evaluation.numerics;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Sine and cosine to about 60 digits by exact decimal conversion, reduction by a 110 digit pi and a Taylor series
 * (issue #231). Shares no code or constant with fdlibm. For arguments up to about {@code 1e6}; evaluation only.
 */
final class TrigOracle {

    private static final MathContext CONTEXT = new MathContext(110, RoundingMode.HALF_EVEN);
    private static final BigDecimal STOP = BigDecimal.ONE.movePointLeft(100);
    private static final BigDecimal HALF_PI = machinPi().divide(BigDecimal.TWO, CONTEXT);

    BigDecimal sin(double x) {
        return sinShifted(x, 0);
    }

    BigDecimal cos(double x) {
        return sinShifted(x, 1);
    }

    /** The distance of {@code value} from {@code exact} in units in the last place of the correctly rounded result. */
    double ulpError(double value, BigDecimal exact) {
        double rounded = exact.doubleValue();
        return new BigDecimal(value).subtract(exact).abs()
                .divide(new BigDecimal(Math.ulp(rounded)), CONTEXT).doubleValue();
    }

    private BigDecimal sinShifted(double x, int shift) {
        BigDecimal exact = new BigDecimal(x);
        BigInteger quadrant = exact.divide(HALF_PI, CONTEXT).setScale(0, RoundingMode.HALF_EVEN).toBigInteger();
        BigDecimal rest = exact.subtract(HALF_PI.multiply(new BigDecimal(quadrant)));
        int q = quadrant.add(BigInteger.valueOf(shift)).mod(BigInteger.valueOf(4)).intValue();
        BigDecimal value = series(rest, (q & 1) != 0);
        return (q & 2) != 0 ? value.negate() : value;
    }

    /** The Taylor series of sine, or of cosine, for an argument of at most pi/4. */
    private BigDecimal series(BigDecimal x, boolean cosine) {
        BigDecimal square = x.multiply(x, CONTEXT);
        BigDecimal term = cosine ? BigDecimal.ONE : x;
        BigDecimal sum = term;
        for (int k = cosine ? 1 : 2; term.signum() != 0 && term.abs().compareTo(STOP) > 0; k += 2) {
            term = term.multiply(square, CONTEXT).divide(BigDecimal.valueOf((long) k * (k + 1)), CONTEXT).negate();
            sum = sum.add(term, CONTEXT);
        }
        return sum;
    }

    /** pi = 16 atan(1/5) - 4 atan(1/239). */
    private static BigDecimal machinPi() {
        return inverseTangent(5).multiply(BigDecimal.valueOf(16)).subtract(
                inverseTangent(239).multiply(BigDecimal.valueOf(4)), CONTEXT);
    }

    private static BigDecimal inverseTangent(int inverse) {
        MathContext wide = new MathContext(130, RoundingMode.HALF_EVEN);
        BigDecimal power = BigDecimal.ONE.divide(BigDecimal.valueOf(inverse), wide);
        BigDecimal square = BigDecimal.valueOf((long) inverse * inverse);
        BigDecimal sum = power;
        for (int k = 3; power.compareTo(BigDecimal.ONE.movePointLeft(125)) > 0; k += 2) {
            power = power.divide(square, wide);
            BigDecimal term = power.divide(BigDecimal.valueOf(k), wide);
            sum = (k & 2) != 0 ? sum.subtract(term, wide) : sum.add(term, wide);
        }
        return sum;
    }
}
