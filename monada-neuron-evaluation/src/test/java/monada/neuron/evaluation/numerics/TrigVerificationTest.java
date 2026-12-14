package monada.neuron.evaluation.numerics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.BiFunction;
import java.util.stream.Stream;
import monada.neuron.evaluation.numerics.TrigVerification.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;

class TrigVerificationTest {

    /** Recorded on Linux x86_64; a run on another architecture replays the same inputs against it. */
    private static final String STRICT_MATH_DIGEST = "c7766d9ea24caf34430837d1a23b58916b00c4fa7b466dd4ce1351f2f7b0c37f";

    private final TrigVerification verification = new TrigVerification();

    private Stream<Outcome> checks(TrigArm arm) {
        return Stream.<BiFunction<TrigVerification, TrigArm, Outcome>>of(
                (v, a) -> v.randomBits(a, 64, 20_000),
                (v, a) -> v.uniform(a, Math.PI, 64, 20_000),
                (v, a) -> v.uniform(a, 1000, 64, 20_000),
                (v, a) -> v.boundaries(a, 200),
                (v, a) -> v.multiplesOfHalfPi(a, (1 << 19) + 2, 1),
                (v, a) -> v.approachesToHalfPi(a, 1 << 14, 1),
                (v, a) -> v.twiddles(a, 512)).map(check -> check.apply(verification, arm));
    }

    @ParameterizedTest
    @EnumSource(value = TrigArm.class, mode = Mode.EXCLUDE, names = {"MATH", "PERTURBED"})
    void compatibleArmsReturnTheBitsOfStrictMath(TrigArm arm) {
        checks(arm).forEach(outcome -> {
            assertTrue(outcome.inputs() > 0);
            assertEquals(0, outcome.mismatches(), () -> arm + " differs at " + outcome.example());
        });
    }

    @Test
    void aShiftOfOneUlpIsCaughtByEveryCheck() {
        checks(TrigArm.PERTURBED).forEach(outcome -> {
            assertTrue(outcome.mismatches() > 0);
            assertEquals(1, outcome.maxUlps());
        });
    }

    @Test
    void theRecordedDigestHoldsOnThisPlatform() {
        assertEquals(STRICT_MATH_DIGEST, verification.digest(TrigArm.STRICT));
        assertEquals(STRICT_MATH_DIGEST, verification.digest(TrigArm.PORT));
        assertEquals(STRICT_MATH_DIGEST, verification.digest(TrigArm.PORT_SHARED));
        assertNotEquals(STRICT_MATH_DIGEST, verification.digest(TrigArm.PERTURBED));
    }

    @Test
    void theMemoKeepsSignedZerosApartAndSurvivesCollisions() {
        RotationMemo memo = new RotationMemo(2);
        double[] pair = new double[2];
        for (double x : new double[] {0.0, -0.0, 1.0, 2.0, 3.0, 1.0, -0.0, 0.0}) {
            memo.sinCos(x, pair);
            assertEquals(Double.doubleToRawLongBits(StrictMath.sin(x)), Double.doubleToRawLongBits(pair[0]));
            assertEquals(StrictMath.cos(x), pair[1]);
        }
    }

    @Test
    void theOracleAgreesWithKnownValuesAndBoundsTheErrorOfStrictMath() {
        TrigOracle oracle = new TrigOracle();
        // sin(pi as a double) is the part of pi the double drops.
        assertEquals(1.2246467991473532e-16, oracle.sin(Math.PI).doubleValue());
        assertEquals(0.5403023058681398, oracle.cos(1).doubleValue());
        for (int i = -300; i <= 300; i++) {
            double x = i * 0.01;
            assertTrue(oracle.ulpError(StrictMath.sin(x), oracle.sin(x)) < 1);
            assertTrue(oracle.ulpError(StrictMath.cos(x), oracle.cos(x)) < 1);
        }
    }

    @ParameterizedTest
    @EnumSource(value = TrigArm.class, mode = Mode.EXCLUDE, names = {"MATH", "PERTURBED"})
    void compatibleArmsPaintTheSamePixelsThroughAWholeLifecycle(TrigArm arm) {
        for (boolean contractPoses : new boolean[] {false, true}) {
            long expected = new SyntheticComposition(TrigArm.STRICT, 10, 5, 50, 32, contractPoses).run();
            assertEquals(expected, new SyntheticComposition(arm, 10, 5, 50, 32, contractPoses).run());
        }
    }
}
