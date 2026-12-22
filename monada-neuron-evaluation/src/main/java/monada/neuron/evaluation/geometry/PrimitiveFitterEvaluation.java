package monada.neuron.evaluation.geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import monada.neuron.evaluation.visual.FixtureGroup;
import monada.neuron.evaluation.visual.FixtureKind;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.evaluation.visual.ManifestRow;
import monada.neuron.visual.AbstainReason;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Circle;
import monada.neuron.visual.Composite;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.PrimitiveFitter;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;

/**
 * Scores the primitive fitter of issue #144 on the mask fixtures of {@code visual-fixtures/1} with the pass rules of
 * contract {@code visual-geometry/1} Sections 8.6 and 9.2, selects {@code τ_fit} and {@code τ_margin} on the
 * validation split, and judges gate V2 (H-G1 on validation).
 *
 * <p><b>Splits.</b> This class loads the train and validation splits by name and never the test split, which is
 * single use and belongs to issue #151 (Section 8.10). The fitter never sees a gold column: the mask pixels are its
 * only input, and the annotation of a composite case is built from the kinds of the gold decomposition, as the
 * contract's runner does (Section 4.9).
 *
 * <p><b>Selection rule</b> (fixed before it was run): every pair of the grid {@link #FIT_GRID} x
 * {@link #MARGIN_GRID} is applied to the permissive scores of the validation cases; the pairs with the most gated
 * passes remain; among them {@code τ_margin} is the lower median of their margins, then {@code τ_fit} the lower median
 * of the fits that remain at that margin. Choosing the middle of the passing region keeps the selected pair away from
 * the edges where one validation case flips.
 */
public final class PrimitiveFitterEvaluation {

    static final double[] FIT_GRID = {0.70, 0.75, 0.80, 0.85, 0.90, 0.95};
    static final double[] MARGIN_GRID = {0.01, 0.02, 0.03, 0.05, 0.08, 0.10};
    static final double PRIMITIVE_IOU = 0.98;
    static final double COMPOSITE_IOU = 0.95;
    static final double MEAN_BOUNDARY = 0.5;
    static final double HAUSDORFF = 1.5;
    static final double GATING_EXTENT = 8;
    static final double INVARIANCE_EXTENT = 24;

    private final GeometryMetrics metrics = new GeometryMetrics();

    /**
     * One fit to make: a mask fixture, unannotated or with the annotation of its gold decomposition.
     *
     * @param fixture the regenerated fixture
     * @param mask its pixels as a mask
     * @param annotation the annotation, for a composite case
     */
    public record FitCase(LoadedFixture fixture, BinaryMask mask, Optional<Annotation> annotation) {

        public String label() {
            return fixture.row().id() + "@" + fixture.row().size() + (annotation.isPresent() ? "+annotation" : "");
        }
    }

    /**
     * One case scored with {@link FitThresholds#PERMISSIVE}.
     *
     * @param fitCase the case
     * @param permissive every scored candidate, or the abstention decided before scoring
     * @param nanos wall clock of the fit, {@code System.nanoTime()}, one run
     */
    public record Scored(FitCase fitCase, FitResult permissive, long nanos) {
    }

    /**
     * One case judged with one threshold pair.
     *
     * @param scored the scored case
     * @param decided the result under the thresholds
     * @param gated whether the case counts for H-G1 (Section 9.2: rendered extent at least 8 px)
     * @param pass whether it meets its pass rule
     * @param outcome the top kind or abstain reason
     * @param iou the top hypothesis's IoU against the mask, {@code NaN} when abstaining
     * @param boundary the boundary distances of the top hypothesis, or {@code null} when abstaining
     * @param poseError the pose error when the fitted geometry equals the gold geometry, else {@code null}
     * @param fittedGeometry the fitted canonical geometry in the manifest grammar, or {@code NONE}
     * @param invariant H-G3: for a positive with extent at least 24 px, whether the fitted geometry equals gold
     *                  ({@code false} when it abstains); empty when the row does not apply
     */
    public record Judged(Scored scored, FitResult decided, boolean gated, boolean pass, String outcome, double iou,
                         GeometryMetrics.BoundaryDistances boundary, GeometryMetrics.PoseError poseError,
                         String fittedGeometry, Optional<Boolean> invariant) {
    }

