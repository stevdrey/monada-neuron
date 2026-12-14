package monada.neuron.evaluation.numerics;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import monada.neuron.evaluation.numerics.TrigVerification.Outcome;

/**
 * Numerical checks of issue #231: bit comparison of every candidate, the independent oracle, and what a kernel with
 * other bits does to masks and scores. Writes {@code numerical-kernel.tsv} under {@code --output-dir} and exits with
 * a failure when a compatible candidate differs from {@code StrictMath} or a control goes unnoticed.
 */
public final class NumericalKernelRunner {

    private static final int BLOCKS = 1024;
    private static final int ORACLE_SAMPLES = 100_000;

    private final List<String> rows = new ArrayList<>();
    private boolean failed;

    public static void main(String[] args) throws IOException {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            throw new IllegalArgumentException("usage: --output-dir <dir>");
        }
        NumericalKernelRunner runner = new NumericalKernelRunner();
        runner.run();
        Path directory = Files.createDirectories(Path.of(args[1]));
        Files.write(directory.resolve("numerical-kernel.tsv"), runner.rows);
        if (runner.failed) {
            throw new IllegalStateException("a compatible candidate differs from StrictMath or a control was missed");
        }
    }

    private void run() {
        row("check", "arm", "inputs", "differences", "max", "example");
        TrigVerification verification = new TrigVerification();
        for (TrigArm arm : TrigArm.values()) {
            if (arm == TrigArm.STRICT || arm.prepared()) {
                continue; // The reference itself, and arms that only keep a pair another arm computed.
            }
            // Controls differ everywhere, so a smaller sample measures them.
            int perBlock = arm == TrigArm.PORT || arm == TrigArm.PORT_SHARED ? 1 << 21 : 1 << 14;
            bits("random-bits", arm, verification.randomBits(arm, BLOCKS, perBlock));
            bits("uniform-pi", arm, verification.uniform(arm, Math.PI, BLOCKS, perBlock));
            bits("uniform-1000", arm, verification.uniform(arm, 1000, BLOCKS, perBlock));
            bits("boundaries", arm, verification.boundaries(arm, 1000));
            bits("multiples-of-half-pi", arm, verification.multiplesOfHalfPi(arm, (1 << 19) + 2, 64));
            bits("approaches-to-half-pi", arm, verification.approachesToHalfPi(arm, (1 << 19) + 2, 4));
            bits("twiddles-1-4096", arm, verification.twiddles(arm, 4096));
        }
        for (TrigArm arm : List.of(TrigArm.STRICT, TrigArm.PORT_SHARED, TrigArm.MATH)) {
            row("digest", arm, "", "", "", verification.digest(arm));
        }
        oracle(TrigArm.STRICT);
        oracle(TrigArm.MATH);
        for (TrigArm arm : List.of(TrigArm.PORT_SHARED, TrigArm.MATH, TrigArm.PERTURBED)) {
            masks("masks-random", arm, false);
            masks("masks-lattice", arm, true);
            scores(arm);
        }
    }

    private void bits(String check, TrigArm arm, Outcome outcome) {
        row(check, arm, outcome.inputs(), outcome.mismatches(), outcome.maxUlps() + " ulp", outcome.example());
        failed |= arm.compatible() && outcome.mismatches() != 0;
        failed |= !arm.compatible() && outcome.mismatches() == 0;
    }

    /** Error against the exact value, and how often the correctly rounded result has other bits. */
    private void oracle(TrigArm arm) {
        record Error(double ulps, boolean misrounded, double x) {
        }
        TrigOracle oracle = new TrigOracle();
        SplittableRandom random = new SplittableRandom(2310);
        double[] inputs = random.doubles(ORACLE_SAMPLES, -Math.PI, Math.PI).toArray();
        List<Error> errors = Arrays.stream(inputs).parallel().boxed().flatMap(x -> {
            double[] pair = new double[2];
            arm.sinCos(x, null, pair);
            BigDecimal sin = oracle.sin(x);
            BigDecimal cos = oracle.cos(x);
            return List.of(new Error(oracle.ulpError(pair[0], sin), pair[0] != sin.doubleValue(), x),
                    new Error(oracle.ulpError(pair[1], cos), pair[1] != cos.doubleValue(), x)).stream();
        }).toList();
        Error worst = errors.stream().max((a, b) -> Double.compare(a.ulps, b.ulps)).orElseThrow();
        row("not-correctly-rounded", arm, errors.size(), errors.stream().filter(Error::misrounded).count(),
                String.format(Locale.ROOT, "%.4f ulp", worst.ulps), worst.x);
    }

    /** Masks that change when the arm replaces {@code StrictMath}; the lattice puts pixel centers on shape edges. */
    private void masks(String check, TrigArm arm, boolean lattice) {
        int blocks = 64;
        int perBlock = 4096;
        long[] changed = new long[blocks];
        long[] pixels = new long[blocks];
        IntStream.range(0, blocks).parallel().forEach(block -> {
            SplittableRandom random = new SplittableRandom(0x231_2000_0000L + block);
            SyntheticComposition reference = new SyntheticComposition(TrigArm.STRICT, 1, 1, 0, 32, false);
            SyntheticComposition candidate = new SyntheticComposition(arm, 1, 1, 0, 32, false);
            for (int i = 0; i < perBlock; i++) {
                SyntheticComposition.Kind kind = SyntheticComposition.Kind.values()[i & 3];
                double tx = lattice ? random.nextInt(-16, 17) / 64.0 : random.nextDouble(-0.25, 0.25);
                double ty = lattice ? random.nextInt(-16, 17) / 64.0 : random.nextDouble(-0.25, 0.25);
                double scale = lattice ? random.nextInt(4, 33) / 32.0 : random.nextDouble(0.125, 1);
                double turn = lattice ? Math.toRadians(15 * random.nextInt(-11, 13)) : random.nextDouble(-Math.PI, Math.PI);
                double square = lattice ? Math.toRadians(15 * random.nextInt(0, 6)) : random.nextDouble(0, Math.PI / 2);
                double[] a = reference.coverage(kind, tx, ty, scale, turn, square);
                double[] b = candidate.coverage(kind, tx, ty, scale, turn, square);
                int different = 0;
                for (int p = 0; p < a.length; p++) {
                    different += a[p] != b[p] ? 1 : 0;
                }
                changed[block] += different > 0 ? 1 : 0;
                pixels[block] = Math.max(pixels[block], different);
            }
        });
        long total = Arrays.stream(changed).sum();
        row(check, arm, (long) blocks * perBlock, total, Arrays.stream(pixels).max().orElse(0) + " px", "");
        failed |= arm.compatible() && total != 0;
        // Random poses rarely put a pixel center on an edge, so only the lattice must notice one ULP.
        failed |= arm == TrigArm.PERTURBED && lattice && total == 0;
    }

    /** The phase term {@code (1 + cos d) / 2} of scalar resonance. */
    private void scores(TrigArm arm) {
        SplittableRandom random = new SplittableRandom(2311);
        double[] pair = new double[2];
        int samples = 1_000_000;
        long changed = 0;
        double worst = 0;
        double example = Double.NaN;
        for (int i = 0; i < samples; i++) {
            double x = random.nextDouble(-Math.PI, Math.PI);
            arm.sinCos(x, null, pair);
            double difference = Math.abs((1.0 + pair[1]) / 2.0 - (1.0 + StrictMath.cos(x)) / 2.0);
            if (difference != 0) {
                changed++;
            }
            if (difference > worst) {
                worst = difference;
                example = x;
            }
        }
        row("phase-scores", arm, samples, changed, worst, example);
        failed |= arm.compatible() ? changed != 0 : changed == 0;
    }

    private void row(Object... cells) {
        String line = String.join("\t", Arrays.stream(cells).map(String::valueOf).toList());
        rows.add(line);
        System.out.println(line);
    }
}
