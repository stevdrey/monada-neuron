package monada.neuron.evaluation.geometry;

import java.util.ArrayList;
import java.util.List;
import monada.neuron.evaluation.visual.FixtureKind;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;
import monada.neuron.visual.Result;
import monada.neuron.visual.SignedDistanceField;

/**
 * The contour and signed distance field evaluation of issue #145 on the mask fixtures of {@code visual-fixtures/1}:
 * hypothesis H-G2 of contract {@code visual-geometry/1} (contour and SDF views invert to the mask exactly and match the
 * brute force reference) and the mask versus contour versus SDF baselines.
 *
 * <p><b>Splits.</b> H-G2 is a lossless check: it selects nothing and scores no fitted parameter, so contract Section
 * 8.10 runs it on every split. The lossy baselines (Douglas Peucker polygon, 8 bit SDF) are measurements with fixed
 * parameters, not selections; they are still computed only for the train and validation splits, so nothing beyond the
 * lossless checks ever reads a test split fixture. A caller passes the fixtures; this class never loads the corpus
 * and takes each fixture's split from its manifest row.
 *
 * <p><b>Independence.</b> The SDF reference, the topology count and the polygon fill here are written from the
 * contract text and share no code with {@code monada.neuron.visual}: the reference is the brute force of Section 4.6
 * (every center against every segment, general point to segment projection), and the topology is a flood fill
 * (8 connected foreground, 4 connected background, a hole has no border pixel).
 */
public final class ContourEvaluation {

    /** Contract Section 9.2: SDF value versus the brute force reference, absolute, in pixels. */
    static final double SDF_TOLERANCE = 1e-9;

    /** Quantization step of the 8 bit SDF baseline: {@code 1 / 16} px, so the band {@code ±4} is {@code ±64}. */
    static final double QUANTUM = 1.0 / 16;

    private final GeometryMetrics metrics = new GeometryMetrics();
    private final PolygonBaseline polygons = new PolygonBaseline();

    /** A mask fixture and the split it came from. */
    public record MaskCase(LoadedFixture fixture, BinaryMask mask, FixtureSplit split) {

        public String label() {
            return fixture.row().id() + "@" + fixture.row().size();
        }

        boolean lossyBaselines() {
            return split != FixtureSplit.TEST;
        }
    }

    /**
     * Topology counts from an independent flood fill.
     *
     * @param components 8 connected foreground components
     * @param holes 4 connected background components with no border pixel
     */
    public record Topology(int components, int holes) {
    }

    /**
     * The lossless measurements of one mask (H-G2).
     *
     * @param topology the mask's topology by flood fill
     * @param outerRings the contour's outer rings
     * @param holeRings the contour's hole rings
     * @param vertices vertices over all rings
     * @param contourMismatches pixels where the re rasterized contour differs from the mask
     * @param upsampledMismatches at twice the size, pixels where the contour's raster and the SDF's sign differ from
     *                            the mask upsampled by two (a resolution check); {@code -1} above 32 px, where the
     *                            check is not run (a 64 px mask cannot double within 64) and counts as holding;
     *                            the report states how many masks ran it
     * @param signMismatches pixels where {@code sdf < 0} differs from the mask
     * @param maxReferenceError largest {@code |sdf - reference|} in pixels
     * @param zeroSamples SDF samples equal to {@code 0} (the contract says none)
     * @param maskBytes packed mask, one bit per pixel
     * @param contourBytes the contour in the polygon layout of Section 12, unsimplified
     * @param sdfBytes the field as doubles, {@code 8 · N²}
     */
    public record Lossless(Topology topology, int outerRings, int holeRings, int vertices, int contourMismatches,
                           int upsampledMismatches, int signMismatches, double maxReferenceError, int zeroSamples,
                           int maskBytes, int contourBytes, int sdfBytes) {

        /** H-G2 for this mask: exact inversion, topology preserved, SDF within tolerance of the reference. */
        public boolean holds() {
            return contourMismatches == 0 && upsampledMismatches <= 0 && signMismatches == 0 && zeroSamples == 0
                    && maxReferenceError <= SDF_TOLERANCE && outerRings == topology.components()
                    && holeRings == topology.holes();
        }
    }