    /** The mask cases of the given fixtures; {@code m-amb-09} and {@code m-amb-10} give two cases each. */
    public List<FitCase> cases(List<LoadedFixture> fixtures) {
        List<FitCase> cases = new ArrayList<>();
        for (LoadedFixture fixture : fixtures) {
            ManifestRow row = fixture.row();
            if (row.kind() != FixtureKind.MASK) {
                continue;
            }
            BinaryMask mask = mask(fixture);
            boolean composite = row.goldGeometry().startsWith("composite(");
            if (row.group() != FixtureGroup.COMPOSITE) {
                cases.add(new FitCase(fixture, mask, Optional.empty()));
            }
            if (composite) {
                cases.add(new FitCase(fixture, mask, Optional.of(annotation(row.goldGeometry()))));
            }
        }
        return cases;
    }

    /** Scores every case once with the permissive thresholds. */
    public List<Scored> score(List<FitCase> cases) {
        PrimitiveFitter permissive = new PrimitiveFitter(FitThresholds.PERMISSIVE);
        List<Scored> scored = new ArrayList<>(cases.size());
        for (FitCase fitCase : cases) {
            long start = System.nanoTime();
            Result<FitResult> result = fitCase.annotation().isPresent()
                    ? permissive.fit(fitCase.mask(), fitCase.annotation().get())
                    : permissive.fit(fitCase.mask());
            long nanos = System.nanoTime() - start;
            FitResult value = switch (result) {
                case Result.Ok<FitResult>(FitResult fit) -> fit;
                case Result.Rejected<FitResult> rejected -> throw new IllegalStateException(
                        fitCase.label() + " was rejected: " + rejected.rejection().reason());
            };
            scored.add(new Scored(fitCase, value, nanos));
        }
        return scored;
    }

    /** Judges every scored case with one threshold pair. */
    public List<Judged> judge(List<Scored> scored, FitThresholds thresholds) {
        PrimitiveFitter fitter = new PrimitiveFitter(thresholds);
        List<Judged> judged = new ArrayList<>(scored.size());
        for (Scored s : scored) {
            judged.add(judge(s, fitter.applyThresholds(s.permissive())));
        }
        return judged;
    }

    /** The number of gated cases that pass. */
    public int gatedPasses(List<Judged> judged) {
        int passes = 0;
        for (Judged j : judged) {
            if (j.gated() && j.pass()) {
                passes++;
            }
        }
        return passes;
    }

    /** Applies the selection rule of the class comment to validation scores. */
    public FitThresholds select(List<Scored> validation) {
        int best = -1;
        List<double[]> passing = new ArrayList<>();
        for (double fit : FIT_GRID) {
            for (double margin : MARGIN_GRID) {
                int passes = gatedPasses(judge(validation, new FitThresholds(fit, margin)));
                if (passes > best) {
                    best = passes;
                    passing.clear();
                }
                if (passes == best) {
                    passing.add(new double[] {fit, margin});
                }
            }
        }
        double margin = lowerMedian(passing.stream().mapToDouble(pair -> pair[1]).distinct().sorted().toArray());
        double fit = lowerMedian(passing.stream().filter(pair -> pair[1] == margin).mapToDouble(pair -> pair[0])
                .sorted().toArray());
        return new FitThresholds(fit, margin);
    }

    private double lowerMedian(double[] sorted) {
        return sorted[(sorted.length - 1) / 2];
    }

