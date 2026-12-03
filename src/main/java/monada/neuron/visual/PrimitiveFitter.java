package monada.neuron.visual;

import java.util.ArrayList;
import java.util.List;

/**
 * The deterministic CPU reference fitter of contract {@code visual-geometry/1} Section 4.9 (issue #144): explains a
 * square binary mask as one catalogue primitive, or, with an {@link Annotation}, as a {@link Composite} of exactly
 * the annotated parts and holes, each with a canonical {@link VisualGeometry} and a separate {@link Transform2D}
 * pose.
 *
 * <p><b>Fitting is not recognition.</b> A hypothesis says that a posed canonical shape covers the mask with a given
 * IoU. It never names what the mask depicts: kinds are geometry families, nothing is inferred from color, file
 * names or gold values, and a silhouette that resembles a duck is a composite of circles and a triangle, nothing
 * more. When the evidence does not single out one geometry, the fitter abstains with a typed reason instead of
 * guessing.
 *
 * <p><b>Decision order.</b> Malformed input throws {@link IllegalArgumentException}. An annotation over 16 parts or
 * 16 holes is {@link VisualRejectionReason#CAP_EXCEEDED} and a mask that is not square is
 * {@link VisualRejectionReason#SIZE_UNSUPPORTED}, both before any work. Then, in this order:
 * {@link AbstainReason#EMPTY}; {@link AbstainReason#TOO_SMALL} (box below two pixels in either side);
 * {@link AbstainReason#FULL} (foreground fraction {@code >= 0.999}); for an annotation without holes,
 * {@link AbstainReason#PART_COUNT_MISMATCH} when the mask has more 8 connected components than parts. Every
 * candidate is then scored: the circle, the square and the catalogue triangles {@code T1} to {@code T3}, each at its
 * best pose ({@link PoseFitter}). The score is the IoU at the mask's size of the canonical geometry rendered
 * analytically at that pose, with the arithmetic of Section 4.4. A candidate whose render would be under two pixels on
 * its smaller side is never proposed. Candidates below {@code τ_fit} are dropped: none left is
 * {@link AbstainReason#NO_PRIMITIVE_ABOVE_MARGIN}; two or more whose top two differ by less than {@code τ_margin} is
 * {@link AbstainReason#AMBIGUOUS}; otherwise the ranked list (score descending, ordinal ascending). An annotated fit
 * returns exactly one composite hypothesis (ordinal {@code 6}) or an abstention; fitted parts that the {@code 2^-12}
 * grid cannot hold as one composite of exactly the annotated counts (a part collapses, two parts snap to one
 * shape, or canonicalization rejects the composite) are
 * {@link AbstainReason#NO_PRIMITIVE_ABOVE_MARGIN}, never a partial composite.
 *
 * <p><b>Scope.</b> No free form triangle is proposed (ordinal {@code 5} stays unused), so a triangle that is not
 * similar to {@code T1}, {@code T2} or {@code T3} gets only the scores of those three. Anisotropic shapes (an
 * ellipse) are fitted as the nearest similarity and judged by their score.
 *
 * <p><b>Determinism and bounds.</b> Same mask, same annotation and same thresholds give the same result bit for
 * bit: fixed candidate and scan order, {@code StrictMath}, no randomness, single threaded. Work per fit is bounded by
 * a constant number of pose evaluations, each at most {@code O(N²)} with {@code N <= 64}; see {@link PoseFitter} and
 * {@link CompositeFitter}. Instances are immutable and safe to share.
 */
public final class PrimitiveFitter {

    /** Foreground fraction at or above which a mask is {@link AbstainReason#FULL}. */
    static final double FULL_FRACTION = 0.999;
    /** The smallest bounding box side, in pixels, that is fitted at all. */
    static final int MIN_BOX_SIDE = 2;
    static final int MAX_HYPOTHESES = 8;

    private final FitThresholds thresholds;
    private final PoseFitter poses = new PoseFitter();
    private final CompositeFitter composites = new CompositeFitter();
    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    /**
     * @param thresholds {@code τ_fit} and {@code τ_margin}; {@link FitThresholds#SELECTED} is the pair selected on
     *                   the validation split
     * @throws IllegalArgumentException when {@code thresholds} is null
     */
    public PrimitiveFitter(FitThresholds thresholds) {
        if (thresholds == null) {
            throw new IllegalArgumentException("thresholds must not be null");
        }
        this.thresholds = thresholds;
    }

    public FitThresholds thresholds() {
        return thresholds;
    }

