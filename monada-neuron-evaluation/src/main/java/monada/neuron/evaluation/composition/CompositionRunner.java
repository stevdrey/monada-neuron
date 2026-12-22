// ABOUTME: Command line runner of the composition evaluation of issue #150: writes the report, the JSON and the PNGs.
// ABOUTME: Exit 0 when the replay, H-C1 on validation, the allocation checks and the controls hold; 1 when not.
package monada.neuron.evaluation.composition;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;

/**
 * Runs {@link CompositionEvaluation} and writes, under {@code --output-dir}: {@code report.md}, {@code report.json},
 * one PNG per shape render id and size (the image composed from the gold layers), and {@code digest.txt}.
 *
 * <p>The files hold pass or fail for every allocation check and never a byte count, so JIT noise cannot change them:
 * two fresh JVM runs give identical files. {@code digest.txt} is the SHA-256 over the names and bytes of
 * {@code report.md}, {@code report.json} and every PNG, in sorted name order; it is outside its own hash and the
 * report does not quote it.
 *
 * <p>The gold layer replay reads every split, which Section 8.10 of the contract allows for a lossless check. H-C1 is
 * scored on validation only. The test split's fitted layers are never scored; that belongs to issue #151.
 *
 * <p>Exit status {@code 0} when everything holds, {@code 1} when a check fails or a control is not detected,
 * {@code 2} on a usage or I/O error or when the fixtures cannot be loaded or evaluated. An allocation check that this
 * JVM cannot measure does not hold, so it gives {@code 1}.
 */
public final class CompositionRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    public static void main(String[] args) {
        System.exit(new CompositionRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        return execute(args, out, err, VisualFixtureCorpus::open);
    }

