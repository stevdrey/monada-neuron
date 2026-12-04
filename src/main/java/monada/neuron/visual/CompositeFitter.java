package monada.neuron.visual;

import java.util.ArrayList;
import java.util.List;

/**
 * The annotated composite fit of contract {@code visual-geometry/1} Section 4.9: given the kinds of the parts and
 * holes, place exactly those parts and holes so their composite explains the mask.
 *
 * <p><b>Algorithm.</b> Greedy placement, then joint refinement.
 * <ol>
 *   <li>Parts, one at a time: every remaining annotated kind is fitted to the pixels no placed part explains yet,
 *       maximizing {@code covered residual - α · covered background}; the best gain is placed. Without holes the
 *       target is the foreground and {@code α = 16}, so a part is close to inscribed in the silhouette and a larger
 *       part straddling two true parts loses. With holes the target is the foreground with enclosed background filled
 *       and {@code α = 0.25}, so the outer part may span a hole that touches its edge (a notch) or a corner (an L
 *       shape). Among placements of equal gain the one farther from the region's centroid wins (a bias below one
 *       pixel, for parts only): a part on a plateau, such as one of two touching squares, goes to one end of the
 *       union and leaves the rest to the remaining parts.</li>
 *   <li>Holes, one at a time, the same way, on the pixels the parts cover that are background, maximizing
 *       {@code covered hole pixels - 2 · covered foreground}.</li>
 *   <li>Every pose refined together by a {@link PatternSearch} on the IoU of the whole composite, bounded at
 *       {@value #JOINT_EVALUATIONS_PER_ELEMENT} evaluations per element.</li>
 *   <li>The parts and holes are snapped to the grid and canonicalized as one {@link Composite}; the hypothesis
 *       score is the IoU of that canonical geometry rendered at its pose, as for a primitive. When two parts or two
 *       holes snap to one shape the composite would hold fewer entries than annotated, and the fit is
 *       {@code null} (an abstention), never a composite of other counts.</li>
 * </ol>
 * A {@code TRIANGLE} entry is fitted as each catalogue triangle and the best kept. The fit is a decomposition the
 * host asked for, never an unsupervised segmentation: it never adds, drops or changes an annotated kind.
 *
 * <p><b>Cost.</b> Greedy: at most {@code (parts + holes) · 5} pose fits, each bounded as in {@link PoseFitter}.
 * Joint refinement: one evaluation is {@code O(N² · elements)}. With at most 16 parts and 16 holes every bound is a
 * constant; the fixtures use at most 3 parts and 1 hole.
 */
final class CompositeFitter {

    static final int JOINT_EVALUATIONS_PER_ELEMENT = 600;
    private static final double PART_PENALTY = 16;
    private static final double PART_PENALTY_WITH_HOLES = 0.25;
    private static final double HOLE_PENALTY = 2;
    /** Below one pixel of weight: orders equal gains toward the far end of the region, never outweighs a pixel. */
    private static final double END_BIAS = 0.25;

    private final PoseFitter poses = new PoseFitter();
    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();

    /** One placed part or hole: a catalogue candidate at a pose. */
    private record Element(FitCandidate candidate, double[] point) {
    }

    /**
     * Fits the annotation to the mask.
     *
     * @return the composite hypothesis, or {@code null} when the fitted parts do not form a composite the grid can
     *         hold (a part collapses, or canonicalization rejects it)
     */
    ShapeHypothesis fit(BinaryMask mask, MaskStatistics stats, Annotation annotation) {
        int n = stats.n;
        boolean withHoles = !annotation.holes().isEmpty();
        boolean[] target = withHoles ? stats.filled() : stats.foreground.clone();
        double penalty = withHoles ? PART_PENALTY_WITH_HOLES : PART_PENALTY;

        List<Element> parts = new ArrayList<>();
        boolean[] residual = target.clone();
        List<PrimitiveKind> remaining = sorted(annotation.parts());
        while (!remaining.isEmpty()) {
            double[] weights = new double[n * n];
            for (int i = 0; i < n * n; i++) {
                weights[i] = residual[i] ? 1 : target[i] ? 0 : -penalty;
            }
            Element best = placeBest(remaining, n, seedRegion(residual, target, n), weights, penalty, END_BIAS);
            parts.add(best);
            remaining.remove(best.candidate().kind());
            clearCovered(residual, best, n);
        }

        List<Element> holes = new ArrayList<>();
        boolean[] uncovered = new boolean[n * n];
        boolean[] partCover = cover(parts, n);
        for (int i = 0; i < n * n; i++) {
            uncovered[i] = partCover[i] && !stats.foreground[i];
        }
        remaining = sorted(annotation.holes());
        while (!remaining.isEmpty()) {
            double[] weights = new double[n * n];
            for (int i = 0; i < n * n; i++) {
                weights[i] = uncovered[i] ? 1 : stats.foreground[i] ? -HOLE_PENALTY : 0;
            }
            Element best = placeBest(remaining, n, seedRegion(uncovered, partCover, n), weights, 0, 0);
            holes.add(best);
            remaining.remove(best.candidate().kind());
            clearCovered(uncovered, best, n);
        }

        refine(parts, holes, stats);
        return hypothesis(mask, stats, parts, holes, n);
    }