    /**
     * Fits one catalogue primitive.
     *
     * @return the ranked hypotheses or an abstention, or {@link VisualRejectionReason#SIZE_UNSUPPORTED} for a mask
     *         that is not square
     * @throws IllegalArgumentException when {@code mask} is null
     */
    public Result<FitResult> fit(BinaryMask mask) {
        if (mask == null) {
            throw new IllegalArgumentException("mask must not be null");
        }
        if (mask.width() != mask.height()) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        MaskStatistics stats = MaskStatistics.of(mask);
        AbstainReason precluded = precluded(stats);
        if (precluded != null) {
            return new Result.Ok<>(new FitResult.Abstain(precluded));
        }
        int n = stats.n;
        List<ShapeHypothesis> scored = new ArrayList<>();
        for (FitCandidate candidate : FitCandidate.CATALOGUE) {
            PoseFitter.PoseValue pose = poses.fit(candidate, n, stats, false, poses.iou(stats),
                    InstanceRasterizer.minimumScale(candidate.geometry(), n));
            double[] p = pose.point();
            Transform2D transform = poses.reported(p, candidate);
            if (!InstanceRasterizer.rendersAtLeastTwoPixels(candidate.geometry(), transform, n)) {
                continue;
            }
            BinaryMask render = rasterizer.render(candidate.geometry().primitive(), transform, n);
            scored.add(new ShapeHypothesis(candidate.geometry(), transform, render.iou(mask), candidate.ordinal()));
        }
        return ranked(scored);
    }

    /**
     * Fits a composite of exactly the annotated parts and holes.
     *
     * @return one composite hypothesis (ordinal {@code 6}) or an abstention;
     *         {@link VisualRejectionReason#CAP_EXCEEDED} for more than 16 parts or 16 holes,
     *         {@link VisualRejectionReason#SIZE_UNSUPPORTED} for a mask that is not square
     * @throws IllegalArgumentException when {@code mask} or {@code annotation} is null
     */
    public Result<FitResult> fit(BinaryMask mask, Annotation annotation) {
        if (mask == null) {
            throw new IllegalArgumentException("mask must not be null");
        }
        if (annotation == null) {
            throw new IllegalArgumentException("annotation must not be null");
        }
        if (annotation.parts().size() > ShapeCanonicalizer.MAX_PARTS
                || annotation.holes().size() > ShapeCanonicalizer.MAX_HOLES) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.CAP_EXCEEDED));
        }
        if (mask.width() != mask.height()) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        MaskStatistics stats = MaskStatistics.of(mask);
        AbstainReason precluded = precluded(stats);
        if (precluded == null && annotation.holes().isEmpty()
                && stats.componentCount() > annotation.parts().size()) {
            precluded = AbstainReason.PART_COUNT_MISMATCH;
        }
        if (precluded != null) {
            return new Result.Ok<>(new FitResult.Abstain(precluded));
        }
        ShapeHypothesis hypothesis = composites.fit(mask, stats, annotation);
        return ranked(hypothesis == null ? List.of() : List.of(hypothesis));
    }

    /**
     * Applies this fitter's thresholds to a result scored with lower ones, typically with
     * {@link FitThresholds#PERMISSIVE}: an abstention is returned as it is, a list is filtered and checked for
     * ambiguity exactly as {@link #fit} does. For every mask, {@code fit(mask)} equals
     * {@code applyThresholds(permissive.fit(mask))}, so a threshold sweep scores each mask once.
     *
     * @throws IllegalArgumentException when {@code scored} is null
     */
    public FitResult applyThresholds(FitResult scored) {
        return switch (scored) {
            case null -> throw new IllegalArgumentException("scored must not be null");
            case FitResult.Abstain abstain -> abstain;
            case FitResult.Hypotheses hypotheses -> decide(hypotheses.ranked());
        };
    }

    private Result<FitResult> ranked(List<ShapeHypothesis> scored) {
        List<ShapeHypothesis> sorted = new ArrayList<>(scored);
        sorted.sort(FitResult.Hypotheses.RANKING);
        // De duplication by canonical geometry: the higher scoring entry stays (Section 4.9).
        List<ShapeHypothesis> distinct = new ArrayList<>(sorted.size());
        for (ShapeHypothesis hypothesis : sorted) {
            if (distinct.stream().noneMatch(kept -> kept.geometry().equals(hypothesis.geometry()))) {
                distinct.add(hypothesis);
            }
        }
        if (distinct.size() > MAX_HYPOTHESES) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.CAP_EXCEEDED));
        }
        return new Result.Ok<>(decide(distinct));
    }

    private FitResult decide(List<ShapeHypothesis> ranked) {
        List<ShapeHypothesis> kept = new ArrayList<>(ranked.size());
        for (ShapeHypothesis hypothesis : ranked) {
            if (hypothesis.score() >= thresholds.fit()) {
                kept.add(hypothesis);
            }
        }
        if (kept.isEmpty()) {
            return new FitResult.Abstain(AbstainReason.NO_PRIMITIVE_ABOVE_MARGIN);
        }
        if (kept.size() >= 2 && kept.get(0).score() - kept.get(1).score() < thresholds.margin()) {
            return new FitResult.Abstain(AbstainReason.AMBIGUOUS);
        }
        return new FitResult.Hypotheses(kept);
    }

    private AbstainReason precluded(MaskStatistics stats) {
        if (stats.isEmpty()) {
            return AbstainReason.EMPTY;
        }
        if (stats.boxWidth() < MIN_BOX_SIDE || stats.boxHeight() < MIN_BOX_SIDE) {
            return AbstainReason.TOO_SMALL;
        }
        if (stats.count >= FULL_FRACTION * stats.n * stats.n) {
            return AbstainReason.FULL;
        }
        return null;
    }
}
