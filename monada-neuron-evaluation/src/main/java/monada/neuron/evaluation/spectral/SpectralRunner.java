package monada.neuron.evaluation.spectral;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;

/**
 * Runs the spatial spectrum evaluation of issue #148 and writes {@code report.md}, {@code digest.txt} and
 * {@code latency.md} under {@code --output-dir}. The first two are identical across runs (contract Section 9.2
 * determinism row); {@code latency.md} holds wall clock and is not.
 *
 * <p>H-S1 is lossless and runs on every split (Section 8.10). The reconstructions (phase kept, phase destroyed, and
 * the {@code K} real truncation of H-S3) run on train and validation only: the test split is single use and scored
 * once, by #151.
 *
 * <p>Exit status {@code 0} when H-S1 holds on every plane of every image and the second run reproduces the digest,
 * {@code 1} when not, {@code 2} on a usage or I/O error or when the fixture corpus cannot be loaded or evaluated. H-S3
 * is informational at V4 and never changes the exit status.
 */
public final class SpectralRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    private final SpectralEvaluation evaluation = new SpectralEvaluation();

    /** One reconstruction, read from a {@link SpectralEvaluation.Lossy}. */
    private record Arm(String name, ToDoubleFunction<SpectralEvaluation.Lossy> psnr,
                       ToDoubleFunction<SpectralEvaluation.Lossy> rmse) {
    }

    private static final List<Arm> ARMS = List.of(
            new Arm("full spectrum, phase kept", SpectralEvaluation.Lossy::fullPsnr,
                    SpectralEvaluation.Lossy::fullRmse),
            new Arm("`K = W · H / 8` reals, phase kept (H-S3)", SpectralEvaluation.Lossy::truncatedPsnr,
                    SpectralEvaluation.Lossy::truncatedRmse),
            new Arm("`K` reals, phase destroyed (set to 0)", SpectralEvaluation.Lossy::truncatedMagnitudePsnr,
                    SpectralEvaluation.Lossy::truncatedMagnitudeRmse),
            new Arm("full magnitude, phase destroyed (set to 0)", SpectralEvaluation.Lossy::magnitudeOnlyPsnr,
                    SpectralEvaluation.Lossy::magnitudeOnlyRmse));

    /** A train or validation image with its reconstructions. */
    private record Reconstructed(SpectralEvaluation.ImageCase imageCase, SpectralEvaluation.Lossy lossy) {
    }

    public static void main(String[] args) {
        System.exit(new SpectralRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus;
        List<SpectralEvaluation.Evaluated> cold;
        List<SpectralEvaluation.Evaluated> warm;
        List<Reconstructed> coldLossy;
        List<Reconstructed> warmLossy;
        try {
            corpus = VisualFixtureCorpus.open();
            // Every split for H-S1: the checks are lossless (Section 8.10).
            List<SpectralEvaluation.ImageCase> cases = evaluation.cases(corpus.loadEverySplitForLosslessChecks());
            cold = evaluation.evaluate(cases);
            warm = evaluation.evaluate(cases);
            // Twice, like H-S1, so the determinism check covers the reconstructions too.
            coldLossy = reconstruct(corpus);
            warmLossy = reconstruct(corpus);
        } catch (RuntimeException e) {
            err.println("cannot load or evaluate the fixtures: " + e);
            return 2;
        }
        String digest = digest(cold, coldLossy);
        boolean deterministic = digest.equals(digest(warm, warmLossy));
        long holding = warm.stream().filter(e -> e.lossless().holds()).count();
        // An empty corpus is a failure, not a vacuous pass.
        boolean go = !warm.isEmpty() && holding == warm.size() && deterministic;
        List<Reconstructed> reconstructed = warmLossy;

        List<String> lines = new ArrayList<>();
        header(lines, corpus, digest, deterministic, go, holding, warm.size());
        hypothesis(lines, warm);
        reconstructions(lines, reconstructed);
        storage(lines);
        perFixture(lines, warm, reconstructed);
        try {
            Files.createDirectories(outputDir);
            Files.writeString(outputDir.resolve("report.md"), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            Files.writeString(outputDir.resolve("digest.txt"), digest + "\n", StandardCharsets.UTF_8);
            List<String> timings = new ArrayList<>();
            latency(timings, cold, warm);
            Files.writeString(outputDir.resolve("latency.md"), String.join("\n", timings) + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            err.println("cannot write the report: " + e.getMessage());
            return 2;
        }
        out.println("H-S1 holds on " + holding + " of " + warm.size() + " images; H-S3 (validation, informational) mean "
                + number(mean(psnrs(reconstructed, FixtureSplit.VALIDATION, ARMS.get(1))), 2) + " dB; deterministic "
                + deterministic + "; digest " + digest);
        out.println("report written to " + outputDir.resolve("report.md"));
        return go ? 0 : 1;
    }

    /** Reconstructions on train and validation only: the test split is single use (Section 8.10). */
    private List<Reconstructed> reconstruct(VisualFixtureCorpus corpus) {
        List<Reconstructed> reconstructed = new ArrayList<>();
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION}) {
            for (SpectralEvaluation.ImageCase imageCase : evaluation.cases(corpus.load(split))) {
                reconstructed.add(new Reconstructed(imageCase, evaluation.lossy(imageCase)));
            }
        }
        return reconstructed;
    }

    private void header(List<String> lines, VisualFixtureCorpus corpus, String digest, boolean deterministic,
                        boolean go, long holding, int images) {
        Runtime runtime = Runtime.getRuntime();
        lines.add("# 2D spatial spectrum evaluation (issue #148)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `" + corpus.manifest().sha256()
                + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "`; H-S1 on every split (lossless, Section 8.10);"
                + " reconstructions on train and validation only |");
        lines.add("| H-S1 | " + (go ? "HOLDS" : "REFUTED") + ": " + holding + " of " + images
                + " images, four planes each; determinism " + (deterministic ? "exact" : "FAILED") + " |");
        lines.add("| Thresholds (Section 9.2) | exact bins and reference `" + SpectralEvaluation.EXACT_FACTOR
                + " · W · H · max(1, max |f|)`; round trip and imaginary residue `"
                + SpectralEvaluation.ROUND_TRIP_FACTOR + " · max(1, max |f|)`; Parseval relative `"
                + SpectralEvaluation.PARSEVAL_TOLERANCE + "` (absolute at zero energy); re encoded bytes identical;"
                + " H-S3 bar `" + number(SpectralEvaluation.PSNR_BAR, 0) + " dB` (informational at V4) |");
        lines.add("| Convention (Section 6.1) | forward `exp(-2πi (u x / W + v y / H))`, unnormalized; inverse"
                + " conjugate kernel and `1 / (W · H)`; rows then columns; no window; stored values, never"
                + " linearized |");
        lines.add("| Result digest | `" + digest + "` |");
        lines.add("| JDK | " + System.getProperty("java.vendor") + " " + Runtime.version() + " |");
        lines.add("| OS and architecture | " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + ", " + System.getProperty("os.arch") + " |");
        lines.add("| CPU model | " + cpuModel() + " |");
        lines.add("| Available processors | " + runtime.availableProcessors() + " (single threaded) |");
        lines.add("| Max heap bytes | " + runtime.maxMemory() + " |");
        lines.add("| JVM input arguments | `" + String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments())
                + "` |");
        lines.add("");
    }

    private void hypothesis(List<String> lines, List<SpectralEvaluation.Evaluated> evaluated) {
        lines.add("## H-S1 by split (every RGB image, both sizes, `R`, `G`, `B` and `A`)");
        lines.add("");
        lines.add("Ratios are the worst error over its tolerance; at most `1` holds.");
        lines.add("");
        lines.add("| Split | Images | Holding | Bytes identical | Worst round trip ratio | Worst imaginary ratio "
                + "| Worst Parseval | Gold planes, worst ratio | Reference planes, worst ratio | Tone pairs |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION, FixtureSplit.TEST}) {
            List<SpectralEvaluation.Lossless> rows = evaluated.stream().filter(e -> e.imageCase().split() == split)
                    .map(SpectralEvaluation.Evaluated::lossless).toList();
            lines.add("| " + split.printed() + " | " + rows.size() + " | "
                    + rows.stream().filter(SpectralEvaluation.Lossless::holds).count() + " | "
                    + rows.stream().filter(SpectralEvaluation.Lossless::bytesIdentical).count() + " | "
                    + scientific(max(rows, SpectralEvaluation.Lossless::worstRoundTrip)) + " | "
                    + scientific(max(rows, SpectralEvaluation.Lossless::worstImaginary)) + " | "
                    + scientific(max(rows, SpectralEvaluation.Lossless::worstParseval)) + " | "
                    + rows.stream().mapToInt(SpectralEvaluation.Lossless::goldPlanes).sum() + ", "
                    + scientific(max(rows, SpectralEvaluation.Lossless::worstGold)) + " | "
                    + rows.stream().mapToInt(SpectralEvaluation.Lossless::referencePlanes).sum() + ", "
                    + scientific(max(rows, SpectralEvaluation.Lossless::worstReference)) + " | "
                    + (rows.stream().allMatch(SpectralEvaluation.Lossless::dominantPairHolds) ? "gold" : "MISMATCH")
                    + " |");
        }
        lines.add("");
    }

    private void reconstructions(List<String> lines, List<Reconstructed> reconstructed) {
        lines.add("## Reconstructions (train and validation; the test split is single use)");
        lines.add("");
        lines.add("PSNR over `R`, `G`, `B` re encoded to 8 bit sRGB against the fixture bytes, peak `255`, a zero MSE"
                + " reported as `100 dB` (Section 9.1); alpha kept by identity. H-S3 is the second row of each split"
                + " and is informational at V4.");
        lines.add("");
        lines.add("| Split | Reconstruction | Images | Mean PSNR dB | Median PSNR dB | Below 40 dB | Mean RMSE |");
        lines.add("| :--- | :--- | ---: | ---: | ---: | ---: | ---: |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION}) {
            for (Arm arm : ARMS) {
                double[] psnr = psnrs(reconstructed, split, arm);
                double rmse = reconstructed.stream().filter(r -> r.imageCase().split() == split)
                        .mapToDouble(r -> arm.rmse().applyAsDouble(r.lossy())).average().orElse(Double.NaN);
                lines.add("| " + split.printed() + " | " + arm.name() + " | " + psnr.length + " | "
                        + number(mean(psnr), 2) + " | " + number(median(psnr), 2) + " | "
                        + Arrays.stream(psnr).filter(p -> p < SpectralEvaluation.PSNR_BAR).count() + " | "
                        + number(rmse, 3) + " |");
            }
        }
        lines.add("");
    }

    private void storage(List<String> lines) {
        lines.add("## Footprint per plane (fixed by the layout, not measured)");
        lines.add("");
        lines.add("| Size | 8 bit plane (raw, no transform) | `ImagePlane` doubles | `Spectrum2D` retained "
                + "| `forward` working arrays | `inverse` working arrays |");
        lines.add("| ---: | ---: | ---: | ---: | :--- | :--- |");
        for (int n : new int[] {8, 16, 32, 64}) {
            long bins = (long) n * n;
            lines.add("| " + n + " | " + bins + " | " + Double.BYTES * bins + " | " + 2 * Double.BYTES * bins
                    + " | two tables and two column buffers, " + 4 * Double.BYTES * n
                    + " | intermediate complex plane, two tables and two column buffers, "
                    + (2 * Double.BYTES * bins + 4 * Double.BYTES * n) + "; output " + Double.BYTES * bins + " |");
        }
        lines.add("");
        lines.add("A square plane shares its one cosine and one sine table between rows and columns; a rectangular"
                + " plane builds both pairs. Object headers come on top; the JMH figures in the benchmark document"
                + " include them.");
        lines.add("");
    }

    private void perFixture(List<String> lines, List<SpectralEvaluation.Evaluated> evaluated,
                            List<Reconstructed> reconstructed) {
        lines.add("## Per fixture");
        lines.add("");
        lines.add("| Fixture | Split | H-S1 | Round trip ratio | Gold ratio | Reference ratio | Full dB "
                + "| `K` phase kept dB | `K` phase destroyed dB | Magnitude only dB |");
        lines.add("| :--- | :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (SpectralEvaluation.Evaluated e : evaluated) {
            SpectralEvaluation.Lossless l = e.lossless();
            SpectralEvaluation.Lossy lossy = reconstructed.stream()
                    .filter(r -> r.imageCase().label().equals(e.imageCase().label()))
                    .map(Reconstructed::lossy).findFirst().orElse(null);
            lines.add("| `" + e.imageCase().label() + "` | " + e.imageCase().split().printed() + " | "
                    + (l.holds() ? "yes" : "NO") + " | " + scientific(l.worstRoundTrip()) + " | "
                    + (l.goldPlanes() == 0 ? "-" : scientific(l.worstGold())) + " | "
                    + (l.referencePlanes() == 0 ? "-" : scientific(l.worstReference())) + " | "
                    + (lossy == null ? "- | - | - | -" : number(lossy.fullPsnr(), 2) + " | "
                    + number(lossy.truncatedPsnr(), 2) + " | " + number(lossy.truncatedMagnitudePsnr(), 2) + " | "
                    + number(lossy.magnitudeOnlyPsnr(), 2)) + " |");
        }
        lines.add("");
    }

    private void latency(List<String> lines, List<SpectralEvaluation.Evaluated> cold,
                         List<SpectralEvaluation.Evaluated> warm) {
        lines.add("## Latency (wall clock, one thread, four planes per image, `System.nanoTime()`; JMH figures are in"
                + " the benchmark document)");
        lines.add("");
        lines.add("| Run | Size | Images | Copy planes, no transform: median, max µs | `forward` median, max µs "
                + "| `inverse` median, max µs |");
        lines.add("| :--- | ---: | ---: | :--- | :--- | :--- |");
        for (int size : new int[] {32, 64}) {
            latencyRow(lines, "first (cold JIT)", cold, size);
            latencyRow(lines, "second (warm)", warm, size);
        }
        lines.add("");
    }

    private void latencyRow(List<String> lines, String label, List<SpectralEvaluation.Evaluated> evaluated,
                            int size) {
        List<SpectralEvaluation.Evaluated> rows = evaluated.stream()
                .filter(e -> e.imageCase().fixture().row().size() == size).toList();
        lines.add("| " + label + " | " + size + " | " + rows.size() + " | "
                + spread(rows.stream().mapToLong(SpectralEvaluation.Evaluated::copyNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(SpectralEvaluation.Evaluated::forwardNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(SpectralEvaluation.Evaluated::inverseNanos).sorted().toArray())
                + " |");
    }

    private double[] psnrs(List<Reconstructed> reconstructed, FixtureSplit split, Arm arm) {
        return reconstructed.stream().filter(r -> r.imageCase().split() == split)
                .mapToDouble(r -> arm.psnr().applyAsDouble(r.lossy())).toArray();
    }

    private double max(List<SpectralEvaluation.Lossless> rows, ToDoubleFunction<SpectralEvaluation.Lossless> field) {
        return rows.stream().mapToDouble(field).max().orElse(0);
    }

    private double mean(double[] values) {
        return Arrays.stream(values).average().orElse(Double.NaN);
    }

    private double median(double[] values) {
        if (values.length == 0) {
            return Double.NaN;
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    }

    private String spread(long[] sorted) {
        return sorted.length == 0 ? "-" : number(sorted[(sorted.length - 1) / 2] / 1e3, 1) + ", "
                + number(sorted[sorted.length - 1] / 1e3, 1);
    }

    /**
     * SHA-256, in case order, over each label (length prefixed), its H-S1 measurements and the digest of its four
     * spectra, then each reconstruction: everything {@code report.md} prints except wall clock.
     */
    private String digest(List<SpectralEvaluation.Evaluated> evaluated, List<Reconstructed> reconstructed) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (SpectralEvaluation.Evaluated e : evaluated) {
                text(sha, e.imageCase().label());
                text(sha, e.lossless().toString());
                text(sha, e.spectrumDigest());
            }
            for (Reconstructed r : reconstructed) {
                text(sha, r.imageCase().label());
                text(sha, r.lossy().toString());
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }

    private void text(MessageDigest sha, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        int length = bytes.length;
        for (int shift = 24; shift >= 0; shift -= 8) {
            sha.update((byte) (length >>> shift));
        }
        sha.update(bytes);
    }

    private String cpuModel() {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
                if (line.startsWith("model name")) {
                    return line.substring(line.indexOf(':') + 1).trim();
                }
            }
        } catch (IOException | RuntimeException e) {
            // Not Linux, or not readable: the field says so.
        }
        return "not available from /proc/cpuinfo";
    }

    private String scientific(double value) {
        return value == 0 ? "0" : String.format(Locale.ROOT, "%.2e", value);
    }

    private String number(double value, int digits) {
        return Double.isNaN(value) ? "-" : Double.isInfinite(value) ? "∞"
                : String.format(Locale.ROOT, "%." + digits + "f", value);
    }
}