    /** The same run over a given corpus source, so a test can make loading fail. */
    int execute(String[] args, PrintStream out, PrintStream err, Supplier<VisualFixtureCorpus> source) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus;
        CompositionEvaluation.Outcome outcome;
        try {
            corpus = source.get();
            outcome = new CompositionEvaluation(corpus).run();
        } catch (RuntimeException e) {
            err.println("cannot load or evaluate the fixtures: " + e);
            return 2;
        }
        String digest;
        try {
            Files.createDirectories(outputDir);
            Map<String, byte[]> files = new TreeMap<>();
            files.put("report.md", (String.join("\n", report(corpus, outcome)) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            files.put("report.json", (json(corpus, outcome) + "\n").getBytes(StandardCharsets.UTF_8));
            for (CompositionEvaluation.Replay replay : outcome.replays()) {
                files.put(replay.id() + "-" + replay.size() + ".png", png(replay.rgba(), replay.size()));
            }
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                Files.write(outputDir.resolve(file.getKey()), file.getValue());
            }
            digest = digest(files);
            Files.writeString(outputDir.resolve("digest.txt"), digest + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            err.println("cannot write the report: " + e.getMessage());
            return 2;
        }
        out.println("gold layer replay " + word(outcome.replayHolds()) + "; H-C1 on validation "
                + word(outcome.hypothesisHolds()) + "; allocation checks " + word(outcome.allocationVerdict())
                + "; controls " + (outcome.controlsDetected() ? "all detected" : "NOT ALL DETECTED") + "; digest "
                + digest);
        out.println("report written to " + outputDir.resolve("report.md"));
        return outcome.holds() ? 0 : 1;
    }

    private String word(boolean holds) {
        return holds ? "holds" : "FAILS";
    }

    private String word(Optional<Boolean> verdict) {
        return verdict.map(this::word).orElse("not measured");
    }

    // ---- report.md ----

    private List<String> report(VisualFixtureCorpus corpus, CompositionEvaluation.Outcome outcome) {
        List<String> lines = new ArrayList<>();
        lines.add("# Composition evaluation (issue #150)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `"
                + corpus.manifest().sha256() + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "` |");
        lines.add("| Splits | gold layer replay: every split (lossless, Section 8.10); H-C1: validation only; "
                + "no fitted layer of the test split is scored |");
        lines.add("| Fitter thresholds | `FitThresholds.SELECTED`, chosen by #144 on validation; nothing is chosen here |");
        lines.add("| Gold layer replay (Section 9.2, composition versus direct mask fill) | "
                + word(outcome.replayHolds()) + " |");
        lines.add("| H-C1 on validation, as far as this runner judges it | " + word(outcome.hypothesisHolds()) + " |");
        lines.add("| Allocation checks of this runner | " + word(outcome.allocationVerdict()) + " |");
        lines.add("| Negative controls | " + (outcome.controlsDetected() ? "all detected" : "NOT ALL DETECTED") + " |");
        lines.add("| JDK | " + System.getProperty("java.vendor") + " " + Runtime.version() + " |");
        lines.add("| OS and architecture | " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + ", " + System.getProperty("os.arch") + " |");
        lines.add("");
        lines.add("Gate V5 also needs the JMH rows of `CompositorBenchmark` (allocation in both JVM profiles and the "
                + "10x latency bound). They are in `docs/benchmarks/visual-composition.md`, where V5 is decided. This "
                + "report does not call V5.");
        lines.add("");
        replayTable(lines, outcome.replays());
        reuseTables(lines, outcome.reuse());
        colorTables(lines, outcome.color());
        controlTable(lines, outcome.controls());
        allocationTable(lines, outcome.allocations());
        return lines;
    }

    private void replayTable(List<String> lines, List<CompositionEvaluation.Replay> replays) {
        lines.add("## Gold layer replay (every shape render id, every split)");
        lines.add("");
        lines.add("Each id is composed from its gold layers by `Compositor.render`. Coverage: each layer's "
                + "`InstanceRasterizer` render against that layer's gold coverage, IoU `1.0` required. Bytes: the composed "
                + "image against the stored fixture pixels, `0` allowed for flat ids and `1` otherwise.");
        lines.add("");
        lines.add("| Id | Size | Fills | Layers | Coverage IoU 1.0 | Max byte error | Allowed | Result |");
        lines.add("| :--- | ---: | :--- | ---: | :---: | ---: | ---: | :---: |");
        for (CompositionEvaluation.Replay r : replays) {
            lines.add("| `" + r.id() + "` | " + r.size() + " | " + r.fills() + " | " + r.layers() + " | "
                    + (r.coverageExact() ? "yes" : "NO") + " | " + r.maxByteError() + " | " + r.tolerance() + " | "
                    + (r.pass() ? "pass" : "FAIL") + " |");
        }
        lines.add("");
        lines.add("### Representation bytes (reported, never gated)");
        lines.add("");
        lines.add("Fixed layouts of contract Section 12. \"Shared\" counts each distinct geometry of an id once. \"Copy "
                + "per layer\" counts it once per fitted layer; it is this evaluation's own comparison, not a Section 12 "
                + "layout. PNG and WebP bytes are the manifest columns.");
        lines.add("");
        lines.add("| Id | Size | Shared | Copy per layer | PNG | WebP lossless | WebP q75 |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (CompositionEvaluation.Replay r : replays) {
            lines.add("| `" + r.id() + "` | " + r.size() + " | " + r.sharedBytes() + " | " + r.copyBytes() + " | "
                    + r.pngBytes() + " | " + bytes(r.webpLosslessBytes()) + " | " + bytes(r.webpQ75Bytes()) + " |");
        }
        lines.add("");
        lines.add("### Aliasing against an 8x8 supersampled render (reported, never gated)");
        lines.add("");
        lines.add("Mean absolute error of the 8 bit values divided by `255`, per channel `R, G, B, A`. The compositor "
                + "uses the binary center rule and does not antialias, so the error sits on edge pixels: pixels whose 64 "
                + "sub samples do not all agree on which layers cover them. A textured id also differs inside the shape, "
                + "where the sub samples of one pixel read different texels.");
        lines.add("");
        lines.add("| Id | Size | Edge pixels | All pixels | Edge pixels only |");
        lines.add("| :--- | ---: | ---: | :--- | :--- |");
        for (CompositionEvaluation.Replay r : replays) {
            lines.add("| `" + r.id() + "` | " + r.size() + " | " + r.edgePixels() + " | " + channels(r.errorAll())
                    + " | " + (r.edgePixels() == 0 ? "-" : channels(r.errorEdge())) + " |");
        }
        lines.add("");
    }

    private void reuseTables(List<String> lines, List<CompositionEvaluation.ReuseId> reuse) {
        lines.add("## H-C1 (a): reuse on the validation composite ids");
        lines.add("");
        lines.add("Per id: the 64x64 mask is fitted with its annotation, and eight instances are built by reference on "
                + "the fitted canonical geometry, one at each non circle pose of Section 8.4. The pose is the absolute "
                + "gold pose; the pose the fitter returned is not applied. Each instance, rendered alone, is scored "
                + "against the gold render of the id's `gold_geometry` at the same pose with the composite row of "
                + "Section 9.2 (IoU `>= 0.95`, mean boundary `<= 0.5 px`, Hausdorff `<= 1.5 px`).");
        lines.add("");
        lines.add("Counts: *attempted* is 8 poses at 2 sizes. *Accepted* passes the two pixel rule, so a render exists. "
                + "*Gated* is accepted and at least `8` px of rendered extent. Pose 4 at 32 has an extent of 6 px, so it "
                + "is scored and never gated.");
        lines.add("");
        lines.add("| Id | Fit | One geometry object | Attempted | Accepted | Gated | Gated passing | Result |");
        lines.add("| :--- | :--- | :---: | ---: | ---: | ---: | ---: | :---: |");
        for (CompositionEvaluation.ReuseId id : reuse) {
            long passing = id.poses().stream().filter(p -> p.gated() && p.pass()).count();
            lines.add("| `" + id.id() + "` | " + id.fit() + " | " + (id.oneGeometry() ? "yes" : "NO") + " | "
                    + id.attempted() + " | " + id.accepted() + " | " + id.gated() + " | " + passing + " | "
                    + (id.pass() ? "pass" : "FAIL") + " |");
        }
        lines.add("");
        lines.add("| Id | Pose | Size | Accepted | Gated | IoU | Mean bnd px | Hausdorff px | Meets the row |");
        lines.add("| :--- | ---: | ---: | :---: | :---: | ---: | ---: | ---: | :---: |");
        List<String> skipped = new ArrayList<>();
        for (CompositionEvaluation.ReuseId id : reuse) {
            for (CompositionEvaluation.PoseScore p : id.poses()) {
                if (!p.accepted()) {
                    skipped.add("- `" + id.id() + "` pose " + p.pose() + " at " + p.size()
                            + ": `TRANSFORM_OUT_OF_RANGE`, skipped, not a success");
                }
                lines.add("| `" + id.id() + "` | " + p.pose() + " | " + p.size() + " | " + yes(p.accepted()) + " | "
                        + yes(p.gated()) + " | " + number(p.iou(), 4) + " | " + number(p.meanBoundary(), 3) + " | "
                        + number(p.hausdorff(), 3) + " | " + (p.accepted() ? (p.pass() ? "yes" : "NO") : "-") + " |");
            }
        }
        lines.add("");
        lines.add("Skipped renders:");
        lines.add("");
        lines.addAll(skipped.isEmpty() ? List.of("- none") : skipped);
        lines.add("");
        lines.add("## H-C1 (b): one compositor call against direct mask filling");
        lines.add("");
        lines.add("Per id and size, the accepted instances are drawn in one `Compositor.render` call, in pose order, "
                + "with the palette color of their pose and ordinal `p - 1`. The image must equal the `DirectMaskFill` "
                + "reference byte for byte (both as `SrgbCodec.encode` bytes). `DirectMaskFill` never calls "
                + "`Compositor`. The allocation column is the budget of Section 9.2 for that call.");
        lines.add("");
        lines.add("| Id | Size | Layers in the call | Same bytes | Within the allocation budget |");
        lines.add("| :--- | ---: | ---: | :---: | :---: |");
        for (CompositionEvaluation.ReuseId id : reuse) {
            for (CompositionEvaluation.OneCall call : id.calls()) {
                lines.add("| `" + id.id() + "` | " + call.size() + " | " + call.layers() + " | "
                        + (call.sameBytes() ? "yes" : "NO") + " | " + budget(call.withinBudget()) + " |");
            }
        }
        lines.add("");
    }

    private void colorTables(List<String> lines, List<CompositionEvaluation.ColorRow> color) {
        lines.add("## H-C1 (c): color on the fitted layers of the validation shape render ids");
        lines.add("");
        lines.add("Each fitted layer is fitted from its own coverage mask at that size and composed at its fitted pose "
                + "with its gold appearance; background layers are taken as stored. A gated layer must meet its geometry "
                + "row of Section 9.2 against its coverage mask. On the agreeing pixels the composed bytes must match the "
                + "stored RGBA (`0` for flat fills, `1` for blended ones). A layer under `8` px of rendered extent is "
                + "reported and not gated. PSNR over every pixel and the pose error are reported, never gated.");
        lines.add("");
        lines.add("| Id | Size | Agreeing pixels | Max byte error on them | Allowed | PSNR dB, all pixels | "
                + "Max alpha byte error | Result |");
        lines.add("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | :---: |");
        for (CompositionEvaluation.ColorRow row : color) {
            lines.add("| `" + row.id() + "` | " + row.size() + " | " + row.agreeing() + " of " + row.pixels() + " | "
                    + row.maxAgreeingError() + " | " + (row.colorGated() ? row.tolerance() : "not gated") + " | "
                    + number(row.psnr(), 2) + " | " + row.alphaMaxError() + " | "
                    + (row.pass() ? "pass" : "FAIL" + (row.note().isEmpty() ? "" : ": " + row.note())) + " |");
        }
        lines.add("");
        lines.add("| Id | Size | Layer | Role | Gated | Outcome | IoU | Mean bnd px | Hausdorff px | "
                + "Pose error (px, scale, deg) | Result |");
        lines.add("| :--- | ---: | ---: | :--- | :---: | :--- | ---: | ---: | ---: | :--- | :---: |");
        for (CompositionEvaluation.ColorRow row : color) {
            for (CompositionEvaluation.FittedLayer layer : row.layers()) {
                lines.add("| `" + row.id() + "` | " + row.size() + " | " + layer.index() + " | " + layer.role() + " | "
                        + yes(layer.gated()) + " | " + layer.outcome() + " | " + number(layer.iou(), 4) + " | "
                        + number(layer.meanBoundary(), 3) + " | " + number(layer.hausdorff(), 3) + " | "
                        + layer.poseError() + " | " + (layer.pass() ? (layer.gated() ? "pass" : "reported") : "FAIL")
                        + " |");
            }
        }
        lines.add("");
    }

    private void controlTable(List<String> lines, List<CompositionEvaluation.Control> controls) {
        lines.add("## Negative controls");
        lines.add("");
        lines.add("Each control hands a deliberately wrong input to the same check method the rows above use, on `"
                + CompositionEvaluation.CONTROL_ID + "`. The check must fail. A control that is not detected fails the "
                + "run, because the check it guards could then not fail either.");
        lines.add("");
        lines.add("| Control | Check | Result |");
        lines.add("| :--- | :--- | :--- |");
        for (CompositionEvaluation.Control control : controls) {
            lines.add("| " + control.name() + " | " + control.check() + " | "
                    + (control.detected() ? "detected" : "NOT DETECTED")
                    + (control.note().isEmpty() ? "" : " (" + control.note() + ")") + " |");
        }
        lines.add("");
    }

    private void allocationTable(List<String> lines, List<CompositionEvaluation.Allocation> allocations) {
        lines.add("## Allocation checks of this runner");
        lines.add("");
        lines.add("The fitter ran first in this JVM: every fit of the sections above was done before the first "
                + "allocation was measured. One `Compositor.render` call is measured after "
                + CompositionEvaluation.WARM_UP_CALLS + " warm up calls, with the thread allocation counter of the JDK. "
                + "The budget is the measured size of the four sample arrays plus `"
                + CompositionEvaluation.BUDGET_SLACK_BYTES + "` bytes; every byte the JDK allocates inside the call "
                + "counts. After " + CompositionEvaluation.WARM_UP_CALLS + " calls `render` is not fully compiled, so "
                + "these rows show real fitted geometries in a JVM where the fitter ran, and the `fitted` JMH rows show "
                + "the compiled code. Only pass or fail is written, never a byte count, so the files do not change "
                + "between runs.");
        lines.add("");
        lines.add("| Workload | Size | Within the budget |");
        lines.add("| :--- | ---: | :---: |");
        for (CompositionEvaluation.Allocation allocation : allocations) {
            lines.add("| " + allocation.workload() + " | " + allocation.size() + " | "
                    + budget(allocation.withinBudget()) + " |");
        }
        lines.add("");
    }

    private String budget(Optional<Boolean> within) {
        return within.map(w -> w ? "pass" : "FAIL").orElse("not measured");
    }

    private String yes(boolean value) {
        return value ? "yes" : "no";
    }

    private String bytes(OptionalLong bytes) {
        return bytes.isPresent() ? Long.toString(bytes.getAsLong()) : "NA";
    }

    private String channels(double[] values) {
        List<String> printed = new ArrayList<>();
        for (double value : values) {
            printed.add(number(value, 5));
        }
        return String.join(", ", printed);
    }

    private String number(double value, int digits) {
        if (Double.isNaN(value)) {
            return "-";
        }
        if (Double.isInfinite(value)) {
            return "inf";
        }
        return String.format(Locale.ROOT, "%." + digits + "f", value);
    }

    // ---- report.json ----

    private String json(VisualFixtureCorpus corpus, CompositionEvaluation.Outcome outcome) {
        StringBuilder json = new StringBuilder("{\n");
        field(json, 1, "contract", quote("visual-geometry/1"), true);
        field(json, 1, "manifestVersion", quote(corpus.manifest().version()), true);
        field(json, 1, "manifestSha256", quote(corpus.manifest().sha256()), true);
        field(json, 1, "replayHolds", Boolean.toString(outcome.replayHolds()), true);
        field(json, 1, "hypothesisHoldsOnValidation", Boolean.toString(outcome.hypothesisHolds()), true);
        field(json, 1, "allocationChecksHold", optional(outcome.allocationVerdict()), true);
        field(json, 1, "controlsDetected", Boolean.toString(outcome.controlsDetected()), true);

        List<String> replays = new ArrayList<>();
        for (CompositionEvaluation.Replay r : outcome.replays()) {
            replays.add("{" + pair("id", quote(r.id())) + ", " + pair("size", r.size()) + ", "
                    + pair("fills", quote(r.fills())) + ", " + pair("layers", r.layers()) + ", "
                    + pair("coverageExact", r.coverageExact()) + ", " + pair("maxByteError", r.maxByteError()) + ", "
                    + pair("tolerance", r.tolerance()) + ", " + pair("pass", r.pass()) + ", "
                    + pair("sharedBytes", r.sharedBytes()) + ", " + pair("copyPerLayerBytes", r.copyBytes()) + ", "
                    + pair("pngBytes", r.pngBytes()) + ", "
                    + pair("webpLosslessBytes", optional(r.webpLosslessBytes())) + ", "
                    + pair("webpQ75Bytes", optional(r.webpQ75Bytes())) + ", " + pair("edgePixels", r.edgePixels())
                    + ", " + pair("errorAll", array(r.errorAll())) + ", " + pair("errorEdge", array(r.errorEdge()))
                    + "}");
        }
        list(json, "replay", replays, true);

        List<String> reuse = new ArrayList<>();
        for (CompositionEvaluation.ReuseId id : outcome.reuse()) {
            List<String> poses = new ArrayList<>();
            for (CompositionEvaluation.PoseScore p : id.poses()) {
                poses.add("{" + pair("pose", p.pose()) + ", " + pair("size", p.size()) + ", "
                        + pair("accepted", p.accepted()) + ", " + pair("gated", p.gated()) + ", "
                        + pair("iou", real(p.iou())) + ", " + pair("meanBoundary", real(p.meanBoundary())) + ", "
                        + pair("hausdorff", real(p.hausdorff())) + ", " + pair("meetsRow", p.pass()) + "}");
            }
            List<String> calls = new ArrayList<>();
            for (CompositionEvaluation.OneCall call : id.calls()) {
                calls.add("{" + pair("size", call.size()) + ", " + pair("layers", call.layers()) + ", "
                        + pair("sameBytes", call.sameBytes()) + ", "
                        + pair("withinBudget", optional(call.withinBudget())) + "}");
            }
            reuse.add("{" + pair("id", quote(id.id())) + ", " + pair("fit", quote(id.fit())) + ", "
                    + pair("oneGeometry", id.oneGeometry()) + ", " + pair("attempted", id.attempted()) + ", "
                    + pair("accepted", id.accepted()) + ", " + pair("gated", id.gated()) + ", "
                    + pair("pass", id.pass()) + ", " + pair("poses", "[" + String.join(", ", poses) + "]") + ", "
                    + pair("calls", "[" + String.join(", ", calls) + "]") + "}");
        }
        list(json, "reuse", reuse, true);

        List<String> color = new ArrayList<>();
        for (CompositionEvaluation.ColorRow row : outcome.color()) {
            List<String> layers = new ArrayList<>();
            for (CompositionEvaluation.FittedLayer layer : row.layers()) {
                layers.add("{" + pair("index", layer.index()) + ", " + pair("role", quote(layer.role())) + ", "
                        + pair("gated", layer.gated()) + ", " + pair("outcome", quote(layer.outcome())) + ", "
                        + pair("iou", real(layer.iou())) + ", " + pair("meanBoundary", real(layer.meanBoundary()))
                        + ", " + pair("hausdorff", real(layer.hausdorff())) + ", "
                        + pair("poseError", quote(layer.poseError())) + ", " + pair("pass", layer.pass()) + "}");
            }
            color.add("{" + pair("id", quote(row.id())) + ", " + pair("size", row.size()) + ", "
                    + pair("agreeingPixels", row.agreeing()) + ", " + pair("pixels", row.pixels()) + ", "
                    + pair("maxAgreeingByteError", row.maxAgreeingError()) + ", "
                    + pair("tolerance", row.tolerance()) + ", " + pair("colorGated", row.colorGated()) + ", "
                    + pair("psnr", real(row.psnr())) + ", " + pair("alphaMaxError", row.alphaMaxError()) + ", "
                    + pair("pass", row.pass()) + ", " + pair("layers", "[" + String.join(", ", layers) + "]") + "}");
        }
        list(json, "color", color, true);

        List<String> controls = new ArrayList<>();
        for (CompositionEvaluation.Control control : outcome.controls()) {
            controls.add("{" + pair("name", quote(control.name())) + ", " + pair("check", quote(control.check()))
                    + ", " + pair("detected", control.detected()) + "}");
        }
        list(json, "controls", controls, true);

        List<String> allocations = new ArrayList<>();
        for (CompositionEvaluation.Allocation allocation : outcome.allocations()) {
            allocations.add("{" + pair("workload", quote(allocation.workload())) + ", "
                    + pair("size", allocation.size()) + ", "
                    + pair("withinBudget", optional(allocation.withinBudget())) + "}");
        }
        list(json, "allocation", allocations, false);
        return json.append("}").toString();
    }

    private void field(StringBuilder json, int depth, String name, String value, boolean more) {
        json.append("  ".repeat(depth)).append(quote(name)).append(": ").append(value).append(more ? ",\n" : "\n");
    }

    private void list(StringBuilder json, String name, List<String> items, boolean more) {
        json.append("  ").append(quote(name)).append(": [\n");
        for (int i = 0; i < items.size(); i++) {
            json.append("    ").append(items.get(i)).append(i + 1 < items.size() ? ",\n" : "\n");
        }
        json.append("  ]").append(more ? ",\n" : "\n");
    }

    private String pair(String name, Object value) {
        return quote(name) + ": " + value;
    }

    private String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** A JSON number, or {@code null} for a value JSON cannot hold. */
    private String real(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? "null" : Double.toString(value);
    }

    private String array(double[] values) {
        List<String> printed = new ArrayList<>();
        for (double value : values) {
            printed.add(real(value));
        }
        return "[" + String.join(", ", printed) + "]";
    }

    private String optional(OptionalLong value) {
        return value.isPresent() ? Long.toString(value.getAsLong()) : "null";
    }

    private String optional(Optional<Boolean> value) {
        return value.map(Object::toString).orElse("null");
    }

    // ---- PNG and digest ----

    /** The image as a PNG by the default writer of {@code javax.imageio}, straight alpha, 8 bits per channel. */
    private byte[] png(byte[] rgba, int n) throws IOException {
        BufferedImage image = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int at = (y * n + x) * 4;
                image.setRGB(x, y, (rgba[at + 3] & 0xff) << 24 | (rgba[at] & 0xff) << 16 | (rgba[at + 1] & 0xff) << 8
                        | (rgba[at + 2] & 0xff));
            }
        }
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", bytes)) {
            throw new IOException("this JVM has no PNG writer");
        }
        return bytes.toByteArray();
    }

    /** SHA-256 over each file name, a zero byte and the file bytes, in sorted name order. */
    private String digest(Map<String, byte[]> files) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, byte[]> file : new TreeMap<>(files).entrySet()) {
                sha.update(file.getKey().getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
                sha.update(file.getValue());
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }
}