    /**
     * The lossy baselines of one train or validation mask.
     *
     * @param polygon Douglas Peucker at {@code ε = 0.5 px} (Section 12), re rasterized
     * @param polygonIou IoU of the polygon raster against the mask
     * @param polygonBoundary boundary distances of the polygon raster against the mask
     * @param polygonTopology the polygon raster's topology; differs from the mask's on a topology violation
     * @param quantizedBytes the field quantized to one signed byte per sample
     * @param quantizedMaxError largest error of the dequantized field, pixels
     * @param quantizedSignMismatches pixels whose sign the quantization changed
     */
    public record Lossy(PolygonBaseline.Simplified polygon, double polygonIou,
                        GeometryMetrics.BoundaryDistances polygonBoundary, Topology polygonTopology,
                        int quantizedBytes, double quantizedMaxError, int quantizedSignMismatches) {
    }

    /**
     * One evaluated mask.
     *
     * @param maskCase the case
     * @param contour the traced contour
     * @param field the field at the mask's size
     * @param lossless the H-G2 measurements
     * @param lossy the baselines, or {@code null} for a test split mask
     * @param contourNanos wall clock of {@code Contour.of}, one run
     * @param rasterizeNanos wall clock of {@code rasterize}, one run
     * @param fieldNanos wall clock of {@code SignedDistanceField.of}, one run
     */
    public record Evaluated(MaskCase maskCase, Contour contour, SignedDistanceField field, Lossless lossless,
                            Lossy lossy, long contourNanos, long rasterizeNanos, long fieldNanos) {
    }

    /** The mask fixtures among {@code fixtures}, in order, each with the split of its manifest row. */
    public List<MaskCase> cases(List<LoadedFixture> fixtures) {
        List<MaskCase> cases = new ArrayList<>();
        for (LoadedFixture fixture : fixtures) {
            if (fixture.row().kind() == FixtureKind.MASK) {
                cases.add(new MaskCase(fixture, mask(fixture), fixture.row().split()));
            }
        }
        return cases;
    }

    /** Evaluates every case in order. */
    public List<Evaluated> evaluate(List<MaskCase> cases) {
        List<Evaluated> evaluated = new ArrayList<>(cases.size());
        for (MaskCase maskCase : cases) {
            evaluated.add(evaluate(maskCase));
        }
        return evaluated;
    }

    Evaluated evaluate(MaskCase maskCase) {
        BinaryMask mask = maskCase.mask();
        int n = mask.width();
        long start = System.nanoTime();
        Contour contour = ok(Contour.of(mask));
        long traced = System.nanoTime();
        BinaryMask filled = ok(contour.rasterize(n));
        long rasterized = System.nanoTime();
        SignedDistanceField field = ok(SignedDistanceField.of(contour, n));
        long sampled = System.nanoTime();

        int upsampled = -1;
        if (2 * n <= 64) {
            BinaryMask twice = upsample(mask);
            upsampled = mismatches(ok(contour.rasterize(2 * n)), twice)
                    + mismatches(ok(SignedDistanceField.of(contour, 2 * n)).mask(), twice);
        }
        double[] reference = reference(contour, mask);
        double[] samples = field.distances();
        double maxError = 0;
        int signMismatches = 0;
        int zeros = 0;
        for (int i = 0; i < samples.length; i++) {
            maxError = Math.max(maxError, Math.abs(samples[i] - reference[i]));
            if ((samples[i] < 0) != mask.get(i % n, i / n)) {
                signMismatches++;
            }
            if (samples[i] == 0) {
                zeros++;
            }
        }
        int vertices = contour.rings().stream().mapToInt(Contour.Ring::vertexCount).sum();
        Lossless lossless = new Lossless(topology(mask), contour.outerCount(), contour.holeCount(), vertices,
                mismatches(filled, mask), upsampled, signMismatches, maxError, zeros,
                polygons.directMaskBytes(mask), polygons.polygonBytes(contour), 8 * n * n);
        Lossy lossy = maskCase.lossyBaselines() ? lossy(contour, mask, samples) : null;
        return new Evaluated(maskCase, contour, field, lossless, lossy, traced - start, rasterized - traced,
                sampled - rasterized);
    }

