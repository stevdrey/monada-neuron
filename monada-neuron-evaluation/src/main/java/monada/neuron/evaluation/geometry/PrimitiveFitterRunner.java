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
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;

/**
 * Runs the primitive fitter evaluation of issue #144 and writes {@code report.md}, {@code digest.txt} and
 * {@code latency.md} under {@code --output-dir}. The first two are identical across runs (contract Section 9.2
 * determinism row); {@code latency.md} holds wall clock and is not. The report holds the threshold sweep and
 * selection on validation, the gate V2 verdict, per case tables for
 * validation (scored) and train (development evidence only), H-G3, false merges, pose error, the direct
 * mask and convex polygon baselines, and the report fields of contract Section 13.
 *
 * <p>Loads the train and validation splits only. The test split is single use and belongs to issue #151.
 *
 * <p>Exit status {@code 0} when gate V2 is go, {@code 1} when it is not, {@code 2} on a usage or I/O error.
 */
public final class PrimitiveFitterRunner {

    private static final String USAGE = "Usage: --output-dir <dir>";

    private final PrimitiveFitterEvaluation evaluation = new PrimitiveFitterEvaluation();
    private final PolygonBaseline polygons = new PolygonBaseline();

    public static void main(String[] args) {
        System.exit(new PrimitiveFitterRunner().execute(args, System.out, System.err));
    }

    int execute(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2 || !args[0].equals("--output-dir")) {
            err.println(USAGE);
            return 2;
        }
        Path outputDir = Path.of(args[1]);
        VisualFixtureCorpus corpus = VisualFixtureCorpus.open();
        List<PrimitiveFitterEvaluation.FitCase> validationCases = evaluation.cases(corpus.load(FixtureSplit.VALIDATION));
        List<PrimitiveFitterEvaluation.FitCase> trainCases = evaluation.cases(corpus.load(FixtureSplit.TRAIN));

        List<PrimitiveFitterEvaluation.Scored> validationCold = evaluation.score(validationCases);
        List<PrimitiveFitterEvaluation.Scored> trainScored = evaluation.score(trainCases);
        // A second scoring of validation: the determinism check, and warm wall clock timings.
        List<PrimitiveFitterEvaluation.Scored> validation = evaluation.score(validationCases);
        String digest = digest(validationCold);
        boolean deterministic = digest.equals(digest(validation));

        FitThresholds selected = evaluation.select(validation);
        List<PrimitiveFitterEvaluation.Judged> judgedValidation = evaluation.judge(validation, selected);
        List<PrimitiveFitterEvaluation.Judged> judgedTrain = evaluation.judge(trainScored, selected);
        int gated = (int) judgedValidation.stream().filter(PrimitiveFitterEvaluation.Judged::gated).count();
        int passes = evaluation.gatedPasses(judgedValidation);
        List<String> merges = evaluation.falseMerges(judgedValidation);
        boolean go = passes == gated && deterministic;

        List<String> lines = new ArrayList<>();
        header(lines, corpus, selected, digest, deterministic, go, passes, gated);
        sweep(lines, validation, gated);
        lines.add("## Validation split (scored for gate V2)");
        lines.add("");
        table(lines, judgedValidation);
        invariance(lines, judgedValidation, merges);
        poseErrors(lines, judgedValidation);
        lines.add("## Train split (development evidence; never scored for a gate)");
        lines.add("");
        lines.add("Gated train cases passing with the selected thresholds: " + evaluation.gatedPasses(judgedTrain)
                + " of " + judgedTrain.stream().filter(PrimitiveFitterEvaluation.Judged::gated).count() + ".");
        lines.add("");
        table(lines, judgedTrain);
        try {
            Files.createDirectories(outputDir);
            Files.writeString(outputDir.resolve("report.md"), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            Files.writeString(outputDir.resolve("digest.txt"), digest + "\n", StandardCharsets.UTF_8);
            // Wall clock differs between runs, so it lives apart from the files the determinism rule covers.
            List<String> timings = new ArrayList<>();
            latency(timings, validation, validationCold, trainScored);
            Files.writeString(outputDir.resolve("latency.md"), String.join("\n", timings) + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            err.println("cannot write the report: " + e.getMessage());
            return 2;
        }
        out.println("selected " + selected + "; validation gated passes " + passes + " of " + gated
                + "; deterministic " + deterministic + "; false merges " + merges.size() + "; V2 "
                + (go ? "GO" : "NO-GO") + "; digest " + digest);
        out.println("report written to " + outputDir.resolve("report.md"));
        return go ? 0 : 1;
    }

    private void header(List<String> lines, VisualFixtureCorpus corpus, FitThresholds selected, String digest,
                        boolean deterministic, boolean go, int passes, int gated) {
        Runtime runtime = Runtime.getRuntime();
        lines.add("# Primitive fitter evaluation (issue #144)");
        lines.add("");
        lines.add("| Field | Value |");
        lines.add("| :--- | :--- |");
        lines.add("| Contract version | `visual-geometry/1` |");
        lines.add("| Manifest version and sha256 | `" + corpus.manifest().version() + "`, `" + corpus.manifest().sha256()
                + "` |");
        lines.add("| Split key | `" + corpus.manifest().splitKey() + "`; splits loaded: validation, train; test not read |");
        lines.add("| Selected thresholds | `τ_fit = " + selected.fit() + "`, `τ_margin = " + selected.margin() + "` |");
        lines.add("| Gate V2 | " + (go ? "GO" : "NO-GO") + ": " + passes + " of " + gated
                + " gated validation cases pass; determinism " + (deterministic ? "exact" : "FAILED") + " |");
        lines.add("| Result digest (validation, permissive) | `" + digest + "` |");
        lines.add("| JDK | " + System.getProperty("java.vendor") + " " + Runtime.version() + " |");
        lines.add("| OS and architecture | " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + ", " + System.getProperty("os.arch") + " |");
        lines.add("| CPU model | " + cpuModel() + " |");
        lines.add("| Available processors | " + runtime.availableProcessors() + " (the fitter is single threaded) |");
        lines.add("| Max heap bytes | " + runtime.maxMemory() + " |");
        lines.add("| JVM input arguments | `" + String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments())
                + "` |");
        lines.add("");
    }