    private List<PrimitiveKind> sorted(List<PrimitiveKind> kinds) {
        List<PrimitiveKind> sorted = new ArrayList<>(kinds);
        sorted.sort(null);
        return sorted;
    }

    /** The largest component of {@code region}, or of {@code fallback} once the region is used up. */
    private MaskStatistics seedRegion(boolean[] region, boolean[] fallback, int n) {
        MaskStatistics stats = new MaskStatistics(n, region.clone());
        if (stats.isEmpty()) {
            stats = new MaskStatistics(n, fallback.clone());
        }
        return stats.largestComponent();
    }

    /** The best gain over every remaining kind, in kind order; a tie keeps the earlier kind. */
    private Element placeBest(List<PrimitiveKind> remaining, int n, MaskStatistics seed, double[] weights,
                              double outsidePenalty, double bias) {
        Element best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        PrimitiveKind previous = null;
        for (PrimitiveKind kind : remaining) {
            if (kind == previous) {
                continue;
            }
            previous = kind;
            for (FitCandidate candidate : FitCandidate.CATALOGUE) {
                if (candidate.kind() != kind) {
                    continue;
                }
                PoseFitter.PlacementScore score = poses.gain(weights, n, outsidePenalty, seed.centroidX, seed.centroidY,
                        bias);
                PoseFitter.PoseValue pose = poses.fit(candidate, n, seed, true, score, 0.5 / n);
                if (pose.value() > bestValue) {
                    bestValue = pose.value();
                    best = new Element(candidate, pose.point());
                }
            }
        }
        return best;
    }

    private void clearCovered(boolean[] region, Element element, int n) {
        CenterRuleRasterizer.Placement placement = poses.place(element.candidate(), element.point());
        int[] window = placement.window(n);
        if (window == null) {
            return;
        }
        for (int y = window[2]; y <= window[3]; y++) {
            for (int x = window[0]; x <= window[1]; x++) {
                if (placement.covers(x, y, n)) {
                    region[y * n + x] = false;
                }
            }
        }
    }

    private boolean[] cover(List<Element> elements, int n) {
        boolean[] covered = new boolean[n * n];
        for (Element element : elements) {
            CenterRuleRasterizer.Placement placement = poses.place(element.candidate(), element.point());
            int[] window = placement.window(n);
            if (window == null) {
                continue;
            }
            for (int y = window[2]; y <= window[3]; y++) {
                for (int x = window[0]; x <= window[1]; x++) {
                    if (placement.covers(x, y, n)) {
                        covered[y * n + x] = true;
                    }
                }
            }
        }
        return covered;
    }

    private void refine(List<Element> parts, List<Element> holes, MaskStatistics stats) {
        int n = stats.n;
        List<FitCandidate> candidates = new ArrayList<>();
        double[] points = new double[4 * (parts.size() + holes.size())];
        int e = 0;
        for (List<Element> group : List.of(parts, holes)) {
            for (Element element : group) {
                candidates.add(element.candidate());
                System.arraycopy(element.point(), 0, points, 4 * e++, 4);
            }
        }
        int partCount = parts.size();
        CenterRuleRasterizer.Placement[] placements = new CenterRuleRasterizer.Placement[candidates.size()];
        double[] slice = new double[4];
        PatternSearch.Objective objective = point -> {
            for (int i = 0; i < placements.length; i++) {
                System.arraycopy(point, 4 * i, slice, 0, 4);
                placements[i] = poses.place(candidates.get(i), slice);
            }
            return compositeIou(placements, partCount, stats);
        };
        PatternSearch.Outcome outcome = poses.refineJointly(points, candidates, n, objective,
                JOINT_EVALUATIONS_PER_ELEMENT * candidates.size());
        e = 0;
        for (List<Element> group : List.of(parts, holes)) {
            for (int i = 0; i < group.size(); i++) {
                double[] point = new double[4];
                System.arraycopy(outcome.point(), 4 * e++, point, 0, 4);
                group.set(i, new Element(group.get(i).candidate(), point));
            }
        }
    }