    private Lossy lossy(Contour contour, BinaryMask mask, double[] samples) {
        PolygonBaseline.Simplified polygon = polygons.douglasPeucker(contour, mask.width());
        double maxError = 0;
        int signMismatches = 0;
        for (double sample : samples) {
            byte quantized = (byte) Math.round(sample / QUANTUM);
            double restored = quantized * QUANTUM;
            maxError = Math.max(maxError, Math.abs(restored - sample));
            if ((restored < 0) != (sample < 0) || restored == 0) {
                signMismatches++;
            }
        }
        return new Lossy(polygon, metrics.iou(polygon.mask(), mask), metrics.boundaryDistances(polygon.mask(), mask),
                topology(polygon.mask()), samples.length, maxError, signMismatches);
    }

    /**
     * Contract Section 4.6 brute force: every pixel center against every segment, in ring then segment order, with
     * the general point to segment projection; signed by the mask, clamped to the band.
     */
    double[] reference(Contour contour, BinaryMask mask) {
        int n = mask.width();
        double[] distances = new double[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double px = x + 0.5;
                double py = y + 0.5;
                double best = Double.POSITIVE_INFINITY;
                for (Contour.Ring ring : contour.rings()) {
                    int count = ring.vertexCount();
                    for (int i = 0; i < count; i++) {
                        int j = (i + 1) % count;
                        best = Math.min(best, segment(px, py, ring.x(i) * n, ring.y(i) * n, ring.x(j) * n,
                                ring.y(j) * n));
                    }
                }
                double clamped = Math.min(best, SignedDistanceField.BAND);
                distances[y * n + x] = mask.get(x, y) ? -clamped : clamped;
            }
        }
        return distances;
    }

    private double segment(double px, double py, double ax, double ay, double bx, double by) {
        double vx = bx - ax;
        double vy = by - ay;
        double t = Math.clamp(((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy), 0.0, 1.0);
        double dx = px - (ax + t * vx);
        double dy = py - (ay + t * vy);
        return StrictMath.sqrt(dx * dx + dy * dy);
    }

    /** Flood fill counts: 8 connected foreground components, 4 connected background components off the border. */
    public Topology topology(BinaryMask mask) {
        int w = mask.width();
        int h = mask.height();
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int components = 0;
        int holes = 0;
        for (int start = 0; start < w * h; start++) {
            if (seen[start]) {
                continue;
            }
            boolean foreground = mask.get(start % w, start / w);
            boolean border = false;
            int top = 0;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int pixel = stack[--top];
                int px = pixel % w;
                int py = pixel / w;
                border |= px == 0 || py == 0 || px == w - 1 || py == h - 1;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int x = px + dx;
                        int y = py + dy;
                        boolean diagonal = dx != 0 && dy != 0;
                        if ((diagonal && !foreground) || x < 0 || y < 0 || x >= w || y >= h || seen[y * w + x]
                                || mask.get(x, y) != foreground) {
                            continue;
                        }
                        seen[y * w + x] = true;
                        stack[top++] = y * w + x;
                    }
                }
            }
            if (foreground) {
                components++;
            } else if (!border) {
                holes++;
            }
        }
        return new Topology(components, holes);
    }

    private int mismatches(BinaryMask a, BinaryMask b) {
        int count = 0;
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                if (a.get(x, y) != b.get(x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    private BinaryMask upsample(BinaryMask mask) {
        int n = 2 * mask.width();
        long[] words = new long[(n * n + 63) >>> 6];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (mask.get(x / 2, y / 2)) {
                    int bit = y * n + x;
                    words[bit >>> 6] |= 1L << bit;
                }
            }
        }
        return ok(BinaryMask.of(n, n, words));
    }

    private BinaryMask mask(LoadedFixture fixture) {
        int n = fixture.width();
        byte[] pixels = fixture.pixels();
        long[] words = new long[(n * fixture.height() + 63) >>> 6];
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] != 0) {
                words[i >>> 6] |= 1L << i;
            }
        }
        return ok(BinaryMask.of(n, fixture.height(), words));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