    private void sweep(List<String> lines, List<PrimitiveFitterEvaluation.Scored> validation, int gated) {
        lines.add("## Threshold sweep on validation (gated passes of " + gated + ")");
        lines.add("");
        StringBuilder head = new StringBuilder("| `τ_fit` \\ `τ_margin` |");
        StringBuilder rule = new StringBuilder("| :--- |");
        for (double margin : PrimitiveFitterEvaluation.MARGIN_GRID) {
            head.append(' ').append(margin).append(" |");
            rule.append(" ---: |");
        }
        lines.add(head.toString());
        lines.add(rule.toString());
        for (double fit : PrimitiveFitterEvaluation.FIT_GRID) {
            StringBuilder row = new StringBuilder("| " + fit + " |");
            for (double margin : PrimitiveFitterEvaluation.MARGIN_GRID) {
                row.append(' ').append(evaluation.gatedPasses(evaluation.judge(validation,
                        new FitThresholds(fit, margin)))).append(" |");
            }
            lines.add(row.toString());
        }
        lines.add("");
        lines.add("Gated validation cases that fail somewhere on the grid, with the pairs where they fail:");
        lines.add("");
        List<String> failures = new ArrayList<>();
        for (PrimitiveFitterEvaluation.Scored scored : validation) {
            List<String> pairs = new ArrayList<>();
            for (double fit : PrimitiveFitterEvaluation.FIT_GRID) {
                for (double margin : PrimitiveFitterEvaluation.MARGIN_GRID) {
                    PrimitiveFitterEvaluation.Judged judged = evaluation.judge(List.of(scored),
                            new FitThresholds(fit, margin)).getFirst();
                    if (judged.gated() && !judged.pass()) {
                        pairs.add("(" + fit + ", " + margin + ") " + judged.outcome());
                    }
                }
            }
            if (!pairs.isEmpty()) {
                failures.add("- `" + scored.fitCase().label() + "` (permissive: " + summary(scored.permissive())
                        + "): " + String.join("; ", pairs));
            }
        }
        lines.addAll(failures.isEmpty() ? List.of("- none") : failures);
        lines.add("");
    }

    private String summary(FitResult result) {
        return switch (result) {
            case FitResult.Abstain abstain -> abstain.reason().name();
            case FitResult.Hypotheses hypotheses -> String.join(" ", hypotheses.ranked().stream()
                    .map(h -> h.ordinal() + ":" + number(h.score(), 3)).toList());
        };
    }

    private void table(List<String> lines, List<PrimitiveFitterEvaluation.Judged> judged) {
        lines.add("| Case | Group | Gated | Outcome | IoU | Mean bnd px | Hausdorff px | H-G3 | Pose error (px, scale, deg) "
                + "| Pass | Convex hull IoU, bytes | Geometry bytes | Mask bytes |");
        lines.add("| :--- | :--- | :---: | :--- | ---: | ---: | ---: | :---: | :--- | :---: | :--- | ---: | ---: |");
        for (PrimitiveFitterEvaluation.Judged j : judged) {
            PrimitiveFitterEvaluation.FitCase c = j.scored().fitCase();
            PolygonBaseline.Polygon hull = polygons.convexHull(c.mask());
            String bytes = "-";
            if (j.decided() instanceof FitResult.Hypotheses hypotheses) {
                bytes = Integer.toString(geometryBytes(hypotheses.top().geometry().primitive()) + 36);
            }
            lines.add("| `" + c.label() + "` | " + c.fixture().row().group().printed() + " | "
                    + (j.gated() ? "yes" : "no") + " | " + j.outcome() + " | " + number(j.iou(), 4) + " | "
                    + (j.boundary() == null ? "-" : number(j.boundary().mean(), 3)) + " | "
                    + (j.boundary() == null ? "-" : number(j.boundary().hausdorff(), 3)) + " | "
                    + j.invariant().map(b -> b ? "equal" : "DIFFERS").orElse("-") + " | "
                    + (j.poseError() == null ? "-" : number(j.poseError().translationPixels(), 3) + ", "
                    + number(j.poseError().scaleRatio(), 4) + ", "
                    + number(Math.toDegrees(j.poseError().rotationError()), 3)) + " | "
                    + (j.pass() ? "pass" : "FAIL") + " | " + number(hull.iou(), 4) + ", " + hull.bytes() + " | "
                    + bytes + " | " + polygons.directMaskBytes(c.mask()) + " |");
        }
        lines.add("");
    }

