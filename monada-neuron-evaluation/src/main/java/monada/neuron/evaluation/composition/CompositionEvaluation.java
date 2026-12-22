// ABOUTME: Scores the compositor of issue #150 against the visual fixtures: gold layer replay, H-C1 and its controls.
// ABOUTME: Gives the composition runner its results; it reads validation for H-C1 and every split for lossless replay.
package monada.neuron.evaluation.composition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import monada.neuron.evaluation.geometry.GeometryMetrics;
import monada.neuron.evaluation.geometry.PrimitiveFitterEvaluation;
import monada.neuron.evaluation.visual.FixtureGroup;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.GoldLayer;
import monada.neuron.evaluation.visual.GoldShape;
import monada.neuron.evaluation.visual.GoldTransform;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.Appearance;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Circle;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Composite;
import monada.neuron.visual.Compositor;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.Flat;
import monada.neuron.visual.InstanceRasterizer;
import monada.neuron.visual.Layer;
import monada.neuron.visual.PrimitiveFitter;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.ShapePrimitive;
import monada.neuron.visual.Square;
import monada.neuron.visual.SrgbCodec;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;
import monada.neuron.visual.VisualGeometry;

/**
 * The evidence of spec 0017 for gate V5 of contract {@code visual-geometry/1}, without the JMH rows.
 *
 * <p><b>Gold layer replay</b> (AC-12, AC-16; every split, a lossless check of Section 8.10): each shape render id is
 * composed from its gold layers. Each layer's {@link InstanceRasterizer} render must equal that layer's gold coverage,
 * and the composed bytes must match the stored fixture bytes. No fitter runs here and nothing is selected.
 *
 * <p><b>H-C1 on validation</b> (AC-14), mirroring Section 11.3 as the maintainer approved on 2026-12-12: (a) reuse,
 * eight instances by reference on the fitted geometry of each composite id, scored against the gold render at the
 * same absolute pose; (b) one compositor call against {@link DirectMaskFill}; (c) color, the fitted layers of the
 * shape render ids against the stored pixels on the agreeing pixels. The fitter sees mask pixels and the kinds of an
 * annotation, never a gold shape or pose. The test split is not scored, and no threshold or parameter is chosen.
 *
 * <p><b>Controls</b> (AC-21): three deliberately broken inputs go through the same check methods and must fail them.
 *
 * <p><b>Order.</b> Every fit runs before any allocation is measured, so the allocation rows show a JVM in which the
 * fitter has already run, the profile in which trigonometry scratch was first seen (ADR 0054).
 */
public final class CompositionEvaluation {