    /** The IoU of parts minus holes against the mask, over the union of the parts' windows. */
    private double compositeIou(CenterRuleRasterizer.Placement[] placements, int partCount, MaskStatistics stats) {
        int n = stats.n;
        int minX = n;
        int maxX = -1;
        int minY = n;
        int maxY = -1;
        for (int i = 0; i < partCount; i++) {
            int[] window = placements[i].window(n);
            if (window != null) {
                minX = Math.min(minX, window[0]);
                maxX = Math.max(maxX, window[1]);
                minY = Math.min(minY, window[2]);
                maxY = Math.max(maxY, window[3]);
            }
        }
        int intersection = 0;
        int area = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                if (covers(placements, partCount, x, y, n)) {
                    area++;
                    if (stats.foreground[y * n + x]) {
                        intersection++;
                    }
                }
            }
        }
        int union = area + stats.count - intersection;
        return union == 0 ? 1 : (double) intersection / union;
    }

    private boolean covers(CenterRuleRasterizer.Placement[] placements, int partCount, int x, int y, int n) {
        boolean inPart = false;
        for (int i = 0; i < partCount && !inPart; i++) {
            inPart = placements[i].covers(x, y, n);
        }
        if (!inPart) {
            return false;
        }
        for (int i = partCount; i < placements.length; i++) {
            if (placements[i].covers(x, y, n)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Re fits the translation and scale of the canonical composite's pose by IoU, the parts held fixed. Snapping the
     * parts to the grid and canonicalizing them move every edge by up to half a grid step, which can push an edge
     * the search left a hair inside a pixel center to the other side of it; the pose is not grid bound, so moving it
     * restores the fit without changing the geometry. Bounded like any pose search, and below by the two pixel rule
     * (Section 4.3), so a polish never trades a valid pose for one a hair under the floor.
     */
    private Transform2D polished(Canonicalized canonicalized, MaskStatistics stats) {
        int n = stats.n;
        Transform2D start = canonicalized.pose();
        CenterRuleRasterizer.PointTest test = rasterizer.compile(canonicalized.geometry().primitive());
        PoseFitter.PlacementScore iou = poses.iou(stats);
        double unit = 1.0 / n;
        double minimumScale = InstanceRasterizer.minimumScale(canonicalized.geometry(), n);
        PatternSearch.Directions axes = new PatternSearch.Directions() {
            @Override
            public int count() {
                return 3;
            }

            @Override
            public void direction(double[] point, int index, double[] out) {
                out[0] = index == 0 ? unit : 0;
                out[1] = index == 1 ? unit : 0;
                out[2] = index == 2 ? unit : 0;
            }
        };
        PatternSearch.Outcome outcome = new PatternSearch().maximize(
                new double[] {start.tx(), start.ty(), start.scale()}, axes, 1.0 / 64, PoseFitter.MAX_EVALUATIONS,
                point -> iou.score(rasterizer.place(test, point[0], point[1], point[2], 0)),
                point -> {
                    point[0] = Math.max(Transform2D.MIN_TRANSLATION, Math.min(Transform2D.MAX_TRANSLATION, point[0]));
                    point[1] = Math.max(Transform2D.MIN_TRANSLATION, Math.min(Transform2D.MAX_TRANSLATION, point[1]));
                    point[2] = Math.max(minimumScale, point[2]);
                });
        double[] p = outcome.point();
        return new Transform2D(p[0], p[1], p[2], 0);
    }

    private ShapeHypothesis hypothesis(BinaryMask mask, MaskStatistics stats, List<Element> parts,
                                       List<Element> holes, int n) {
        List<ShapePrimitive> partShapes = placedAll(parts);
        List<ShapePrimitive> holeShapes = placedAll(holes);
        if (partShapes == null || holeShapes == null) {
            return null;
        }
        return composed(mask, stats, partShapes, holeShapes);
    }

    /**
     * The composite hypothesis of fitted, snapped parts and holes, or {@code null} when they do not form a composite
     * of exactly that many parts and holes that the grid can hold.
     */
    ShapeHypothesis composed(BinaryMask mask, MaskStatistics stats, List<ShapePrimitive> partShapes,
                             List<ShapePrimitive> holeShapes) {
        int n = stats.n;
        Composite composite = Composite.keepingEachShapeOnce(partShapes, holeShapes);
        return switch (VisualGeometry.canonicalize(composite)) {
            // Two fitted parts (or holes) that snap to one grid shape are kept once (Section 4.2), which would return
            // fewer parts than annotated. The annotation names exactly the parts and holes (Section 4.9), so that is
            // no fit of the annotation: abstain instead of returning a composite of other counts.
            case Result.Ok<Canonicalized>(Canonicalized canonicalized)
                    when !hasCounts(canonicalized, partShapes.size(), holeShapes.size()) -> null;
            case Result.Ok<Canonicalized>(Canonicalized canonicalized) -> {
                Transform2D pose = polished(canonicalized, stats);
                if (!InstanceRasterizer.rendersAtLeastTwoPixels(canonicalized.geometry(), pose, n)) {
                    yield null;
                }
                BinaryMask render = rasterizer.render(canonicalized.geometry().primitive(), pose, n);
                yield new ShapeHypothesis(canonicalized.geometry(), pose, render.iou(mask),
                        ShapeHypothesis.COMPOSITE_ORDINAL);
            }
            case Result.Rejected<Canonicalized> _ -> null;
        };
    }

    private boolean hasCounts(Canonicalized canonicalized, int parts, int holes) {
        Composite composite = (Composite) canonicalized.geometry().primitive();
        return composite.parts().size() == parts && composite.holes().size() == holes;
    }

    private List<ShapePrimitive> placedAll(List<Element> elements) {
        List<ShapePrimitive> shapes = new ArrayList<>(elements.size());
        for (Element element : elements) {
            double[] p = element.point();
            ShapePrimitive shape = element.candidate().placed(p[0], p[1], p[2], p[3]);
            if (shape == null) {
                return null;
            }
            shapes.add(shape);
        }
        return shapes;
    }
}
