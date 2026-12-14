package monada.neuron.evaluation.numerics;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.SplittableRandom;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/**
 * Bit comparison of a {@link TrigArm} with {@code StrictMath} over the input sets of
 * {@code docs/experiments/numerical-kernel-v1.md} (issue #231). Used by the runner at full size and by the tests at a
 * reduced one.
 */
public final class TrigVerification {

    /** Doubles where the algorithm or a caller switches path, beside the multiples of pi/4. */
    private static final double[] THRESHOLDS = {highWord(0x3e400000), highWord(0x3fd33333), highWord(0x3fe90000),
            highWord(0x3fe90001), highWord(0x3fe921fb), highWord(0x3fe921fc), highWord(0x3ff921fb),
            highWord(0x3ff921fc), highWord(0x4002d97c), highWord(0x413921fb), highWord(0x413921fc), 1.0, 1000.0};

    private static final double[] SPECIAL = {0.0, -0.0, Double.MIN_VALUE, -Double.MIN_VALUE, Double.MIN_NORMAL,
            Math.nextDown(Double.MIN_NORMAL), Double.MAX_VALUE, -Double.MAX_VALUE, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NaN, Math.PI, -Math.PI, Math.PI / 2, Math.PI / 4, 2 * Math.PI};

    /**
     * @param inputs     arguments compared, each for sine and cosine
     * @param mismatches arguments where either result has other bits
     * @param maxUlps    the largest distance in representable values
     * @param example    the first mismatch found, or NaN
     */
    public record Outcome(long inputs, long mismatches, long maxUlps, double example) {

        Outcome merge(Outcome other) {
            return new Outcome(inputs + other.inputs, mismatches + other.mismatches,
                    Math.max(maxUlps, other.maxUlps), mismatches > 0 ? example : other.example);
        }
    }

    /** Uniform random bit patterns: every exponent, subnormals, infinities and NaN. */
    public Outcome randomBits(TrigArm arm, int blocks, int perBlock) {
        return parallel(arm, blocks, block -> sink -> {
            SplittableRandom random = new SplittableRandom(0x231_0000L + block);
            for (int i = 0; i < perBlock; i++) {
                sink.accept(Double.longBitsToDouble(random.nextLong()));
            }
        });
    }

    /** Uniform angles in {@code [-limit, limit)}. */
    public Outcome uniform(TrigArm arm, double limit, int blocks, int perBlock) {
        return parallel(arm, blocks, block -> sink -> {
            SplittableRandom random = new SplittableRandom(0x231_1000_0000L + block);
            for (int i = 0; i < perBlock; i++) {
                sink.accept(random.nextDouble(-limit, limit));
            }
        });
    }

    /** Special values, and every neighbor of the path thresholds and of {@code k * pi/4}, on both signs. */
    public Outcome boundaries(TrigArm arm, int neighbors) {
        return parallel(arm, 1, block -> sink -> {
            for (double x : SPECIAL) {
                sink.accept(x);
            }
            for (double x : THRESHOLDS) {
                around(x, neighbors, sink);
            }
            for (int k = 1; k <= 64; k++) {
                around(k * (Math.PI / 4), neighbors, sink);
            }
        });
    }

    /** The doubles closest to {@code k * pi/2}, where the reduction cancels most, for {@code k} up to the limit. */
    public Outcome multiplesOfHalfPi(TrigArm arm, int maxK, int neighbors) {
        int blocks = 64;
        return parallel(arm, blocks, block -> sink -> {
            for (int k = block + 1; k <= maxK; k += blocks) {
                around(k * (Math.PI / 2), neighbors, sink);
            }
        });
    }

    /**
     * Random doubles at every binary distance from {@code k * pi/2}, on both sides and both signs: between the nearest
     * neighbors and the uniform samples, where the reduction chooses how many rounds to run.
     */
    public Outcome approachesToHalfPi(TrigArm arm, int maxK, int perDistance) {
        int blocks = 64;
        return parallel(arm, blocks, block -> sink -> {
            SplittableRandom random = new SplittableRandom(0x231_3000_0000L + block);
            for (int k = block + 1; k <= maxK; k += blocks) {
                long center = Double.doubleToRawLongBits(k * (Math.PI / 2));
                for (int distance = 6; distance < 51; distance++) {
                    for (int i = 0; i < perDistance; i++) {
                        long ulps = (1L << distance) + random.nextLong(1L << distance);
                        for (long bits : new long[] {center - ulps, center + ulps}) {
                            double x = Double.longBitsToDouble(bits);
                            sink.accept(x);
                            sink.accept(-x);
                        }
                    }
                }
            }
        });
    }