    private Judged judge(Scored scored, FitResult decided) {
        FitCase fitCase = scored.fitCase();
        ManifestRow row = fitCase.fixture().row();
        int n = row.size();
        boolean annotated = fitCase.annotation().isPresent();
        Set<String> accept = annotated ? Set.of("composite") : set(row.goldAccept());
        Set<String> abstain = annotated ? Set.of() : set(row.goldAbstain());
        boolean geometryRow = annotated || row.group() == FixtureGroup.POSITIVE;
        boolean gated = switch (row.group()) {
            case POSITIVE -> goldScale(row) * n >= GATING_EXTENT;
            default -> true;
        };

        String outcome;
        double iou = Double.NaN;
        GeometryMetrics.BoundaryDistances boundary = null;
        GeometryMetrics.PoseError poseError = null;
        String fitted = "NONE";
        // H-G3 applies to the pose, not to the outcome: an eligible positive that abstains has no fitted geometry,
        // so it fails the row instead of leaving it.
        boolean invariantApplies = !annotated && row.group() == FixtureGroup.POSITIVE
                && goldScale(row) * n >= INVARIANCE_EXTENT;
        Optional<Boolean> invariant = invariantApplies ? Optional.of(false) : Optional.empty();
        boolean pass;
        switch (decided) {
            case FitResult.Abstain(AbstainReason reason) -> {
                outcome = reason.name();
                pass = abstain.contains(reason.name());
            }
            case FitResult.Hypotheses hypotheses -> {
                ShapeHypothesis top = hypotheses.top();
                outcome = kind(top.geometry().primitive());
                fitted = print(top.geometry().primitive());
                BinaryMask render = switch (top.render(n)) {
                    case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
                    case Result.Rejected<BinaryMask> rejected -> throw new IllegalStateException(
                            fitCase.label() + " top hypothesis does not render: " + rejected.rejection().reason());
                };
                iou = metrics.iou(render, fitCase.mask());
                boundary = metrics.boundaryDistances(render, fitCase.mask());
                boolean kindOk = accept.contains(outcome);
                pass = kindOk && (!geometryRow || meetsGeometryRow(iou, boundary, annotated));
                if (fitted.equals(row.goldGeometry()) && !row.goldTransform().equals("NONE")) {
                    double[] centroid = centroid(top.geometry().primitive());
                    poseError = metrics.poseError(top.pose(), goldTransform(row), n, centroid[0], centroid[1],
                            period(top.geometry().primitive(), top.ordinal()));
                }
                if (invariantApplies) {
                    invariant = Optional.of(fitted.equals(row.goldGeometry()));
                }
            }
        }
        return new Judged(scored, decided, gated, pass, outcome, iou, boundary, poseError, fitted, invariant);
    }

    /**
     * The geometry rows of contract Section 9.2: IoU at least {@code 0.98} for a primitive or {@code 0.95} for an
     * annotated composite, mean symmetric boundary distance at most {@code 0.5} px and Hausdorff distance at most
     * {@code 1.5} px, every bound inclusive.
     */
    public boolean meetsGeometryRow(double iou, GeometryMetrics.BoundaryDistances boundary, boolean annotated) {
        double bar = annotated ? COMPOSITE_IOU : PRIMITIVE_IOU;
        return iou >= bar && boundary.mean() <= MEAN_BOUNDARY && boundary.hausdorff() <= HAUSDORFF;
    }

    /**
     * The false merges of contract Section 9.2 within the given judged cases of one split: unordered pairs of fixture
     * ids whose gold geometries are both not {@code NONE} and differ, and whose fitted canonical geometries are equal
     * at either size, comparing only renders of the same size. One pair counts once however many of its renders
     * agree; the agreeing renders are listed after it as evidence. Both sizes of one id never pair with each other.
     *
     * @return one entry per merged id pair, in first occurrence order
     */
    public List<String> falseMerges(List<Judged> judged) {
        Map<String, List<String>> pairs = new LinkedHashMap<>();
        for (int i = 0; i < judged.size(); i++) {
            for (int j = i + 1; j < judged.size(); j++) {
                ManifestRow a = judged.get(i).scored().fitCase().fixture().row();
                ManifestRow b = judged.get(j).scored().fitCase().fixture().row();
                if (a.id().equals(b.id()) || a.size() != b.size() || a.goldGeometry().equals("NONE")
                        || b.goldGeometry().equals("NONE") || a.goldGeometry().equals(b.goldGeometry())) {
                    continue;
                }
                String fa = judged.get(i).fittedGeometry();
                if (!fa.equals("NONE") && fa.equals(judged.get(j).fittedGeometry())) {
                    String pair = a.id().compareTo(b.id()) < 0 ? a.id() + " = " + b.id() : b.id() + " = " + a.id();
                    String renders = judged.get(i).scored().fitCase().label() + " = "
                            + judged.get(j).scored().fitCase().label();
                    pairs.computeIfAbsent(pair, key -> new ArrayList<>()).add(renders);
                }
            }
        }
        List<String> merges = new ArrayList<>(pairs.size());
        pairs.forEach((pair, renders) -> merges.add(pair + " (" + String.join(", ", renders) + ")"));
        return merges;
    }

