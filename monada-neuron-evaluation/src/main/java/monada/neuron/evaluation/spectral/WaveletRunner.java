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
import java.util.function.ToLongFunction;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;

/**
 * Runs the multiscale 2D Haar wavelet evaluation of issue #149 and writes {@code report.md}, {@code digest.txt} and
 * {@code latency.md} under {@code --output-dir}. The first two are identical across runs (contract Section 9.2
 * determinism row); {@code latency.md} holds wall clock and is not.
 *
 * <p>H-S2 is lossless and runs on every split (Section 8.10). The comparison with DFT2D and the raw plane at the
 * {@code K} real budget runs on train and validation only: the test split is single use and scored once, by #151.
 *
 * <p>Exit status {@code 0} when H-S2 holds on every plane of every image and the second run reproduces the digest,
 * {@code 1} when not, {@code 2} on a usage or I/O error or when the fixture corpus cannot be loaded or evaluated. The
 * lossy comparison is informational at V4 and never changes the exit status.
 */
public final class WaveletRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    private final WaveletEvaluation evaluation = new WaveletEvaluation();

    /** A train or validation image with its truncated reconstructions. */
    private record Reconstructed(SpectralEvaluation.ImageCase imageCase, WaveletEvaluation.Lossy lossy) {
    }

    public static void main(String[] args) {
        System.exit(new WaveletRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus;
        List<WaveletEvaluation.Evaluated> cold;
        List<WaveletEvaluation.Evaluated> warm;
        List<Reconstructed> coldLossy;
        List<Reconstructed> warmLossy;
        try {
            corpus = VisualFixtureCorpus.open();
            // Every split for H-S2: the checks are lossless (Section 8.10).
            List<SpectralEvaluation.ImageCase> cases = evaluation.cases(corpus.loadEverySplitForLosslessChecks());
            cold = evaluation.evaluate(cases);
            warm = evaluation.evaluate(cases);
            // Twice, like H-S2, so the determinism check covers the reconstructions too.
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

        List<String> lines = new ArrayList<>();
        header(lines, corpus, digest, deterministic, go, holding, warm.size());
        hypothesis(lines, warm);
        comparison(lines, warmLossy);
        storage(lines);
        perFixture(lines, warm, warmLossy);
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
        double[] haar = psnrs(warmLossy, FixtureSplit.VALIDATION, WaveletEvaluation.Lossy::haarPsnr);
        double[] fourier = psnrs(warmLossy, FixtureSplit.VALIDATION, WaveletEvaluation.Lossy::dftPsnr);
        out.println("H-S2 holds on " + holding + " of " + warm.size() + " images; validation K truncation mean Haar "
                + number(mean(haar), 2) + " dB, DFT " + number(mean(fourier), 2) + " dB; deterministic "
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
        lines.add("# Multiscale 2D Haar wavelet evaluation (issue #149)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `" + corpus.manifest().sha256()
                + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "`; H-S2 on every split (lossless, Section 8.10);"
                + " the DFT2D and raw plane comparison on train and validation only |");
        lines.add("| H-S2 | " + (go ? "HOLDS" : "REFUTED") + ": " + holding + " of " + images
                + " images, four planes each; determinism " + (deterministic ? "exact" : "FAILED") + " |");
        lines.add("| Thresholds (Section 9.2) | subband gold absolute `" + WaveletEvaluation.EXACT
                + "`; round trip `" + WaveletEvaluation.ROUND_TRIP_FACTOR + " · max(1, max |f|)` before clamping;"
                + " energy relative `" + WaveletEvaluation.ENERGY_TOLERANCE + "` (absolute at zero energy); re encoded"
                + " bytes identical; lossy budget `K = W · H / 8` reals per plane, bar `"
                + number(SpectralEvaluation.PSNR_BAR, 0) + " dB` (informational at V4) |");
        lines.add("| Convention (Section 6.2) | orthonormal pairs `(x0 ± x1) / √2`, `x0` at the even index; rows then"
                + " columns; Mallat recursion on `LL`; full depth `log2 N`; no padding (power of two sides only);"
                + " stored values, never linearized |");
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

    private void hypothesis(List<String> lines, List<WaveletEvaluation.Evaluated> evaluated) {
        lines.add("## H-S2 by split (every RGB image, both sizes, `R`, `G`, `B` and `A`)");
        lines.add("");
        lines.add("Ratios are the worst error over its tolerance; at most `1` holds.");
        lines.add("");
        lines.add("| Split | Images | Holding | Bytes identical | Worst round trip ratio | Worst energy (relative) "
                + "| Gold planes, worst ratio | First detail clauses | Channels independent |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | :--- | :--- | ---: |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION, FixtureSplit.TEST}) {
            List<WaveletEvaluation.Lossless> rows = evaluated.stream().filter(e -> e.imageCase().split() == split)
                    .map(WaveletEvaluation.Evaluated::lossless).toList();
            lines.add("| " + split.printed() + " | " + rows.size() + " | "
                    + rows.stream().filter(WaveletEvaluation.Lossless::holds).count() + " | "
                    + rows.stream().filter(WaveletEvaluation.Lossless::bytesIdentical).count() + " | "
                    + scientific(max(rows, WaveletEvaluation.Lossless::worstRoundTrip)) + " | "
                    + scientific(max(rows, WaveletEvaluation.Lossless::worstEnergy)) + " | "
                    + rows.stream().mapToInt(WaveletEvaluation.Lossless::goldPlanes).sum() + ", "
                    + scientific(max(rows, WaveletEvaluation.Lossless::worstGold)) + " | "
                    + (rows.stream().allMatch(WaveletEvaluation.Lossless::firstDetailHolds) ? "gold" : "MISMATCH")
                    + " | " + rows.stream().filter(WaveletEvaluation.Lossless::channelsIndependent).count() + " |");
        }
        lines.add("");
    }

    private void comparison(List<String> lines, List<Reconstructed> reconstructed) {
        lines.add("## Haar2D against DFT2D and the raw plane at one budget (train and validation)");
        lines.add("");
        lines.add("`K = W · H / 8` reals per color plane (Section 9.2): Haar keeps the `K` largest magnitude"
                + " coefficients (ties by index), DFT keeps bins by magnitude until `K` reals (a conjugate pair counts"
                + " `2`). PSNR over `R`, `G`, `B` re encoded to 8 bit sRGB against the fixture bytes, peak `255`,"
                + " `100 dB` for a zero MSE (Section 9.1); alpha kept by identity. Changed pixels: share of pixels with"
                + " any differing color byte. Reals for 99.9 %: the fewest kept reals holding 99.9 % of each plane's"
                + " energy, summed over the three planes. The raw plane is the lossless control: `100 dB`, `0 %`"
                + " changed, `3 · W · H` reals.");
        lines.add("");
        lines.add("| Split | Transform | Images | Mean PSNR dB | Median PSNR dB | Below 40 dB | Mean RMSE "
                + "| Mean changed pixels | Mean reals for 99.9 % (of `3 · W · H`) |");
        lines.add("| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION}) {
            List<WaveletEvaluation.Lossy> rows = reconstructed.stream().filter(r -> r.imageCase().split() == split)
                    .map(Reconstructed::lossy).toList();
            double fullReals = reconstructed.stream().filter(r -> r.imageCase().split() == split)
                    .mapToDouble(r -> 3.0 * r.imageCase().size() * r.imageCase().size()).average().orElse(Double.NaN);
            comparisonRow(lines, split, "Haar2D", rows, WaveletEvaluation.Lossy::haarPsnr,
                    WaveletEvaluation.Lossy::haarRmse, WaveletEvaluation.Lossy::haarChangedPixels,
                    l -> l.haarRealsForShare(), fullReals);
            comparisonRow(lines, split, "DFT2D", rows, WaveletEvaluation.Lossy::dftPsnr,
                    WaveletEvaluation.Lossy::dftRmse, WaveletEvaluation.Lossy::dftChangedPixels,
                    l -> l.dftRealsForShare(), fullReals);
            lines.add("| " + split.printed() + " | raw plane (control) | " + rows.size() + " | 100.00 | 100.00 | 0 "
                    + "| 0.000 | 0.0 % | " + number(fullReals, 0) + " |");
        }
        lines.add("");
        lines.add("| Split | Images where Haar2D PSNR is higher | equal | lower |");
        lines.add("| :--- | ---: | ---: | ---: |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION}) {
            List<WaveletEvaluation.Lossy> rows = reconstructed.stream().filter(r -> r.imageCase().split() == split)
                    .map(Reconstructed::lossy).toList();
            lines.add("| " + split.printed() + " | " + rows.stream().filter(l -> l.haarPsnr() > l.dftPsnr()).count()
                    + " | " + rows.stream().filter(l -> l.haarPsnr() == l.dftPsnr()).count() + " | "
                    + rows.stream().filter(l -> l.haarPsnr() < l.dftPsnr()).count() + " |");
        }
        lines.add("");
    }

    private void comparisonRow(List<String> lines, FixtureSplit split, String name, List<WaveletEvaluation.Lossy> rows,
                               ToDoubleFunction<WaveletEvaluation.Lossy> psnr,
                               ToDoubleFunction<WaveletEvaluation.Lossy> rmse,
                               ToDoubleFunction<WaveletEvaluation.Lossy> changed,
                               ToDoubleFunction<WaveletEvaluation.Lossy> reals, double fullReals) {
        double[] values = rows.stream().mapToDouble(psnr).toArray();
        lines.add("| " + split.printed() + " | " + name + " | " + rows.size() + " | " + number(mean(values), 2) + " | "
                + number(median(values), 2) + " | "
                + Arrays.stream(values).filter(p -> p < SpectralEvaluation.PSNR_BAR).count() + " | "
                + number(rows.stream().mapToDouble(rmse).average().orElse(Double.NaN), 3) + " | "
                + number(100 * rows.stream().mapToDouble(changed).average().orElse(Double.NaN), 1) + " % | "
                + number(rows.stream().mapToDouble(reals).average().orElse(Double.NaN), 1) + " (of "
                + number(fullReals, 0) + ") |");
    }

    private void storage(List<String> lines) {
        lines.add("## Footprint per plane (fixed by the layout, not measured)");
        lines.add("");
        lines.add("| Size | 8 bit plane (raw, no transform) | `ImagePlane` doubles | `WaveletPyramid2D` retained "
                + "| `Spectrum2D` retained | Haar `forward` or `inverse` working | Haar pair operations, full depth |");
        lines.add("| ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (int n : new int[] {8, 16, 32, 64}) {
            long samples = (long) n * n;
            long pairs = 0;
            for (int side = n; side >= 2; side /= 2) {
                pairs += (long) side * side;
            }
            lines.add("| " + n + " | " + samples + " | " + Double.BYTES * samples + " | " + Double.BYTES * samples
                    + " | " + 2 * Double.BYTES * samples + " | " + Double.BYTES * n + " | " + pairs + " |");
        }
        lines.add("");
        lines.add("The pyramid keeps every coefficient in one array of the plane's size; the transform works in a copy"
                + " of it with one buffer of `max(W, H)` doubles. Object headers come on top; the JMH figures in the"
                + " benchmark document include them.");
        lines.add("");
    }

    private void perFixture(List<String> lines, List<WaveletEvaluation.Evaluated> evaluated,
                            List<Reconstructed> reconstructed) {
        lines.add("## Per fixture");
        lines.add("");
        lines.add("| Fixture | Split | H-S2 | Round trip ratio | Gold planes, ratio | Haar `K` dB | DFT `K` dB "
                + "| Haar changed | DFT changed | Haar reals 99.9 % | DFT reals 99.9 % |");
        lines.add("| :--- | :--- | :--- | ---: | :--- | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (WaveletEvaluation.Evaluated e : evaluated) {
            WaveletEvaluation.Lossless l = e.lossless();
            WaveletEvaluation.Lossy lossy = reconstructed.stream()
                    .filter(r -> r.imageCase().label().equals(e.imageCase().label()))
                    .map(Reconstructed::lossy).findFirst().orElse(null);
            lines.add("| `" + e.imageCase().label() + "` | " + e.imageCase().split().printed() + " | "
                    + (l.holds() ? "yes" : "NO") + " | " + scientific(l.worstRoundTrip()) + " | "
                    + (l.goldPlanes() == 0 ? "-" : l.goldPlanes() + ", " + scientific(l.worstGold())) + " | "
                    + (lossy == null ? "- | - | - | - | - | -" : number(lossy.haarPsnr(), 2) + " | "
                    + number(lossy.dftPsnr(), 2) + " | " + number(100 * lossy.haarChangedPixels(), 1) + " % | "
                    + number(100 * lossy.dftChangedPixels(), 1) + " % | " + lossy.haarRealsForShare() + " | "
                    + lossy.dftRealsForShare()) + " |");
        }
        lines.add("");
    }

    private void latency(List<String> lines, List<WaveletEvaluation.Evaluated> cold,
                         List<WaveletEvaluation.Evaluated> warm) {
        lines.add("## Latency (wall clock, one thread, four planes per image, `System.nanoTime()`; JMH figures are in"
                + " the benchmark document)");
        lines.add("");
        lines.add("| Run | Size | Images | Copy planes, no transform: median, max µs | Haar `forward` median, max µs "
                + "| Haar `inverse` median, max µs | DFT `forward` median, max µs | DFT `inverse` median, max µs |");
        lines.add("| :--- | ---: | ---: | :--- | :--- | :--- | :--- | :--- |");
        for (int size : new int[] {32, 64}) {
            latencyRow(lines, "first (cold JIT)", cold, size);
            latencyRow(lines, "second (warm)", warm, size);
        }
        lines.add("");
    }

    private void latencyRow(List<String> lines, String label, List<WaveletEvaluation.Evaluated> evaluated, int size) {
        List<WaveletEvaluation.Evaluated> rows = evaluated.stream()
                .filter(e -> e.imageCase().size() == size).toList();
        lines.add("| " + label + " | " + size + " | " + rows.size() + " | "
                + spread(rows, WaveletEvaluation.Evaluated::copyNanos) + " | "
                + spread(rows, WaveletEvaluation.Evaluated::haarForwardNanos) + " | "
                + spread(rows, WaveletEvaluation.Evaluated::haarInverseNanos) + " | "
                + spread(rows, WaveletEvaluation.Evaluated::dftForwardNanos) + " | "
                + spread(rows, WaveletEvaluation.Evaluated::dftInverseNanos) + " |");
    }

    private String spread(List<WaveletEvaluation.Evaluated> rows, ToLongFunction<WaveletEvaluation.Evaluated> field) {
        long[] sorted = rows.stream().mapToLong(field).sorted().toArray();
        return sorted.length == 0 ? "-" : number(sorted[(sorted.length - 1) / 2] / 1e3, 1) + ", "
                + number(sorted[sorted.length - 1] / 1e3, 1);
    }

    private double[] psnrs(List<Reconstructed> reconstructed, FixtureSplit split,
                           ToDoubleFunction<WaveletEvaluation.Lossy> field) {
        return reconstructed.stream().filter(r -> r.imageCase().split() == split)
                .mapToDouble(r -> field.applyAsDouble(r.lossy())).toArray();
    }

    private double max(List<WaveletEvaluation.Lossless> rows, ToDoubleFunction<WaveletEvaluation.Lossless> field) {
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

    /**
     * SHA-256, in case order, over each label (length prefixed), its H-S2 measurements and the digest of its four
     * pyramids, then each reconstruction: everything {@code report.md} prints except wall clock.
     */
    private String digest(List<WaveletEvaluation.Evaluated> evaluated, List<Reconstructed> reconstructed) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (WaveletEvaluation.Evaluated e : evaluated) {
                text(sha, e.imageCase().label());
                text(sha, e.lossless().toString());
                text(sha, e.pyramidDigest());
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