    private void invariance(List<String> lines, List<PrimitiveFitterEvaluation.Judged> judged, List<String> merges) {
        long applicable = judged.stream().filter(j -> j.invariant().isPresent()).count();
        long equal = judged.stream().filter(j -> j.invariant().orElse(false)).count();
        lines.add("## H-G3 and false merges on validation (reported for V3, owned by #145 and #146)");
        lines.add("");
        lines.add("- Canonical invariance: " + equal + " of " + applicable
                + " positive cases with rendered extent of at least 24 px fit their gold canonical geometry exactly.");
        lines.add("- False merges within the validation mask ids: " + merges.size()
                + (merges.isEmpty() ? "." : ": " + String.join("; ", merges)));
        lines.add("");
    }

    private void poseErrors(List<String> lines, List<PrimitiveFitterEvaluation.Judged> judged) {
        double maxTranslation = 0;
        double maxScale = 0;
        double maxRotation = 0;
        int count = 0;
        for (PrimitiveFitterEvaluation.Judged j : judged) {
            if (j.poseError() != null) {
                count++;
                maxTranslation = Math.max(maxTranslation, j.poseError().translationPixels());
                maxScale = Math.max(maxScale, Math.abs(j.poseError().scaleRatio() - 1));
                maxRotation = Math.max(maxRotation, Math.toDegrees(j.poseError().rotationError()));
            }
        }
        lines.add("## Pose error on validation (report field, never a gate)");
        lines.add("");
        lines.add("Over the " + count + " cases whose fitted geometry equals the gold geometry: largest translation "
                + "error " + number(maxTranslation, 3) + " px, largest scale ratio error " + number(maxScale, 4)
                + ", largest rotation error " + number(maxRotation, 3) + " degrees (after reduction to the symmetry "
                + "period).");
        lines.add("");
    }

    private void latency(List<String> lines, List<PrimitiveFitterEvaluation.Scored> warm,
                         List<PrimitiveFitterEvaluation.Scored> cold, List<PrimitiveFitterEvaluation.Scored> train) {
        lines.add("## Latency (wall clock, one thread, `System.nanoTime()`; JMH figures are in the benchmark document)");
        lines.add("");
        lines.add("| Scoring | Size | Cases | Median ms | Max ms |");
        lines.add("| :--- | ---: | ---: | ---: | ---: |");
        for (int size : new int[] {32, 64}) {
            latencyRow(lines, "validation, first (cold JIT)", cold, size);
            latencyRow(lines, "validation, second (warm)", warm, size);
            latencyRow(lines, "train, after validation", train, size);
        }
        lines.add("");
    }

    private void latencyRow(List<String> lines, String label, List<PrimitiveFitterEvaluation.Scored> scored, int size) {
        long[] nanos = scored.stream().filter(s -> s.fitCase().fixture().row().size() == size)
                .mapToLong(PrimitiveFitterEvaluation.Scored::nanos).sorted().toArray();
        if (nanos.length == 0) {
            return;
        }
        lines.add("| " + label + " | " + size + " | " + nanos.length + " | "
                + number(nanos[(nanos.length - 1) / 2] / 1e6, 2) + " | " + number(nanos[nanos.length - 1] / 1e6, 2)
                + " |");
    }

    /** The fixed representation layouts of contract Section 12. */
    private int geometryBytes(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle _ -> 13;
            case Square _ -> 17;
            case Triangle _ -> 25;
            case Composite c -> 3 + c.parts().stream().mapToInt(this::geometryBytes).sum()
                    + c.holes().stream().mapToInt(this::geometryBytes).sum();
        };
    }

    /** SHA-256 over a canonical text of every permissive result, in case order. */
    private String digest(List<PrimitiveFitterEvaluation.Scored> scored) {
        StringBuilder text = new StringBuilder();
        for (PrimitiveFitterEvaluation.Scored s : scored) {
            text.append(s.fitCase().label()).append('|');
            switch (s.permissive()) {
                case FitResult.Abstain abstain -> text.append(abstain.reason().name());
                case FitResult.Hypotheses hypotheses -> {
                    for (ShapeHypothesis h : hypotheses.ranked()) {
                        Transform2D pose = h.pose();
                        text.append(h.ordinal()).append(':').append(Double.toHexString(h.score())).append(':')
                                .append(Double.toHexString(pose.tx())).append(',')
                                .append(Double.toHexString(pose.ty())).append(',')
                                .append(Double.toHexString(pose.scale())).append(',')
                                .append(Double.toHexString(pose.rotation())).append(':')
                                .append(h.geometry().primitive()).append(';');
                    }
                }
            }
            text.append('\n');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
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

    private String number(double value, int digits) {
        return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, "%." + digits + "f", value);
    }
}