    /** Every angle {@code (2 * pi * m) / n} of the twiddle tables for lengths 1 to {@code maxLength}. */
    public Outcome twiddles(TrigArm arm, int maxLength) {
        return parallel(arm, maxLength, block -> sink -> {
            int n = block + 1;
            for (int m = 0; m < n; m++) {
                sink.accept(2.0 * Math.PI * m / n);
            }
        });
    }

    /**
     * SHA-256 over the result bits of a fixed input set. The value recorded in the test lets another machine replay
     * this comparison without sharing data.
     */
    public String digest(TrigArm arm) {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        double[] pair = new double[2];
        RotationMemo memo = new RotationMemo(512);
        DoubleConsumer sink = x -> {
            arm.sinCos(x, memo, pair);
            for (double value : pair) {
                // The canonical NaN: the payload of a NaN result is not specified across platforms.
                long bits = Double.doubleToLongBits(value);
                for (int shift = 56; shift >= 0; shift -= 8) {
                    sha.update((byte) (bits >>> shift));
                }
            }
        };
        for (double x : SPECIAL) {
            sink.accept(x);
        }
        for (double x : THRESHOLDS) {
            around(x, 16, sink);
        }
        for (int k = 1; k <= 4096; k++) {
            around(k * (Math.PI / 4), 4, sink);
        }
        SplittableRandom random = new SplittableRandom(231);
        for (int i = 0; i < 100_000; i++) {
            sink.accept(random.nextDouble(-Math.PI, Math.PI));
            sink.accept(Double.longBitsToDouble(random.nextLong()));
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private Outcome parallel(TrigArm arm, int blocks, IntFunction<Consumer<DoubleConsumer>> source) {
        return IntStream.range(0, blocks).parallel().mapToObj(block -> {
            Comparison comparison = new Comparison(arm);
            source.apply(block).accept(comparison);
            return comparison.outcome();
        }).reduce(new Outcome(0, 0, 0, Double.NaN), Outcome::merge);
    }

    private void around(double center, int neighbors, DoubleConsumer sink) {
        long bits = Double.doubleToRawLongBits(center);
        for (long d = -neighbors; d <= neighbors; d++) {
            double x = Double.longBitsToDouble(bits + d);
            sink.accept(x);
            sink.accept(-x);
        }
    }

    private static double highWord(int word) {
        return Double.longBitsToDouble((long) word << 32);
    }

    /** Compares one arm on one thread. */
    private static final class Comparison implements DoubleConsumer {

        private final TrigArm arm;
        private final RotationMemo memo = new RotationMemo(512);
        private final double[] pair = new double[2];
        private long inputs;
        private long mismatches;
        private long maxUlps;
        private double example = Double.NaN;

        private Comparison(TrigArm arm) {
            this.arm = arm;
        }

        @Override
        public void accept(double x) {
            arm.sinCos(x, memo, pair);
            long ulps = Math.max(distance(pair[0], StrictMath.sin(x)), distance(pair[1], StrictMath.cos(x)));
            inputs++;
            if (ulps != 0) {
                if (mismatches++ == 0) {
                    example = x;
                }
                maxUlps = Math.max(maxUlps, ulps);
            }
        }

        private Outcome outcome() {
            return new Outcome(inputs, mismatches, maxUlps, example);
        }

        /** Zero only for equal bits, with every NaN equal to every other; a signed zero counts as one step. */
        private long distance(double a, double b) {
            long first = Double.doubleToLongBits(a);
            long second = Double.doubleToLongBits(b);
            if (first == second) {
                return 0;
            }
            return a == b ? 1 : Math.abs(ordered(first) - ordered(second));
        }

        private long ordered(long bits) {
            return bits >= 0 ? bits : Long.MIN_VALUE - bits;
        }
    }
}