    /**
     * The eight non circle poses of contract Section 8.4 as the exact doubles the manifest prints. A test pins them to
     * the poses of the fixture catalogue.
     */
    public static final List<GoldTransform> POSES = List.of(
            new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x0.0p0),
            new GoldTransform(0x1.999999999999ap-3, -0x1.999999999999ap-4, 0x1.8p-1, 0x0.0p0),
            new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-2, 0x0.0p0),
            new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-3, 0x0.0p0),
            new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x1.0c152382d7365p-1),
            new GoldTransform(0x0.0p0, 0x0.0p0, 0x1.8p-1, 0x1.921fb54442d18p-1),
            new GoldTransform(0x1.999999999999ap-4, 0x1.999999999999ap-4, 0x1.8p-2, 0x1.0c152382d7365p-2),
            new GoldTransform(0x1.999999999999ap-2, 0x0.0p0, 0x1.8p-1, 0x0.0p0));

    /** Contract Section 9.2: a render gates only when its rendered extent, {@code scale * n}, is at least 8 px. */
    static final double GATING_EXTENT = 8;

    /** Contract Section 9.2: the output planes plus 1 KiB per call. */
    static final long BUDGET_SLACK_BYTES = 1024;

    static final int WARM_UP_CALLS = 40;
    static final int[] SIZES = {32, 64};
    static final String CONTROL_ID = "m-cmp-23";
    private static final int SUPERSAMPLE = 8;
    private static final int CHANNELS = 4;

    private final VisualFixtureCorpus corpus;
    private final GoldLayerConverter converter = new GoldLayerConverter();
    private final CompositionWorkloads workloads = new CompositionWorkloads();
    private final GeometryMetrics metrics = new GeometryMetrics();
    private final PrimitiveFitterEvaluation fitterEvaluation = new PrimitiveFitterEvaluation();
    private final PrimitiveFitter fitter = new PrimitiveFitter(FitThresholds.SELECTED);
    private final InstanceRasterizer rasterizer = new InstanceRasterizer();
    private final Compositor compositor = new Compositor();
    private final DirectMaskFill reference = new DirectMaskFill();
    private final AllocationMeter meter = new AllocationMeter();

    /** Keeps the last measured image reachable, so the JIT cannot remove the render it came from. */
    private Result<RgbaImage> held;

    public CompositionEvaluation(VisualFixtureCorpus corpus) {
        this.corpus = corpus;
    }

    /**
     * One shape render id at one size, composed from its gold layers (AC-12, AC-16).
     *
     * @param fills {@code flat} when every layer is flat with alpha {@code 1}, {@code textured} when a layer has a
     *              texture, else {@code blended}
     * @param coverageExact whether every layer's instance render equals its gold coverage (IoU {@code 1.0})
     * @param maxByteError the largest byte difference to the stored pixels, over all four channels
     * @param tolerance {@code 0} for {@code flat}, else {@code 1}
     * @param sharedBytes representation bytes with each distinct geometry counted once (Section 12)
     * @param copyBytes the same with the geometry counted once per fitted layer, this spec's own comparison
     * @param errorAll mean absolute error per channel against the 8x8 supersampled render, over all pixels
     * @param errorEdge the same over edge pixels only; {@code NaN} when there is none
     * @param rgba the composed image as 8 bit sRGB bytes
     */
    public record Replay(String id, int size, String fills, int layers, boolean coverageExact, int maxByteError,
                         int tolerance, int sharedBytes, int copyBytes, long pngBytes,
                         OptionalLong webpLosslessBytes, OptionalLong webpQ75Bytes, double[] errorAll,
                         double[] errorEdge, int edgePixels, byte[] rgba) {

        public boolean pass() {
            return coverageExact && maxByteError <= tolerance;
        }
    }

    /**
     * One instance of the reuse oracle at one size.
     *
     * @param accepted whether {@link InstanceRasterizer} rendered it (the two pixel rule of Section 4.3)
     * @param gated accepted and at least 8 px of rendered extent
     * @param pass whether it meets the composite row of Section 9.2; {@code false} when not accepted
     */
    public record PoseScore(int pose, int size, boolean accepted, boolean gated, double iou, double meanBoundary,
                            double hausdorff, boolean pass) {
    }

    /**
     * One compositor call over the accepted instances of an id at one size, against direct mask filling.
     *
     * @param withinBudget whether the call stayed inside the planes plus 1 KiB; empty when the JVM has no counter
     */
    public record OneCall(int size, int layers, boolean sameBytes, Optional<Boolean> withinBudget) {
    }

    /**
     * H-C1 (a) and (b) for one composite id.
     *
     * @param fit {@code composite} when the annotated fit gave a geometry, else the abstain or rejection reason
     * @param oneGeometry whether the eight instances hold the same geometry object
     */
    public record ReuseId(String id, String fit, boolean oneGeometry, List<PoseScore> poses, List<OneCall> calls) {

        public int attempted() {
            return poses.size();
        }

        public int accepted() {
            return (int) poses.stream().filter(PoseScore::accepted).count();
        }

        public int gated() {
            return (int) poses.stream().filter(PoseScore::gated).count();
        }

        /** An id fails when the fit gave no geometry, no instance is gated, or a gated instance misses. */
        public boolean pass() {
            return oneGeometry && gated() > 0 && poses.stream().allMatch(p -> !p.gated() || p.pass())
                    && calls.stream().allMatch(OneCall::sameBytes);
        }
    }

    /**
     * One layer of a shape render id in H-C1 (c).
     *
     * @param role {@code background} (stored, never fitted) or {@code fitted}
     * @param outcome the fitted kind, or the abstain or rejection reason
     * @param pass whether the layer lets its id pass: an ungated layer always does
     * @param poseError translation in px, scale ratio and rotation in degrees, or why it is not comparable
     */
    public record FittedLayer(int index, String role, boolean gated, String outcome, double iou, double meanBoundary,
                              double hausdorff, boolean pass, String poseError) {
    }

    /**
     * H-C1 (c) for one shape render id at one size.
     *
     * @param agreeing the pixels where every fitted layer's render agrees with its gold coverage
     * @param maxAgreeingError the largest byte difference to the stored pixels on the agreeing pixels
     * @param colorGated {@code false} for an id with a texture layer, whose color is reported and not gated
     * @param psnr over {@code R}, {@code G}, {@code B} of every pixel; {@code 100} marks a zero error
     */
    public record ColorRow(String id, int size, List<FittedLayer> layers, int agreeing, int pixels,
                           int maxAgreeingError, int tolerance, boolean colorGated, double psnr, int alphaMaxError,
                           String note) {

        public boolean pass() {
            return note.isEmpty() && layers.stream().allMatch(FittedLayer::pass)
                    && (!colorGated || maxAgreeingError <= tolerance);
        }
    }

    /** A negative control: {@code detected} is true when the broken input failed its check, as it must. */
    public record Control(String name, String check, boolean detected, String note) {
    }

    /** An allocation check of one workload against the planes plus 1 KiB; empty when it could not be measured. */
    public record Allocation(String workload, int size, Optional<Boolean> withinBudget) {
    }

    /** Everything one run produced. */
    public record Outcome(List<Replay> replays, List<ReuseId> reuse, List<ColorRow> color, List<Control> controls,
                          List<Allocation> allocations) {

        public boolean replayHolds() {
            return replays.stream().allMatch(Replay::pass);
        }

        /** H-C1 on validation, the part this runner can judge: reuse, one call, color and the allocation checks. */
        public boolean hypothesisHolds() {
            return !reuse.isEmpty() && reuse.stream().allMatch(ReuseId::pass) && !color.isEmpty()
                    && color.stream().allMatch(ColorRow::pass) && allocationHolds();
        }

        /**
         * The verdict over all allocation checks: {@code false} when one is over the budget, {@code true} when every
         * one was measured inside it, and empty when none is over but one, or all, could not be measured.
         */
        public Optional<Boolean> allocationVerdict() {
            if (allocations.stream().anyMatch(a -> a.withinBudget().equals(Optional.of(false)))) {
                return Optional.of(false);
            }
            boolean measured = !allocations.isEmpty()
                    && allocations.stream().allMatch(a -> a.withinBudget().isPresent());
            return measured ? Optional.of(true) : Optional.empty();
        }

        /** Every allocation check was measured and is inside the budget. An unmeasured check does not hold. */
        public boolean allocationHolds() {
            return allocationVerdict().equals(Optional.of(true));
        }

        public boolean controlsDetected() {
            return !controls.isEmpty() && controls.stream().allMatch(Control::detected);
        }

        public boolean holds() {
            return replayHolds() && hypothesisHolds() && controlsDetected();
        }
    }

    /** Runs everything, fits first. */
    public Outcome run() {
        List<LoadedFixture> validation = corpus.load(FixtureSplit.VALIDATION);
        List<PrimitiveFitterEvaluation.FitCase> cases = compositeCases(validation);

        Map<String, FitOutcome> fits = new LinkedHashMap<>();
        for (PrimitiveFitterEvaluation.FitCase fitCase : cases) {
            fits.put(fitCase.fixture().row().id(), fit(fitCase.mask(), fitCase.annotation()));
        }
        List<ColorRow> color = new ArrayList<>();
        for (LoadedFixture fixture : validation) {
            if (fixture.row().group() == FixtureGroup.SHAPE_RENDER) {
                color.add(color(fixture, validation));
            }
        }
        List<Control> controls = controls(cases, validation);

        // Every fit is done. From here on the allocation counter is read.
        List<Allocation> allocations = new ArrayList<>();
        List<ReuseId> reuse = new ArrayList<>();
        for (PrimitiveFitterEvaluation.FitCase fitCase : cases) {
            String id = fitCase.fixture().row().id();
            reuse.add(reuse(id, fits.get(id), corpus.goldShape(fitCase.fixture()), allocations));
        }
        allocations.add(allocation("256 layers, flat, unrotated", 64,
                workloads.layers(256, CompositionWorkloads.FillKind.FLAT, false)));
        allocations.add(allocation("256 layers, flat, rotated", 64,
                workloads.layers(256, CompositionWorkloads.FillKind.FLAT, true)));

        return new Outcome(replay(corpus.loadEverySplitForLosslessChecks()), List.copyOf(reuse), List.copyOf(color),
                controls, List.copyOf(allocations));
    }

    /** The annotated 64x64 case of every composite id among the fixtures, in id order. */
    List<PrimitiveFitterEvaluation.FitCase> compositeCases(List<LoadedFixture> fixtures) {
        return fitterEvaluation.cases(fixtures).stream()
                .filter(c -> c.fixture().row().group() == FixtureGroup.COMPOSITE && c.annotation().isPresent()
                        && c.fixture().row().size() == 64)
                .toList();
    }

    // ---- Gold layer replay (AC-12, AC-16) ----

    /** Composes every shape render id among {@code fixtures} from its gold layers. */
    public List<Replay> replay(List<LoadedFixture> fixtures) {
        GoldLayerConverter.Textures textures = textures(fixtures);
        List<Replay> replays = new ArrayList<>();
        for (LoadedFixture fixture : fixtures) {
            if (fixture.row().group() != FixtureGroup.SHAPE_RENDER) {
                continue;
            }
            int n = fixture.row().size();
            List<GoldLayer> gold = corpus.goldLayers(fixture);
            List<Layer> layers = converter.layers(gold, n, textures);
            boolean coverageExact = true;
            for (int i = 0; i < gold.size(); i++) {
                BinaryMask goldMask = goldMask(gold.get(i).geometry(), gold.get(i).transform(), n);
                Optional<BinaryMask> rendered = render(layers.get(i).instance(), n);
                coverageExact &= rendered.isPresent() && metrics.iou(rendered.get(), goldMask) == 1.0;
            }
            byte[] composed = composed(layers, n);
            byte[] stored = fixture.pixels();
            int maxError = 0;
            for (int i = 0; i < stored.length; i++) {
                maxError = Math.max(maxError, Math.abs((composed[i] & 0xff) - (stored[i] & 0xff)));
            }
            String fills = fills(gold);
            double[][] aliasing = aliasing(gold, layers, n, composed);
            replays.add(new Replay(fixture.row().id(), n, fills, gold.size(), coverageExact, maxError,
                    fills.equals("flat") ? 0 : 1, representationBytes(gold, layers, false),
                    representationBytes(gold, layers, true), fixture.row().pngBytes(),
                    fixture.row().webpLosslessBytes(), fixture.row().webpQ75Bytes(), aliasing[0], aliasing[1],
                    (int) aliasing[2][0], composed));
        }
        return List.copyOf(replays);
    }

    private String fills(List<GoldLayer> gold) {
        if (gold.stream().anyMatch(layer -> layer.fill() instanceof GoldLayer.Texture)) {
            return "textured";
        }
        return gold.stream().allMatch(layer -> layer.alpha() == 1) ? "flat" : "blended";
    }

    /**
     * The fixed layouts of contract Section 12: a fitted layer is {@code 1 + 36 + fill + 8}, a background layer
     * stores no instance and no geometry ({@code 1 + 3 + 8}), a flat fill is {@code 3}, a fixture texture is already
     * stored, so {@code 4}. Each distinct geometry is counted once, or once per fitted layer when
     * {@code copyPerLayer} is set.
     */
    int representationBytes(List<GoldLayer> gold, List<Layer> layers, boolean copyPerLayer) {
        int bytes = 0;
        Set<VisualGeometry> distinct = new LinkedHashSet<>();
        for (int i = 0; i < gold.size(); i++) {
            GoldLayer layer = gold.get(i);
            if (layer.background()) {
                bytes += 1 + 3 + 8;
                continue;
            }
            bytes += 1 + 36 + (layer.fill() instanceof GoldLayer.Flat ? 3 : 4) + 8;
            VisualGeometry geometry = layers.get(i).instance().geometry();
            if (copyPerLayer) {
                bytes += geometryBytes(geometry.primitive());
            } else {
                distinct.add(geometry);
            }
        }
        for (VisualGeometry geometry : distinct) {
            bytes += geometryBytes(geometry.primitive());
        }
        return bytes;
    }

    private int geometryBytes(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle _ -> 13;
            case Square _ -> 17;
            case Triangle _ -> 25;
            case Composite c -> 3 + c.parts().stream().mapToInt(this::geometryBytes).sum()
                    + c.holes().stream().mapToInt(this::geometryBytes).sum();
        };
    }

    /**
     * The aliasing of the binary center rule: the composed bytes against the same blend taken at the 64 sub positions
     * {@code (x + (i + 0.5) / 8, y + (j + 0.5) / 8)} of each pixel and averaged in premultiplied linear light.
     * Coverage comes from the gold renderer at {@code 8 * n}, whose pixel centers are those sub positions, so no
     * third copy of the Section 4.4 arithmetic is written here. An edge pixel is one whose sub samples do not all
     * agree on which layers cover them.
     *
     * @return {@code {error over all pixels per channel, error over edge pixels per channel, {edge pixel count}}}
     */
    private double[][] aliasing(List<GoldLayer> gold, List<Layer> layers, int n, byte[] composed) {
        int m = SUPERSAMPLE * n;
        int count = gold.size();
        byte[][] cover = new byte[count][];
        double[][] flat = new double[count][];
        for (int k = 0; k < count; k++) {
            cover[k] = corpus.goldCoverage(gold.get(k).geometry(), gold.get(k).transform(), m);
            if (layers.get(k).appearance().fill() instanceof Flat color) {
                flat[k] = new double[] {SrgbCodec.toLinear(color.r()), SrgbCodec.toLinear(color.g()),
                        SrgbCodec.toLinear(color.b())};
            }
        }
        double[] all = new double[CHANNELS];
        double[] edge = new double[CHANNELS];
        int edgePixels = 0;
        double[] source = new double[CHANNELS];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double sumR = 0;
                double sumG = 0;
                double sumB = 0;
                double sumA = 0;
                long first = 0;
                boolean isEdge = false;
                for (int j = 0; j < SUPERSAMPLE; j++) {
                    for (int i = 0; i < SUPERSAMPLE; i++) {
                        int at = (SUPERSAMPLE * y + j) * m + SUPERSAMPLE * x + i;
                        double r = 0;
                        double g = 0;
                        double b = 0;
                        double a = 0;
                        long covering = 0;
                        for (int k = 0; k < count; k++) {
                            if (cover[k][at] == 0) {
                                continue;
                            }
                            covering |= 1L << k;
                            Layer layer = layers.get(k);
                            if (flat[k] != null) {
                                source[0] = flat[k][0];
                                source[1] = flat[k][1];
                                source[2] = flat[k][2];
                                source[3] = layer.appearance().alpha();
                            } else {
                                texel(layer, (x + (i + 0.5) / SUPERSAMPLE) / n, (y + (j + 0.5) / SUPERSAMPLE) / n,
                                        source);
                            }
                            double alpha = source[3];
                            r = source[0] * alpha + r * (1 - alpha);
                            g = source[1] * alpha + g * (1 - alpha);
                            b = source[2] * alpha + b * (1 - alpha);
                            a = alpha + a * (1 - alpha);
                        }
                        if (i == 0 && j == 0) {
                            first = covering;
                        } else if (covering != first) {
                            isEdge = true;
                        }
                        sumR += r;
                        sumG += g;
                        sumB += b;
                        sumA += a;
                    }
                }
                int samples = SUPERSAMPLE * SUPERSAMPLE;
                double alpha = sumA / samples;
                int[] expected = {
                        alpha == 0 ? 0 : SrgbCodec.toByte(SrgbCodec.toSrgb(Math.min(1, sumR / sumA))),
                        alpha == 0 ? 0 : SrgbCodec.toByte(SrgbCodec.toSrgb(Math.min(1, sumG / sumA))),
                        alpha == 0 ? 0 : SrgbCodec.toByte(SrgbCodec.toSrgb(Math.min(1, sumB / sumA))),
                        SrgbCodec.toByte(Math.min(1, alpha))};
                if (isEdge) {
                    edgePixels++;
                }
                for (int c = 0; c < CHANNELS; c++) {
                    double error = Math.abs((composed[(y * n + x) * CHANNELS + c] & 0xff) - expected[c]) / 255.0;
                    all[c] += error;
                    if (isEdge) {
                        edge[c] += error;
                    }
                }
            }
        }
        for (int c = 0; c < CHANNELS; c++) {
            all[c] /= n * n;
            edge[c] = edgePixels == 0 ? Double.NaN : edge[c] / edgePixels;
        }
        return new double[][] {all, edge, {edgePixels}};
    }

    /** The straight alpha linear color of a textured layer at a point of the unit square of the raster. */
    private void texel(Layer layer, double px, double py, double[] out) {
        RgbaImage image = ((Texture) layer.appearance().fill()).image();
        double[] point = layer.instance().transform().applyInverse(px, py);
        int tx = Math.clamp((int) Math.floor(point[0] * image.width()), 0, image.width() - 1);
        int ty = Math.clamp((int) Math.floor(point[1] * image.height()), 0, image.height() - 1);
        boolean srgb = image.colorSpace() == ColorSpace.SRGB;
        out[0] = srgb ? SrgbCodec.toLinear(image.r().sample(tx, ty)) : image.r().sample(tx, ty);
        out[1] = srgb ? SrgbCodec.toLinear(image.g().sample(tx, ty)) : image.g().sample(tx, ty);
        out[2] = srgb ? SrgbCodec.toLinear(image.b().sample(tx, ty)) : image.b().sample(tx, ty);
        out[3] = layer.appearance().alpha() * image.alpha().sample(tx, ty);
    }

    // ---- H-C1 (a) and (b): reuse and one call ----

    private record FitOutcome(Optional<ShapeHypothesis> top, String outcome) {
    }

    private FitOutcome fit(BinaryMask mask, Optional<Annotation> annotation) {
        Result<FitResult> result = annotation.isPresent() ? fitter.fit(mask, annotation.get()) : fitter.fit(mask);
        return switch (result) {
            case Result.Ok<FitResult>(FitResult.Hypotheses hypotheses) -> new FitOutcome(
                    Optional.of(hypotheses.top()), kind(hypotheses.top().geometry().primitive()));
            case Result.Ok<FitResult>(FitResult.Abstain abstain) ->
                    new FitOutcome(Optional.empty(), "abstain " + abstain.reason());
            case Result.Rejected<FitResult> rejected ->
                    new FitOutcome(Optional.empty(), "rejected " + rejected.rejection().reason());
        };
    }

    private String kind(ShapePrimitive primitive) {
        return switch (primitive) {
            case Circle _ -> "circle";
            case Square _ -> "square";
            case Triangle _ -> "triangle";
            case Composite _ -> "composite";
        };
    }

    /** Eight instances on one geometry, one at each pose of {@link #POSES}, with ordinal {@code p - 1} for pose p. */
    List<ShapeInstance> instances(VisualGeometry geometry) {
        List<ShapeInstance> instances = new ArrayList<>(POSES.size());
        for (int p = 1; p <= POSES.size(); p++) {
            instances.add(new ShapeInstance(geometry, converter.transform(POSES.get(p - 1)), p - 1));
        }
        return instances;
    }

    /** The reuse check: every instance holds the same geometry object. Equal geometries are not enough. */
    boolean oneGeometry(List<ShapeInstance> instances) {
        VisualGeometry first = instances.getFirst().geometry();
        for (ShapeInstance instance : instances) {
            if (instance.geometry() != first) {
                return false;
            }
        }
        return true;
    }

    /**
     * The geometry check of the reuse oracle: the instance, rendered alone, against the gold render of {@code gold}
     * at {@code goldPose} by the corpus' own renderer, with the composite row of Section 9.2.
     */
    PoseScore score(ShapeInstance instance, GoldShape gold, GoldTransform goldPose, int pose, int n) {
        Optional<BinaryMask> rendered = render(instance, n);
        if (rendered.isEmpty()) {
            return new PoseScore(pose, n, false, false, Double.NaN, Double.NaN, Double.NaN, false);
        }
        BinaryMask goldMask = goldMask(gold, goldPose, n);
        double iou = metrics.iou(rendered.get(), goldMask);
        GeometryMetrics.BoundaryDistances boundary = metrics.boundaryDistances(rendered.get(), goldMask);
        boolean gated = instance.transform().scale() * n >= GATING_EXTENT;
        return new PoseScore(pose, n, true, gated, iou, boundary.mean(), boundary.hausdorff(),
                fitterEvaluation.meetsGeometryRow(iou, boundary, true));
    }

    /**
     * The one call check: the compositor on {@code composed} against direct mask filling of {@code filled}, compared
     * as 8 bit sRGB bytes. The two lists are the same list except in the draw order control.
     */
    boolean sameBytes(List<Layer> composed, List<Layer> filled, int n) {
        return Arrays.equals(composed(composed, n),
                SrgbCodec.encode(reference.fill(filled, n, ColorSpace.SRGB)));
    }

    private ReuseId reuse(String id, FitOutcome fit, GoldShape gold, List<Allocation> allocations) {
        if (fit.top().isEmpty()) {
            return new ReuseId(id, fit.outcome(), false, List.of(), List.of());
        }
        List<ShapeInstance> instances = instances(fit.top().get().geometry());
        List<PoseScore> poses = new ArrayList<>();
        List<OneCall> calls = new ArrayList<>();
        for (int n : SIZES) {
            List<Layer> accepted = new ArrayList<>();
            for (int p = 1; p <= instances.size(); p++) {
                PoseScore score = score(instances.get(p - 1), gold, POSES.get(p - 1), p, n);
                poses.add(score);
                if (score.accepted()) {
                    accepted.add(new Layer(instances.get(p - 1), new Appearance(workloads.palette(p - 1), 1)));
                }
            }
            List<Layer> layers = List.copyOf(accepted);
            Allocation allocation = allocation("one call, " + id, n, layers);
            allocations.add(allocation);
            calls.add(new OneCall(n, layers.size(), sameBytes(layers, layers, n), allocation.withinBudget()));
        }
        return new ReuseId(id, fit.outcome(), oneGeometry(instances), List.copyOf(poses), List.copyOf(calls));
    }

    private Allocation allocation(String workload, int n, List<Layer> layers) {
        OptionalLong planes = meter.planeBytes(n);
        OptionalLong bytes = meter.bytes(WARM_UP_CALLS, () -> held = compositor.render(layers, n, n, ColorSpace.SRGB));
        if (planes.isEmpty() || bytes.isEmpty()) {
            return new Allocation(workload, n, Optional.empty());
        }
        return new Allocation(workload, n, Optional.of(held instanceof Result.Ok<RgbaImage>
                && bytes.getAsLong() <= planes.getAsLong() + BUDGET_SLACK_BYTES));
    }

    // ---- H-C1 (c): color on the fitted layers ----

    private ColorRow color(LoadedFixture fixture, List<LoadedFixture> split) {
        String id = fixture.row().id();
        int n = fixture.row().size();
        List<GoldLayer> gold = corpus.goldLayers(fixture);
        GoldLayerConverter.Textures textures = textures(split);
        List<FittedLayer> rows = new ArrayList<>();
        List<Layer> layers = new ArrayList<>();
        boolean[] disagree = new boolean[n * n];
        for (int i = 0; i < gold.size(); i++) {
            GoldLayer layer = gold.get(i);
            Appearance appearance = converter.appearance(layer, n, textures);
            if (layer.background()) {
                layers.add(new Layer(new ShapeInstance(converter.geometry(layer.geometry()),
                        converter.transform(layer.transform()), i), appearance));
                rows.add(new FittedLayer(i, "background", false, "stored", Double.NaN, Double.NaN, Double.NaN, true,
                        "-"));
                continue;
            }
            BinaryMask coverage = goldMask(layer.geometry(), layer.transform(), n);
            boolean gated = layer.transform().scale() * n >= GATING_EXTENT;
            boolean annotated = layer.annotation().isPresent();
            FitOutcome fit = fit(coverage, converter.annotation(layer));
            int ordinal = i;
            Optional<BinaryMask> rendered = fit.top()
                    .flatMap(top -> render(new ShapeInstance(top.geometry(), top.pose(), ordinal), n));
            if (rendered.isEmpty()) {
                // No fitted render: the layer is left out, so every pixel its gold coverage lights disagrees.
                mark(disagree, coverage, null, n);
                rows.add(new FittedLayer(i, "fitted", gated,
                        fit.top().isPresent() ? fit.outcome() + ", does not render" : fit.outcome(), Double.NaN,
                        Double.NaN, Double.NaN, !gated, "-"));
                continue;
            }
            ShapeHypothesis top = fit.top().get();
            layers.add(new Layer(new ShapeInstance(top.geometry(), top.pose(), i), appearance));
            mark(disagree, coverage, rendered.get(), n);
            double iou = metrics.iou(rendered.get(), coverage);
            GeometryMetrics.BoundaryDistances boundary = metrics.boundaryDistances(rendered.get(), coverage);
            boolean meets = fitterEvaluation.meetsGeometryRow(iou, boundary, annotated);
            rows.add(new FittedLayer(i, "fitted", gated, fit.outcome(), iou, boundary.mean(), boundary.hausdorff(),
                    !gated || meets, poseError(top, layer, n)));
        }
        int pixels = n * n;
        int agreeing = 0;
        for (boolean d : disagree) {
            agreeing += d ? 0 : 1;
        }
        String fills = fills(gold);
        int tolerance = fills.equals("flat") ? 0 : 1;
        byte[] stored = fixture.pixels();
        if (!(compositor.render(List.copyOf(layers), n, n, ColorSpace.SRGB) instanceof Result.Ok<RgbaImage>(
                RgbaImage image))) {
            return new ColorRow(id, n, List.copyOf(rows), agreeing, pixels, 255, tolerance,
                    !fills.equals("textured"), Double.NaN, 255, "the fitted layers do not compose");
        }
        byte[] composed = SrgbCodec.encode(image);
        int maxAgreeing = 0;
        int alphaMax = 0;
        double squared = 0;
        for (int at = 0; at < pixels; at++) {
            for (int c = 0; c < CHANNELS; c++) {
                int error = Math.abs((composed[at * CHANNELS + c] & 0xff) - (stored[at * CHANNELS + c] & 0xff));
                if (!disagree[at]) {
                    maxAgreeing = Math.max(maxAgreeing, error);
                }
                if (c == 3) {
                    alphaMax = Math.max(alphaMax, error);
                } else {
                    squared += (double) error * error;
                }
            }
        }
        double mse = squared / (pixels * 3.0);
        double psnr = mse == 0 ? 100 : 10 * Math.log10(255.0 * 255.0 / mse);
        return new ColorRow(id, n, List.copyOf(rows), agreeing, pixels, maxAgreeing, tolerance,
                !fills.equals("textured"), psnr, alphaMax, "");
    }

    private void mark(boolean[] disagree, BinaryMask coverage, BinaryMask rendered, int n) {
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (coverage.get(x, y) != (rendered != null && rendered.get(x, y))) {
                    disagree[y * n + x] = true;
                }
            }
        }
    }

    private String poseError(ShapeHypothesis top, GoldLayer layer, int n) {
        if (!top.geometry().equals(converter.geometry(layer.geometry()))) {
            return "not comparable";
        }
        ShapePrimitive primitive = top.geometry().primitive();
        double[] centroid = fitterEvaluation.centroid(primitive);
        GeometryMetrics.PoseError error = metrics.poseError(top.pose(), converter.transform(layer.transform()), n,
                centroid[0], centroid[1], fitterEvaluation.period(primitive, top.ordinal()));
        return String.format(Locale.ROOT, "%.3f px, %.4f, %.3f deg", error.translationPixels(),
                error.scaleRatio(), Math.toDegrees(error.rotationError()));
    }

    // ---- Controls (AC-21) ----

    private List<Control> controls(List<PrimitiveFitterEvaluation.FitCase> cases, List<LoadedFixture> validation) {
        Optional<PrimitiveFitterEvaluation.FitCase> found = cases.stream()
                .filter(c -> c.fixture().row().id().equals(CONTROL_ID)).findFirst();
        String swapped = "two equal geometries from two fits, alternating over the eight instances";
        String moved = "the instance at pose 1, size 64, moved by 4 px in x against an unmoved gold render";
        String reversed = "ordinal 8 - p for the compositor, the reference filled from the unchanged list, size 64";
        if (found.isEmpty()) {
            String note = CONTROL_ID + " is not in the validation split";
            return List.of(new Control(swapped, "reuse", false, note), new Control(moved, "geometry row", false, note),
                    new Control(reversed, "byte comparison", false, note));
        }
        PrimitiveFitterEvaluation.FitCase fitCase = found.get();
        Optional<ShapeHypothesis> one = fit(fitCase.mask(), fitCase.annotation()).top();
        Optional<ShapeHypothesis> two = fit(fitCase.mask(), fitCase.annotation()).top();
        if (one.isEmpty() || two.isEmpty()) {
            String note = "the fit of " + CONTROL_ID + " gave no geometry";
            return List.of(new Control(swapped, "reuse", false, note), new Control(moved, "geometry row", false, note),
                    new Control(reversed, "byte comparison", false, note));
        }
        VisualGeometry a = one.get().geometry();
        VisualGeometry b = two.get().geometry();
        GoldShape gold = corpus.goldShape(fitCase.fixture());
        List<Control> controls = new ArrayList<>();

        // (1) Equal by value, two objects: the reuse check must see the difference.
        if (!a.equals(b) || a == b) {
            controls.add(new Control(swapped, "reuse", false,
                    "the two fits must give equal geometries that are two objects"));
        } else {
            List<ShapeInstance> alternating = new ArrayList<>();
            for (int p = 1; p <= POSES.size(); p++) {
                alternating.add(new ShapeInstance(p % 2 == 1 ? a : b, converter.transform(POSES.get(p - 1)), p - 1));
            }
            controls.add(new Control(swapped, "reuse", !oneGeometry(alternating), ""));
        }

        // (2) A moved instance against the unmoved gold render: the geometry row must fail.
        Transform2D base = converter.transform(POSES.getFirst());
        ShapeInstance shifted = new ShapeInstance(a,
                new Transform2D(base.tx() + 4 / 64.0, base.ty(), base.scale(), base.rotation()), 0);
        PoseScore shiftedScore = score(shifted, gold, POSES.getFirst(), 1, 64);
        controls.add(new Control(moved, "geometry row", shiftedScore.accepted() && !shiftedScore.pass(), ""));

        // (3) The compositor draws by ordinal, the reference in list order: reversed ordinals must change the bytes.
        List<Layer> listOrder = workloads.eightPoses(a);
        List<Layer> reversedOrdinals = new ArrayList<>();
        for (int p = 1; p <= listOrder.size(); p++) {
            Layer layer = listOrder.get(p - 1);
            ShapeInstance instance = layer.instance();
            reversedOrdinals.add(layer.withInstance(
                    new ShapeInstance(instance.geometry(), instance.transform(), 8 - p)));
        }
        controls.add(new Control(reversed, "byte comparison",
                !sameBytes(List.copyOf(reversedOrdinals), listOrder, 64), ""));
        return List.copyOf(controls);
    }

    // ---- Shared helpers ----

    private Optional<BinaryMask> render(ShapeInstance instance, int n) {
        return switch (rasterizer.render(instance, n)) {
            case Result.Ok<BinaryMask>(BinaryMask mask) -> Optional.of(mask);
            case Result.Rejected<BinaryMask> _ -> Optional.empty();
        };
    }

    private BinaryMask goldMask(GoldShape shape, GoldTransform pose, int n) {
        return converter.mask(corpus.goldCoverage(shape, pose, n), n);
    }

    private byte[] composed(List<Layer> layers, int n) {
        return switch (compositor.render(layers, n, n, ColorSpace.SRGB)) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> SrgbCodec.encode(image);
            case Result.Rejected<RgbaImage> rejected -> throw new IllegalStateException(
                    "the layers do not compose at " + n + ": " + rejected.rejection().reason());
        };
    }

    /** Texture pixels by fixture id and size, from the fixtures the caller already loaded by name. */
    private GoldLayerConverter.Textures textures(List<LoadedFixture> fixtures) {
        Map<String, LoadedFixture> byKey = new HashMap<>();
        for (LoadedFixture fixture : fixtures) {
            byKey.put(fixture.row().id() + "@" + fixture.row().size(), fixture);
        }
        return (fixtureId, n) -> {
            LoadedFixture fixture = byKey.get(fixtureId + "@" + n);
            if (fixture == null) {
                throw new IllegalStateException("texture " + fixtureId + " at " + n + " is not among the loaded fixtures");
            }
            return fixture.pixels();
        };
    }
}