    BinaryMask mask(LoadedFixture fixture) {
        int n = fixture.width();
        byte[] pixels = fixture.pixels();
        long[] words = new long[(n * fixture.height() + 63) >>> 6];
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] != 0) {
                words[i >>> 6] |= 1L << i;
            }
        }
        return switch (BinaryMask.of(n, fixture.height(), words)) {
            case Result.Ok<BinaryMask>(BinaryMask mask) -> mask;
            case Result.Rejected<BinaryMask> rejected ->
                    throw new IllegalStateException(fixture + " is not a mask: " + rejected.rejection().reason());
        };
    }

    /** The annotation of a gold composite: the kinds of its parts and holes, nothing else of the gold. */
    Annotation annotation(String goldComposite) {
        int parts = goldComposite.indexOf("parts=[");
        int holes = goldComposite.indexOf("],holes=[");
        return new Annotation(kinds(goldComposite.substring(parts + 7, holes)),
                kinds(goldComposite.substring(holes + 9, goldComposite.length() - 2)));
    }

    private List<PrimitiveKind> kinds(String list) {
        if (list.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(list.split(";"))
                .map(shape -> PrimitiveKind.valueOf(shape.substring(0, shape.indexOf('(')).toUpperCase(Locale.ROOT)))
                .toList();
    }

    private Set<String> set(String printed) {
        String inner = printed.substring(1, printed.length() - 1);
        return inner.isEmpty() ? Set.of() : new TreeSet<>(Arrays.asList(inner.split(",")));
    }

    private double goldScale(ManifestRow row) {
        return goldTransform(row).scale();
    }

    private Transform2D goldTransform(ManifestRow row) {
        String inner = row.goldTransform().substring("transform(".length(), row.goldTransform().length() - 1);
        String[] values = inner.split(",");
        return new Transform2D(Double.parseDouble(values[0]), Double.parseDouble(values[1]),
                Double.parseDouble(values[2]), Double.parseDouble(values[3]));
    }

    /** The canonical centroid minus {@code 0.5}: the vertex mean of a triangle, the center otherwise. */
    public double[] centroid(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle c -> new double[] {c.cx() - 0.5, c.cy() - 0.5};
            case Square s -> new double[] {s.cx() - 0.5, s.cy() - 0.5};
            case Triangle t -> new double[] {
                    (t.x1() + t.x2() + t.x3()) / 3 - 0.5, (t.y1() + t.y2() + t.y3()) / 3 - 0.5};
            case Composite _ -> new double[] {0, 0};
        };
    }

    public double period(ShapePrimitive primitive, int ordinal) {
        return switch (primitive) {
            case Circle _ -> 0;
            case Square _ -> Math.PI / 2;
            case Triangle _ -> ordinal == 2 ? 2 * Math.PI / 3 : 2 * Math.PI;
            case Composite _ -> 2 * Math.PI;
        };
    }

    String kind(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle _ -> "circle";
            case Square _ -> "square";
            case Triangle _ -> "triangle";
            case Composite _ -> "composite";
        };
    }

    /** A primitive in the manifest grammar of Section 8.3, so it compares with {@code gold_geometry} as text. */
    String print(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle c -> "circle(" + k(c.cx()) + "," + k(c.cy()) + "," + k(c.r()) + ")";
            case Square s -> "square(" + k(s.cx()) + "," + k(s.cy()) + "," + k(s.side()) + "," + k(s.rotation()) + ")";
            case Triangle t -> "triangle(" + k(t.x1()) + "," + k(t.y1()) + "," + k(t.x2()) + "," + k(t.y2()) + ","
                    + k(t.x3()) + "," + k(t.y3()) + ")";
            case Composite c -> "composite(parts=[" + String.join(";", c.parts().stream()
                    .map(this::print).toList()) + "],holes=[" + String.join(";",
                    c.holes().stream().map(this::print).toList()) + "])";
        };
    }

    private long k(double value) {
        return Math.round(value * 4096);
    }
}
