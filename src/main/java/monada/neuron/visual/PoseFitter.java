package monada.neuron.visual;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The pose search of the primitive fitter (issue #144): finds the similarity pose under which one catalogue
 * candidate best explains a region of a mask, for a caller supplied score.
 *
 * <p><b>Algorithm.</b> Seeds come from the region's foreground statistics, computed once in {@code O(N²)}: the pixel
 * count and centroid (scale from area, translation from centroid), the bounding box (scale from the larger box side,
 * which survives clipping on one side), and, for circles and squares, the deepest pixel of a chamfer distance
 * transform (the center of the largest inscribed disc, which survives overlap with other parts). The rotation is
 * scanned over the candidate's symmetry period in {@value #SCAN_STEP_DEGREES} degree steps; every (rotation, seed)
 * start is scored, and the {@value #REFINED_STARTS} best starts are refined by a {@link PatternSearch} over
 * translation, scale, rotation, and scale and rotation about each vertex of the shape, from steps of two pixels and
 * eight degrees down to {@code 1/64} pixel and {@code 0.0625} degree, with at most {@value #MAX_EVALUATIONS}
 * evaluations each.
 *
 * <p><b>Cost.</b> One evaluation tests the pixels of the posed unit square's box only, {@code O(w · h)} with
 * {@code w · h <= N²}; one fit is at most {@code (starts + 4 · 2000)} evaluations, so bounded by
 * {@code O(N²)} times a constant independent of the input. No allocation per pixel; one small placement object per
 * evaluation.
 *
 * <p><b>Determinism.</b> Fixed scan order, stable ties by start index, {@code StrictMath} trigonometry, no
 * randomness, single threaded.
 */
final class PoseFitter {

    static final int SCAN_STEP_DEGREES = 5;
    static final int REFINED_STARTS = 4;
    static final int MAX_EVALUATIONS = 2000;
    private static final double SCAN_STEP = Math.toRadians(SCAN_STEP_DEGREES);
    private static final double MAX_SCALE = 4;
    /** {@code λ} halves from {@code 1} down to this: two pixels become {@code 1/64} pixel, eight degrees 0.125. */
    private static final double MIN_LAMBDA = 1.0 / 128;
    private static final double[] CIRCLE_ANCHORS = {-0.5, 0, 0.5, 0, 0, -0.5, 0, 0.5};

    private final CenterRuleRasterizer rasterizer = new CenterRuleRasterizer();
    private final PatternSearch search = new PatternSearch();

    /** How well one placement explains the target; higher is better. */
    interface PlacementScore {

        double score(CenterRuleRasterizer.Placement placement);
    }

    /**
     * A pose as raw doubles inside the {@link Transform2D} bounds, with the score that chose it.
     *
     * @param point {@code {tx, ty, scale, rotation}}
     * @param value the score at that pose
     */
    record PoseValue(double[] point, double value) {
    }

    /**
     * The best pose of {@code candidate} on an {@code n x n} raster, seeded from {@code seed}.
     *
     * @param deepSeed whether to add the inscribed disc seed (circles and squares inside a union of parts)
     * @param minScale the smallest scale searched: {@link InstanceRasterizer#minimumScale} for a pose that is reported
     *                 (the two pixel rule of Section 4.3), {@code 0.5 / n} for a composite part, whose floor
     *                 applies to the whole composite instead
     */
    PoseValue fit(FitCandidate candidate, int n, MaskStatistics seed, boolean deepSeed, PlacementScore score,
                  double minScale) {
        List<PoseValue> starts = new ArrayList<>();
        double[] deep = deepSeed && candidate.kind() != PrimitiveKind.TRIANGLE ? seed.deepestPoint() : null;
        int turns = candidate.rotates() ? (int) Math.ceil(candidate.period() / SCAN_STEP - 1e-9) : 1;
        for (int k = 0; k < turns; k++) {
            double rotation = wrap(k * SCAN_STEP);
            for (double[] start : seeds(candidate, n, seed, deep, rotation)) {
                normalize(start, candidate, n, minScale);
                starts.add(new PoseValue(start, evaluate(candidate, start, score)));
            }
        }
        // Stable sort: equal values keep scan order, so ties go to the earlier start.
        List<PoseValue> ranked = new ArrayList<>(starts);
        ranked.sort(Comparator.comparingDouble(PoseValue::value).reversed());
        PoseValue best = null;
        PatternSearch.Directions directions = directions(List.of(candidate), n, 1);
        for (int i = 0; i < Math.min(REFINED_STARTS, ranked.size()); i++) {
            PatternSearch.Domain domain = point -> normalize(point, candidate, n, minScale);
            PatternSearch.Objective objective = point -> evaluate(candidate, point, score);
            PatternSearch.Outcome outcome = search.center(search.maximize(ranked.get(i).point(), directions,
                    MIN_LAMBDA, MAX_EVALUATIONS, objective, domain), directions, MIN_LAMBDA, objective, domain);
            if (best == null || outcome.value() > best.value()) {
                best = new PoseValue(outcome.point(), outcome.value());
            }
        }
        return best;
    }

    /** Refines several element poses together, for a composite; {@code points} holds four values per element. */
    PatternSearch.Outcome refineJointly(double[] points, List<FitCandidate> candidates, int n,
                                        PatternSearch.Objective objective, int maxEvaluations) {
        double[] slice = new double[4];
        PatternSearch.Domain domain = point -> {
            for (int e = 0; e < candidates.size(); e++) {
                System.arraycopy(point, 4 * e, slice, 0, 4);
                normalize(slice, candidates.get(e), n, 0.5 / n);
                System.arraycopy(slice, 0, point, 4 * e, 4);
            }
        };
        PatternSearch.Directions directions = withGlobalMoves(directions(candidates, n, 0.5), candidates.size(), n);
        return search.center(search.maximize(points, directions, MIN_LAMBDA, maxEvaluations, objective, domain),
                directions, MIN_LAMBDA, objective, domain);
    }

    /**
     * The search directions of one or more elements, four parameters each, at a base step of {@code factor} times
     * two pixels and eight degrees: translation in x and y, scale, rotation, and for every anchor of the shape (a
     * polygon corner, or the four extreme points of the circle) a scale about that anchor and a rotation about it,
     * which keep the anchor where it is. The compound moves let a shape grow away from an edge it already fits, as a
     * shape clipped by the frame or touching another part must.
     */
    private PatternSearch.Directions directions(List<FitCandidate> candidates, int n, double factor) {
        double unit = factor * 2.0 / n;
        double turn = factor * Math.toRadians(8);
        int[] offsets = new int[candidates.size() + 1];
        for (int e = 0; e < candidates.size(); e++) {
            offsets[e + 1] = offsets[e] + directionCount(candidates.get(e));
        }
        return new PatternSearch.Directions() {
            @Override
            public int count() {
                return offsets[candidates.size()];
            }

            @Override
            public void direction(double[] point, int index, double[] out) {
                Arrays.fill(out, 0);
                int e = 0;
                while (index >= offsets[e + 1]) {
                    e++;
                }
                FitCandidate candidate = candidates.get(e);
                int local = index - offsets[e];
                int base = 4 * e;
                if (local < 3) {
                    out[base + local] = unit;
                    return;
                }
                if (candidate.rotates() && local == 3) {
                    out[base + 3] = turn;
                    return;
                }
                local -= candidate.rotates() ? 4 : 3;
                double[] anchors = anchors(candidate);
                int anchor = candidate.rotates() ? local / 2 : local;
                boolean rotate = candidate.rotates() && local % 2 == 1;
                double ax = anchors[2 * anchor];
                double ay = anchors[2 * anchor + 1];
                double scale = point[base + 2];
                double rotation = point[base + 3];
                double cos = StrictMath.cos(rotation);
                double sin = StrictMath.sin(rotation);
                double px = ax * cos - ay * sin;
                double py = ax * sin + ay * cos;
                if (!rotate) {
                    out[base] = -px * unit;
                    out[base + 1] = -py * unit;
                    out[base + 2] = unit;
                } else {
                    double cos2 = StrictMath.cos(rotation + turn);
                    double sin2 = StrictMath.sin(rotation + turn);
                    out[base] = scale * (px - (ax * cos2 - ay * sin2));
                    out[base + 1] = scale * (py - (ax * sin2 + ay * cos2));
                    out[base + 3] = turn;
                }
            }
        };
    }

    /**
     * Adds three moves of the whole composite before the per element ones: translate every element in x, in y, and
     * scale every element about the mean of their centers. A composite that is off by one pixel as a whole improves
     * only when all its elements move together.
     */
    private PatternSearch.Directions withGlobalMoves(PatternSearch.Directions own, int elements, int n) {
        if (elements < 2) {
            return own;
        }
        double unit = 1.0 / n;
        return new PatternSearch.Directions() {
            @Override
            public int count() {
                return 3 + own.count();
            }

            @Override
            public void direction(double[] point, int index, double[] out) {
                if (index >= 3) {
                    own.direction(point, index - 3, out);
                    return;
                }
                Arrays.fill(out, 0);
                double meanX = 0;
                double meanY = 0;
                for (int e = 0; e < elements; e++) {
                    meanX += point[4 * e] / elements;
                    meanY += point[4 * e + 1] / elements;
                }
                for (int e = 0; e < elements; e++) {
                    switch (index) {
                        case 0 -> out[4 * e] = unit;
                        case 1 -> out[4 * e + 1] = unit;
                        default -> {
                            out[4 * e] = unit * (point[4 * e] - meanX);
                            out[4 * e + 1] = unit * (point[4 * e + 1] - meanY);
                            out[4 * e + 2] = unit * point[4 * e + 2];
                        }
                    }
                }
            }
        };
    }

    private int directionCount(FitCandidate candidate) {
        int anchors = anchors(candidate).length / 2;
        return candidate.rotates() ? 4 + 2 * anchors : 3 + anchors;
    }

    private double[] anchors(FitCandidate candidate) {
        return candidate.corners().length == 0 ? CIRCLE_ANCHORS : candidate.corners();
    }

    /**
     * The IoU of a placement against the target mask, over the placement's window only: pixels outside it are
     * background in the render, so they add nothing to the intersection or the render area.
     */
    PlacementScore iou(MaskStatistics target) {
        int n = target.n;
        boolean[] foreground = target.foreground;
        int count = target.count;
        return placement -> {
            int[] window = placement.window(n);
            int intersection = 0;
            int area = 0;
            if (window != null) {
                for (int y = window[2]; y <= window[3]; y++) {
                    for (int x = window[0]; x <= window[1]; x++) {
                        if (placement.covers(x, y, n)) {
                            area++;
                            if (foreground[y * n + x]) {
                                intersection++;
                            }
                        }
                    }
                }
            }
            int union = area + count - intersection;
            return union == 0 ? 1 : (double) intersection / union;
        };
    }

    /**
     * A placement's gain for the composite decomposition: the sum of per pixel weights over the raster pixels it
     * covers, minus {@code outsidePenalty} for every pixel center beyond the raster it covers, plus {@code bias} times
     * the distance of the centroid of the raster pixels it covers from {@code (anchorX, anchorY)}. Pixel centers
     * beyond the frame are tested with the same Section 4.4 rule, so a shape that lies inside the frame pays nothing,
     * and a part cannot explain a corner of the mask with a shape that lies mostly beyond it. The bias reads covered
     * pixels only, so it changes only when the covered set does; below one pixel weight, it only orders placements of
     * equal weight.
     */
    PlacementScore gain(double[] weights, int n, double outsidePenalty, double anchorX, double anchorY, double bias) {
        return placement -> {
            int[] window = placement.unclampedWindow(n);
            double sum = 0;
            int covered = 0;
            int outside = 0;
            long sumX = 0;
            long sumY = 0;
            for (int y = window[2]; y <= window[3]; y++) {
                for (int x = window[0]; x <= window[1]; x++) {
                    if (!placement.covers(x, y, n)) {
                        continue;
                    }
                    if (x < 0 || x >= n || y < 0 || y >= n) {
                        outside++;
                    } else {
                        sum += weights[y * n + x];
                        covered++;
                        sumX += x;
                        sumY += y;
                    }
                }
            }
            double value = sum - outsidePenalty * outside;
            if (covered > 0 && bias != 0) {
                double dx = ((double) sumX / covered + 0.5) / n - anchorX;
                double dy = ((double) sumY / covered + 0.5) / n - anchorY;
                value += bias * Math.sqrt(dx * dx + dy * dy);
            }
            return value;
        };
    }

    CenterRuleRasterizer.Placement place(FitCandidate candidate, double[] point) {
        return rasterizer.place(candidate.test(), point[0], point[1], point[2], point[3]);
    }

    private double evaluate(FitCandidate candidate, double[] point, PlacementScore score) {
        return score.score(place(candidate, point));
    }

    private List<double[]> seeds(FitCandidate candidate, int n, MaskStatistics seed, double[] deep, double rotation) {
        List<double[]> seeds = new ArrayList<>(3);
        double cos = StrictMath.cos(rotation);
        double sin = StrictMath.sin(rotation);
        // Area and centroid.
        double areaScale = Math.sqrt((double) seed.count / ((double) n * n) / candidate.area());
        double ox = areaScale * (candidate.centroidX() * cos - candidate.centroidY() * sin);
        double oy = areaScale * (candidate.centroidX() * sin + candidate.centroidY() * cos);
        seeds.add(new double[] {seed.centroidX - 0.5 - ox, seed.centroidY - 0.5 - oy, areaScale, rotation});
        // Bounding box: the larger ratio, so a side clipped by the frame does not shrink the shape. A box side on
        // the raster border may be clipped, so the posed box is aligned to the opposite side when only one side of
        // an axis touches the border, and centered otherwise.
        double[] box = candidate.rotatedBox(rotation);
        double boxScale = Math.max(seed.boxWidth() / (double) n / box[2], seed.boxHeight() / (double) n / box[3]);
        double left = seed.minX / (double) n;
        double right = (seed.maxX + 1) / (double) n;
        double top = seed.minY / (double) n;
        double bottom = (seed.maxY + 1) / (double) n;
        double halfWidth = boxScale * box[2] / 2;
        double halfHeight = boxScale * box[3] / 2;
        double centerX = aligned(left, right, seed.minX == 0, seed.maxX == n - 1, halfWidth);
        double centerY = aligned(top, bottom, seed.minY == 0, seed.maxY == n - 1, halfHeight);
        seeds.add(new double[] {centerX - 0.5 - boxScale * box[0], centerY - 0.5 - boxScale * box[1], boxScale,
                rotation});
        if (deep != null) {
            double radius = Math.max(deep[2] - 0.5 / n, 1.0 / n);
            seeds.add(new double[] {deep[0] - 0.5, deep[1] - 0.5, 2 * radius, rotation});
        }
        return seeds;
    }

    /** The box center on one axis: aligned to the side that does not touch the border, else centered. */
    private double aligned(double low, double high, boolean lowOnBorder, boolean highOnBorder, double half) {
        if (lowOnBorder && !highOnBorder) {
            return high - half;
        }
        if (highOnBorder && !lowOnBorder) {
            return low + half;
        }
        return (low + high) / 2;
    }

    /** Keeps a point inside the {@link Transform2D} bounds and the candidate's search domain. */
    void normalize(double[] point, FitCandidate candidate, int n, double minScale) {
        point[0] = clamp(point[0], Transform2D.MIN_TRANSLATION, Transform2D.MAX_TRANSLATION);
        point[1] = clamp(point[1], Transform2D.MIN_TRANSLATION, Transform2D.MAX_TRANSLATION);
        point[2] = clamp(point[2], minScale, MAX_SCALE);
        point[3] = candidate.rotates() ? wrap(point[3]) : 0;
    }

    private double clamp(double value, double min, double max) {
        return Double.isNaN(value) ? min : Math.max(min, Math.min(max, value));
    }

    /** Wraps an angle into {@code (-π, π]}. */
    double wrap(double angle) {
        double turn = 2 * Math.PI;
        double wrapped = angle - Math.floor(angle / turn) * turn;
        if (wrapped > Math.PI) {
            wrapped -= turn;
        }
        return wrapped <= -Math.PI ? Math.PI : wrapped + 0.0;
    }

    /**
     * The pose reported for a search point, with the rotation reduced to the candidate's symmetry period (contract
     * Section 4.7): circle {@code 0}, square {@code [0, π/2)}, the equilateral {@code T1} {@code [0, 2π/3)}, others
     * {@code (-π, π]}.
     *
     * <p>A pose turns the shape about the canonical center {@code c = (0.5, 0.5)}, but a shape repeats under a turn
     * about its own centroid {@code z}. Turning by {@code -k · period} therefore moves the translation by
     * {@code s · (R(θ) - R(θ')) (z - c)}, which places the same shape. The square's centroid is {@code c}, so it needs no
     * correction; {@code T1}'s centroid lies below {@code c}. {@code T1} is equilateral only to the grid, so the
     * reduced pose is re scored by the caller. When the corrected translation would leave {@code [-1, 2]}, no pose in
     * the period can be written as a {@link Transform2D}; the search pose itself is returned instead (rotation wrapped
     * to {@code (-π, π]}), which places the same shape, so the candidate is never dropped for its rotation.
     *
     * @return the pose; never null
     */
    Transform2D reported(double[] point, FitCandidate candidate) {
        double tx = point[0];
        double ty = point[1];
        double scale = point[2];
        double rotation = point[3];
        if (!candidate.rotates()) {
            return new Transform2D(tx, ty, scale, 0);
        }
        double period = candidate.period();
        if (period >= 2 * Math.PI) {
            return new Transform2D(tx, ty, scale, wrap(rotation));
        }
        double reduced = rotation - Math.floor(rotation / period) * period;
        if (!(reduced >= 0 && reduced < period)) {
            reduced = 0;
        }
        double zx = candidate.centroidX();
        double zy = candidate.centroidY();
        double cos = StrictMath.cos(rotation);
        double sin = StrictMath.sin(rotation);
        double cosReduced = StrictMath.cos(reduced);
        double sinReduced = StrictMath.sin(reduced);
        double x = tx + scale * ((zx * cos - zy * sin) - (zx * cosReduced - zy * sinReduced));
        double y = ty + scale * ((zx * sin + zy * cos) - (zx * sinReduced + zy * cosReduced));
        if (!(x >= Transform2D.MIN_TRANSLATION && x <= Transform2D.MAX_TRANSLATION
                && y >= Transform2D.MIN_TRANSLATION && y <= Transform2D.MAX_TRANSLATION)) {
            return new Transform2D(tx, ty, scale, wrap(rotation));
        }
        return new Transform2D(x, y, scale, reduced + 0.0);
    }
}
