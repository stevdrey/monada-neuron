package monada.neuron.evaluation.color;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.RgbaImage;

/**
 * Runs the color evaluation of issue #147 and writes {@code report.md}, {@code digest.txt} and {@code latency.md}
 * under {@code --output-dir}. The first two are identical across runs (contract Section 9.2 determinism row);
 * {@code latency.md} holds wall clock and is not.
 *
 * <p>Every check is lossless and runs on every split (contract Section 8.10).
 *
 * <p>Exit status {@code 0} when the conversion rows of H-A1 hold on every image and on the transfer function sweep
 * and the second run reproduces the digest, {@code 1} when not, {@code 2} on a usage or I/O error or when the fixture
 * corpus cannot be loaded or evaluated.
 */
public final class ColorRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    private final ColorEvaluation evaluation = new ColorEvaluation();

    public static void main(String[] args) {
        System.exit(new ColorRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus;
        List<ColorEvaluation.Evaluated> cold;
        List<ColorEvaluation.Evaluated> warm;
        ColorEvaluation.TransferChecks transfer;
        try {
            corpus = VisualFixtureCorpus.open();
            // Every split: the checks are lossless (Section 8.10).
            List<ColorEvaluation.ImageCase> cases = evaluation.cases(corpus.loadEverySplitForLosslessChecks());
            cold = evaluation.evaluate(cases);
            warm = evaluation.evaluate(cases);
            transfer = evaluation.transferChecks();
        } catch (RuntimeException e) {
            err.println("cannot load or evaluate the fixtures: " + e);
            return 2;
        }
        String digest = digest(cold, transfer);
        boolean deterministic = digest.equals(digest(warm, transfer));
        long holding = warm.stream().filter(e -> e.lossless().holds()).count();
        boolean go = holding == warm.size() && transfer.holds() && deterministic;

        List<String> lines = new ArrayList<>();
        header(lines, corpus, digest, deterministic, go, holding, warm.size());
        transfer(lines, transfer);
        hypothesis(lines, warm);
        storage(lines);
        perFixture(lines, warm);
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
        out.println("H-A1 conversions hold on " + holding + " of " + warm.size() + " images; transfer sweep "
                + (transfer.holds() ? "holds" : "FAILS") + "; deterministic " + deterministic + "; digest " + digest);
        out.println("report written to " + outputDir.resolve("report.md"));
        return go ? 0 : 1;
    }

    private void header(List<String> lines, VisualFixtureCorpus corpus, String digest, boolean deterministic,
                        boolean go, long holding, int images) {
        Runtime runtime = Runtime.getRuntime();
        lines.add("# Color plane and conversion evaluation (issue #147)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `" + corpus.manifest().sha256()
                + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "`; every check on every split (lossless,"
                + " Section 8.10) |");
        lines.add("| H-A1, conversion rows | " + (go ? "HOLD" : "REFUTED") + ": " + holding + " of " + images
                + " images; determinism " + (deterministic ? "exact" : "FAILED")
                + " (composition rows belong to issue #150) |");
        lines.add("| Thresholds (Section 9.2) | bytes through linear byte identical; sRGB first round trip `"
                + ColorEvaluation.SRGB_FIRST_TOLERANCE + "`; linear first round trip `"
                + ColorEvaluation.LINEAR_FIRST_TOLERANCE + "`; flat gold `" + ColorEvaluation.GOLD_TOLERANCE + "` |");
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

    private void transfer(List<String> lines, ColorEvaluation.TransferChecks transfer) {
        lines.add("## Transfer functions (unit rows of Section 9.2)");
        lines.add("");
        lines.add("| Check | Result | Threshold |");
        lines.add("| :--- | :--- | :--- |");
        lines.add("| sRGB bytes → linear → sRGB bytes | " + transfer.bytesIdentical() + " of 256 identical "
                + "| all 256 |");
        lines.add("| sRGB first round trip, worst | " + scientific(transfer.worstSrgbFirst()) + " | `"
                + ColorEvaluation.SRGB_FIRST_TOLERANCE + "` |");
        lines.add("| Linear first round trip, worst | " + scientific(transfer.worstLinearFirst()) + " | `"
                + ColorEvaluation.LINEAR_FIRST_TOLERANCE + "` |");
        lines.add("| Linear first, inside `[0.04045 / 12.92, + 1e-8]` | " + scientific(transfer.worstInBreakpointWindow())
                + " | the branch step, about `2.33e-9` (Section 5) |");
        lines.add("| Codec versus the contract formula | " + scientific(transfer.maxReferenceDeviation()) + " | `0` |");
        lines.add("| Values swept, sRGB first | " + transfer.srgbFirstSamples() + " | |");
        lines.add("| Values swept, linear first | " + transfer.linearFirstSamples() + " | |");
        lines.add("");
    }

    private void hypothesis(List<String> lines, List<ColorEvaluation.Evaluated> evaluated) {
        lines.add("## H-A1 conversion rows by split (every RGB image, both sizes)");
        lines.add("");
        lines.add("| Split | Images | Holding | Bytes identical: none, linear, round trip | Max round trip error "
                + "| Max reference error | Misaligned samples | Transparent pixels | Flat gold images, mismatches |");
        lines.add("| :--- | ---: | ---: | :--- | ---: | ---: | ---: | ---: | :--- |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION, FixtureSplit.TEST}) {
            List<ColorEvaluation.Lossless> rows = evaluated.stream().filter(e -> e.imageCase().split() == split)
                    .map(ColorEvaluation.Evaluated::lossless).toList();
            List<ColorEvaluation.Lossless> gold = rows.stream().filter(r -> r.goldMismatches() >= 0).toList();
            lines.add("| " + split.printed() + " | " + rows.size() + " | "
                    + rows.stream().filter(ColorEvaluation.Lossless::holds).count() + " | "
                    + rows.stream().filter(ColorEvaluation.Lossless::identityBytes).count() + ", "
                    + rows.stream().filter(ColorEvaluation.Lossless::linearBytes).count() + ", "
                    + rows.stream().filter(ColorEvaluation.Lossless::roundTripBytes).count() + " | "
                    + scientific(rows.stream().mapToDouble(ColorEvaluation.Lossless::maxRoundTripError).max()
                    .orElse(0)) + " | "
                    + scientific(rows.stream().mapToDouble(ColorEvaluation.Lossless::maxReferenceError).max()
                    .orElse(0)) + " | "
                    + rows.stream().mapToInt(ColorEvaluation.Lossless::alignmentMismatches).sum() + " | "
                    + rows.stream().mapToInt(ColorEvaluation.Lossless::transparentPixels).sum() + " | "
                    + gold.size() + ", " + gold.stream().mapToInt(ColorEvaluation.Lossless::goldMismatches).sum()
                    + " |");
        }
        lines.add("");
    }

    private void storage(List<String> lines) {
        lines.add("## Footprint per image (fixed by the layout, not measured)");
        lines.add("");
        lines.add("| Size | 8 bit RGBA | `RgbaImage`, four `double` planes | `toLinear` new arrays, bytes "
                + "| `toSrgb` new arrays, bytes | `encode` new arrays, bytes |");
        lines.add("| ---: | ---: | ---: | :--- | :--- | :--- |");
        for (int n : new int[] {32, 64}) {
            long pixels = (long) n * n;
            lines.add("| " + n + " | " + 4 * pixels + " | " + 4 * Double.BYTES * pixels + " | 3, "
                    + 3 * Double.BYTES * pixels + " (alpha shared) | 3, " + 3 * Double.BYTES * pixels
                    + " (alpha shared) | 1, " + 4 * pixels + " |");
        }
        lines.add("");
        lines.add("`SrgbCodec.decode` allocates four planes and keeps no reference to its input; a conversion to the"
                + " image's own color space returns the image and allocates nothing. Object headers and the plane and"
                + " image objects come on top; the JMH figures in the benchmark document include them.");
        lines.add("");
    }

    private void perFixture(List<String> lines, List<ColorEvaluation.Evaluated> evaluated) {
        lines.add("## Per fixture");
        lines.add("");
        lines.add("| Fixture | Split | Holds | Max round trip error | Transparent pixels | Flat gold mismatches |");
        lines.add("| :--- | :--- | :--- | ---: | ---: | ---: |");
        for (ColorEvaluation.Evaluated e : evaluated) {
            ColorEvaluation.Lossless l = e.lossless();
            lines.add("| `" + e.imageCase().label() + "` | " + e.imageCase().split().printed() + " | "
                    + (l.holds() ? "yes" : "NO") + " | " + scientific(l.maxRoundTripError()) + " | "
                    + l.transparentPixels() + " | " + (l.goldMismatches() < 0 ? "-" : l.goldMismatches()) + " |");
        }
        lines.add("");
    }

    private void latency(List<String> lines, List<ColorEvaluation.Evaluated> cold,
                         List<ColorEvaluation.Evaluated> warm) {
        lines.add("## Latency (wall clock, one thread, `System.nanoTime()`; JMH figures are in the benchmark document)");
        lines.add("");
        lines.add("| Run | Size | Images | `decode` median, max µs | `toLinear` median, max µs "
                + "| `toSrgb` median, max µs | `encode` median, max µs |");
        lines.add("| :--- | ---: | ---: | :--- | :--- | :--- | :--- |");
        for (int size : new int[] {32, 64}) {
            latencyRow(lines, "first (cold JIT)", cold, size);
            latencyRow(lines, "second (warm)", warm, size);
        }
        lines.add("");
    }

    private void latencyRow(List<String> lines, String label, List<ColorEvaluation.Evaluated> evaluated, int size) {
        List<ColorEvaluation.Evaluated> rows = evaluated.stream()
                .filter(e -> e.imageCase().fixture().row().size() == size).toList();
        lines.add("| " + label + " | " + size + " | " + rows.size() + " | "
                + spread(rows.stream().mapToLong(ColorEvaluation.Evaluated::decodeNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(ColorEvaluation.Evaluated::toLinearNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(ColorEvaluation.Evaluated::toSrgbNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(ColorEvaluation.Evaluated::encodeNanos).sorted().toArray()) + " |");
    }

    private String spread(long[] sorted) {
        return sorted.length == 0 ? "-" : number(sorted[(sorted.length - 1) / 2] / 1e3, 1) + ", "
                + number(sorted[sorted.length - 1] / 1e3, 1);
    }

    /**
     * SHA-256, in case order, over each label (length prefixed), its lossless measurements and every sample of its
     * linear image, then the transfer function checks: everything {@code report.md} prints except wall clock.
     */
    private String digest(List<ColorEvaluation.Evaluated> evaluated, ColorEvaluation.TransferChecks transfer) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (ColorEvaluation.Evaluated e : evaluated) {
                text(sha, e.imageCase().label());
                text(sha, e.lossless().toString());
                RgbaImage linear = e.linear();
                for (ImagePlane plane : new ImagePlane[] {linear.r(), linear.g(), linear.b(), linear.alpha()}) {
                    for (double sample : plane.samples()) {
                        update(sha, Double.doubleToLongBits(sample));
                    }
                }
            }
            text(sha, transfer.toString());
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }

    private void text(MessageDigest sha, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        update(sha, bytes.length);
        sha.update(bytes);
    }

    private void update(MessageDigest sha, long bits) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            sha.update((byte) (bits >>> shift));
        }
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
