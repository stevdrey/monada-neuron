package monada.neuron.evaluation.geometry;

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
import monada.neuron.evaluation.visual.FixtureGroup;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;

/**
 * Runs the contour and signed distance field evaluation of issue #145 and writes {@code report.md},
 * {@code digest.txt} and {@code latency.md} under {@code --output-dir}. The first two are identical across runs
 * (contract Section 9.2 determinism row); {@code latency.md} holds wall clock and is not.
 *
 * <p>H-G2 is lossless and runs on every split (contract Section 8.10). The lossy baselines are reported for train and
 * validation only; the test split stays single use for issue #151.
 *
 * <p>Exit status {@code 0} when H-G2 holds on every mask and the second run reproduces the digest, {@code 1} when not,
 * {@code 2} on a usage or I/O error or when the fixture corpus cannot be loaded or evaluated.
 */
public final class ContourRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    private final ContourEvaluation evaluation = new ContourEvaluation();

    public static void main(String[] args) {
        System.exit(new ContourRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus;
        List<ContourEvaluation.Evaluated> cold;
        List<ContourEvaluation.Evaluated> warm;
        try {
            corpus = VisualFixtureCorpus.open();
            // Every split for the lossless checks (Section 8.10); the evaluation computes no lossy baseline on test.
            List<ContourEvaluation.MaskCase> cases = evaluation.cases(corpus.loadEverySplitForLosslessChecks());
            cold = evaluation.evaluate(cases);
            warm = evaluation.evaluate(cases);
        } catch (RuntimeException e) {
            err.println("cannot load or evaluate the fixtures: " + e);
            return 2;
        }
        String digest = digest(cold);
        boolean deterministic = digest.equals(digest(warm));
        long holding = warm.stream().filter(e -> e.lossless().holds()).count();
        long upsampled = warm.stream().filter(e -> e.lossless().upsampledMismatches() >= 0).count();
        boolean go = holding == warm.size() && deterministic;

        List<String> lines = new ArrayList<>();
        header(lines, corpus, digest, deterministic, go, holding, upsampled, warm.size());
        hypothesis(lines, warm);
        storage(lines, warm);
        baselines(lines, warm);
        lossless(lines, warm);
        lossy(lines, warm);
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
        out.println("H-G2 holds on " + holding + " of " + warm.size() + " masks; deterministic " + deterministic
                + "; digest " + digest);
        out.println("report written to " + outputDir.resolve("report.md"));
        return go ? 0 : 1;
    }

    private void header(List<String> lines, VisualFixtureCorpus corpus, String digest, boolean deterministic,
                        boolean go, long holding, long upsampled, int masks) {
        Runtime runtime = Runtime.getRuntime();
        lines.add("# Contour and signed distance field evaluation (issue #145)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `" + corpus.manifest().sha256()
                + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "`; H-G2 on every split (lossless, Section 8.10);"
                + " lossy baselines on train and validation only |");
        lines.add("| H-G2 | " + (go ? "HOLDS" : "REFUTED") + ": " + holding + " of " + masks
                + " masks invert exactly and match the reference; determinism " + (deterministic ? "exact" : "FAILED")
                + "; x2 resolution check on " + upsampled + " of " + masks
                + " masks (32 px only: a 64 px mask cannot double within 64) |");
        lines.add("| Thresholds (Section 9.2) | contour re rasterization exact; SDF sign exact; SDF versus brute force "
                + "`" + ContourEvaluation.SDF_TOLERANCE + " px`; band `±4 px` |");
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

    private void hypothesis(List<String> lines, List<ContourEvaluation.Evaluated> evaluated) {
        lines.add("## H-G2 by split (every mask, both sizes)");
        lines.add("");
        lines.add("| Split | Masks | Holding | Contour mismatched px | x2 mismatched px | SDF sign mismatched px "
                + "| Zero samples | Max SDF error px | Topology violations |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (FixtureSplit split : new FixtureSplit[] {FixtureSplit.TRAIN, FixtureSplit.VALIDATION, FixtureSplit.TEST}) {
            List<ContourEvaluation.Lossless> rows = evaluated.stream().filter(e -> e.maskCase().split() == split)
                    .map(ContourEvaluation.Evaluated::lossless).toList();
            lines.add("| " + split.printed() + " | " + rows.size() + " | "
                    + rows.stream().filter(ContourEvaluation.Lossless::holds).count() + " | "
                    + rows.stream().mapToInt(ContourEvaluation.Lossless::contourMismatches).sum() + " | "
                    + rows.stream().mapToInt(r -> Math.max(0, r.upsampledMismatches())).sum() + " | "
                    + rows.stream().mapToInt(ContourEvaluation.Lossless::signMismatches).sum() + " | "
                    + rows.stream().mapToInt(ContourEvaluation.Lossless::zeroSamples).sum() + " | "
                    + scientific(rows.stream().mapToDouble(ContourEvaluation.Lossless::maxReferenceError).max()
                    .orElse(0)) + " | "
                    + rows.stream().filter(r -> r.outerRings() != r.topology().components()
                    || r.holeRings() != r.topology().holes()).count() + " |");
        }
        lines.add("");
    }

    private void storage(List<String> lines, List<ContourEvaluation.Evaluated> evaluated) {
        lines.add("## Storage by group and size (mean bytes per mask, every split)");
        lines.add("");
        lines.add("| Group | Size | Masks | Rings (outer + holes) | Vertices | Packed mask | Contour | SDF doubles "
                + "| SDF 8 bit |");
        lines.add("| :--- | ---: | ---: | :--- | ---: | ---: | ---: | ---: | ---: |");
        for (FixtureGroup group : new FixtureGroup[] {FixtureGroup.POSITIVE, FixtureGroup.COMPOSITE,
                FixtureGroup.NEGATIVE, FixtureGroup.AMBIGUOUS}) {
            for (int size : new int[] {32, 64}) {
                List<ContourEvaluation.Lossless> rows = evaluated.stream()
                        .filter(e -> e.maskCase().fixture().row().group() == group
                                && e.maskCase().fixture().row().size() == size)
                        .map(ContourEvaluation.Evaluated::lossless).toList();
                if (rows.isEmpty()) {
                    continue;
                }
                lines.add("| " + group.printed() + " | " + size + " | " + rows.size() + " | "
                        + number(rows.stream().mapToInt(ContourEvaluation.Lossless::outerRings).average().orElse(0), 2)
                        + " + " + number(rows.stream().mapToInt(ContourEvaluation.Lossless::holeRings).average()
                        .orElse(0), 2) + " | "
                        + number(rows.stream().mapToInt(ContourEvaluation.Lossless::vertices).average().orElse(0), 1)
                        + " | " + number(rows.stream().mapToInt(ContourEvaluation.Lossless::maskBytes).average()
                        .orElse(0), 0) + " | "
                        + number(rows.stream().mapToInt(ContourEvaluation.Lossless::contourBytes).average().orElse(0), 1)
                        + " | " + number(rows.stream().mapToInt(ContourEvaluation.Lossless::sdfBytes).average()
                        .orElse(0), 0) + " | " + size * size + " |");
            }
        }
        lines.add("");
        lines.add("Layouts: packed mask `ceil(N² / 8)`; contour in the polygon layout of Section 12 without "
                + "simplification (`4 + Σ (2 + 2 V)`); SDF doubles `8 N²`; SDF 8 bit one signed byte per sample at "
                + "`1/16 px` (band `±64` steps). Every representation here except the 8 bit field is lossless.");
        lines.add("");
    }

    private void baselines(List<String> lines, List<ContourEvaluation.Evaluated> evaluated) {
        lines.add("## Mask versus contour versus SDF versus polygon, train and validation (mean bytes on the same masks)");
        lines.add("");
        lines.add("| Group | Size | Masks | Packed mask B | Contour B | DP polygon B | SDF doubles B | SDF 8 bit B "
                + "| DP IoU (min) | DP Hausdorff px (max) | DP topology violations | 8 bit SDF max error px "
                + "| 8 bit SDF sign changes |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (FixtureGroup group : new FixtureGroup[] {FixtureGroup.POSITIVE, FixtureGroup.COMPOSITE,
                FixtureGroup.NEGATIVE, FixtureGroup.AMBIGUOUS}) {
            for (int size : new int[] {32, 64}) {
                List<ContourEvaluation.Evaluated> rows = evaluated.stream()
                        .filter(e -> e.lossy() != null && e.maskCase().fixture().row().group() == group
                                && e.maskCase().fixture().row().size() == size).toList();
                if (rows.isEmpty()) {
                    continue;
                }
                lines.add("| " + group.printed() + " | " + size + " | " + rows.size() + " | "
                        + number(rows.stream().mapToInt(e -> e.lossless().maskBytes()).average().orElse(0), 0) + " | "
                        + number(rows.stream().mapToInt(e -> e.lossless().contourBytes()).average().orElse(0), 1)
                        + " | " + number(rows.stream().mapToInt(e -> e.lossy().polygon().bytes()).average().orElse(0), 1)
                        + " | " + number(rows.stream().mapToInt(e -> e.lossless().sdfBytes()).average().orElse(0), 0)
                        + " | " + number(rows.stream().mapToInt(e -> e.lossy().quantizedBytes()).average().orElse(0), 0)
                        + " | " + number(rows.stream().mapToDouble(e -> e.lossy().polygonIou()).min().orElse(1), 4)
                        + " | " + number(rows.stream().mapToDouble(e -> e.lossy().polygonBoundary().hausdorff()).max()
                        .orElse(0), 3)
                        + " | " + rows.stream().filter(e -> !e.lossy().polygonTopology().equals(e.lossless().topology()))
                        .count() + " | "
                        + number(rows.stream().mapToDouble(e -> e.lossy().quantizedMaxError()).max().orElse(0), 4)
                        + " | " + rows.stream().mapToInt(e -> e.lossy().quantizedSignMismatches()).sum() + " |");
            }
        }
        lines.add("");
        lines.add("Mask, contour and doubles SDF are lossless (H-G2). The polygon is Section 12's Douglas Peucker at "
                + "`ε = 0.5 px`, re rasterized with the nonzero winding rule; the 8 bit SDF stores `round(d · 16)` "
                + "and its error bound is `1/32 px`. Bytes are reported, never gated (Section 12).");
        lines.add("");
    }

    private void lossless(List<String> lines, List<ContourEvaluation.Evaluated> evaluated) {
        lines.add("## Per mask, lossless (every split)");
        lines.add("");
        lines.add("| Mask | Split | Group | Components, holes | Rings | Vertices | Contour px | x2 px | Sign px "
                + "| Max SDF error | Mask B | Contour B | SDF B | H-G2 |");
        lines.add("| :--- | :--- | :--- | :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |");
        for (ContourEvaluation.Evaluated e : evaluated) {
            ContourEvaluation.Lossless l = e.lossless();
            lines.add("| `" + e.maskCase().label() + "` | " + e.maskCase().split().printed() + " | "
                    + e.maskCase().fixture().row().group().printed() + " | " + l.topology().components() + ", "
                    + l.topology().holes() + " | " + l.outerRings() + " + " + l.holeRings() + " | " + l.vertices()
                    + " | " + l.contourMismatches() + " | " + (l.upsampledMismatches() < 0 ? "-"
                    : Integer.toString(l.upsampledMismatches())) + " | " + l.signMismatches() + " | "
                    + scientific(l.maxReferenceError()) + " | " + l.maskBytes() + " | " + l.contourBytes() + " | "
                    + l.sdfBytes() + " | " + (l.holds() ? "holds" : "FAILS") + " |");
        }
        lines.add("");
    }

    private void lossy(List<String> lines, List<ContourEvaluation.Evaluated> evaluated) {
        lines.add("## Per mask, lossy baselines (train and validation)");
        lines.add("");
        lines.add("| Mask | Split | DP rings, vertices | DP bytes | DP IoU | DP mean px | DP Hausdorff px "
                + "| DP components, holes | 8 bit SDF max error |");
        lines.add("| :--- | :--- | :--- | ---: | ---: | ---: | ---: | :--- | ---: |");
        for (ContourEvaluation.Evaluated e : evaluated) {
            ContourEvaluation.Lossy l = e.lossy();
            if (l == null) {
                continue;
            }
            ContourEvaluation.Topology t = l.polygonTopology();
            lines.add("| `" + e.maskCase().label() + "` | " + e.maskCase().split().printed() + " | "
                    + l.polygon().rings() + ", " + l.polygon().vertices() + " | " + l.polygon().bytes() + " | "
                    + number(l.polygonIou(), 4) + " | " + number(l.polygonBoundary().mean(), 3) + " | "
                    + number(l.polygonBoundary().hausdorff(), 3) + " | " + t.components() + ", " + t.holes()
                    + (t.equals(e.lossless().topology()) ? "" : " (VIOLATION)") + " | "
                    + number(l.quantizedMaxError(), 4) + " |");
        }
        lines.add("");
    }

    private void latency(List<String> lines, List<ContourEvaluation.Evaluated> cold,
                         List<ContourEvaluation.Evaluated> warm) {
        lines.add("## Latency (wall clock, one thread, `System.nanoTime()`; JMH figures are in the benchmark document)");
        lines.add("");
        lines.add("| Run | Size | Masks | `Contour.of` median, max µs | `rasterize` median, max µs "
                + "| `SignedDistanceField.of` median, max µs |");
        lines.add("| :--- | ---: | ---: | :--- | :--- | :--- |");
        for (int size : new int[] {32, 64}) {
            latencyRow(lines, "first (cold JIT)", cold, size);
            latencyRow(lines, "second (warm)", warm, size);
        }
        lines.add("");
    }

    private void latencyRow(List<String> lines, String label, List<ContourEvaluation.Evaluated> evaluated, int size) {
        List<ContourEvaluation.Evaluated> rows = evaluated.stream()
                .filter(e -> e.maskCase().fixture().row().size() == size).toList();
        lines.add("| " + label + " | " + size + " | " + rows.size() + " | "
                + spread(rows.stream().mapToLong(ContourEvaluation.Evaluated::contourNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(ContourEvaluation.Evaluated::rasterizeNanos).sorted().toArray()) + " | "
                + spread(rows.stream().mapToLong(ContourEvaluation.Evaluated::fieldNanos).sorted().toArray()) + " |");
    }

    private String spread(long[] sorted) {
        return sorted.length == 0 ? "-" : number(sorted[(sorted.length - 1) / 2] / 1e3, 1) + ", "
                + number(sorted[sorted.length - 1] / 1e3, 1);
    }

    /**
     * SHA-256, in case order, over each label (length prefixed), the ring and vertex counts, every contour vertex,
     * hole flag and SDF sample, the lossless measurements, and the lossy baselines with the polygon raster: everything
     * {@code report.md} prints.
     */
    private String digest(List<ContourEvaluation.Evaluated> evaluated) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (ContourEvaluation.Evaluated e : evaluated) {
                text(sha, e.maskCase().label());
                update(sha, e.contour().rings().size());
                for (Contour.Ring ring : e.contour().rings()) {
                    sha.update((byte) (ring.hole() ? 1 : 0));
                    update(sha, ring.vertexCount());
                    for (double value : ring.xy()) {
                        update(sha, Double.doubleToLongBits(value));
                    }
                }
                for (double sample : e.field().distances()) {
                    update(sha, Double.doubleToLongBits(sample));
                }
                text(sha, e.lossless().toString());
                text(sha, String.valueOf(e.lossy()));
                if (e.lossy() != null) {
                    BinaryMask polygon = e.lossy().polygon().mask();
                    for (int y = 0; y < polygon.height(); y++) {
                        for (int x = 0; x < polygon.width(); x++) {
                            sha.update((byte) (polygon.get(x, y) ? 1 : 0));
                        }
                    }
                }
            }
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
