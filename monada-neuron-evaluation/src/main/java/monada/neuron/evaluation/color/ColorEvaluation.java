package monada.neuron.evaluation.color;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import monada.neuron.evaluation.visual.FixtureKind;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.Result;
import monada.neuron.visual.SrgbCodec;

/**
 * The color evaluation of issue #147 on the RGB fixtures of {@code visual-fixtures/1}: the conversion half of
 * hypothesis H-A1 of contract {@code visual-geometry/1} (color conversions round trip within tolerance), with the
 * decode and encode identity as the no conversion baseline. Composition, the other half of H-A1, belongs to issue
 * #150.
 *
 * <p><b>Splits.</b> Every check here is lossless: it selects nothing and scores no fitted parameter, so contract
 * Section 8.10 runs it on every split. A caller passes the fixtures; this class never loads the corpus and takes each
 * fixture's split from its manifest row.
 *
 * <p><b>Independence.</b> The reference transfer function, the expected decoded values and the hand computed gold
 * below are written from the contract text (Sections 5 and 8.7) and share no code with {@code monada.neuron.visual}.
 */
public final class ColorEvaluation {

    /** Contract Section 9.2: transfer function round trip in doubles, sRGB first. */
    static final double SRGB_FIRST_TOLERANCE = 1e-12;

    /** Contract Section 9.2: transfer function round trip in doubles, linear first. */
    static final double LINEAR_FIRST_TOLERANCE = 1e-8;

    /** How far a converted sample may sit from the hand computed gold: one rounding of the last bit. */
    static final double GOLD_TOLERANCE = 1e-15;

    private static final double LINEAR_BREAKPOINT = 0.04045 / 12.92;

    /**
     * Linear light of the sRGB bytes the flat gold below uses, computed outside Java from Section 5:
     * {@code 10 / 255 / 12.92} on the linear branch and {@code ((128 / 255 + 0.055) / 1.055)^2.4} on the power branch.
     */
    private static final Map<Integer, Double> HAND_LINEAR =
            Map.of(0, 0.0, 10, 0.003035269835488375, 128, 0.21586050011389926, 255, 1.0);

    /**
     * Every RGB id of Section 8.7 whose formula paints one value per channel on every pixel, with those values as
     * bytes in {@code R, G, B, A} order. These pin channel order and straight alpha on the real corpus.
     */
    private static final Map<String, int[]> FLAT_GOLD = Map.ofEntries(
            Map.entry("c-flat-01", new int[] {0, 0, 0, 255}),
            Map.entry("c-flat-02", new int[] {255, 255, 255, 255}),
            Map.entry("c-flat-03", new int[] {128, 128, 128, 255}),
            Map.entry("c-flat-04", new int[] {255, 0, 0, 255}),
            Map.entry("c-chan-01", new int[] {10, 0, 0, 255}),
            Map.entry("c-chan-02", new int[] {0, 255, 0, 255}),
            Map.entry("c-chan-03", new int[] {0, 0, 255, 255}),
            Map.entry("c-chan-04", new int[] {255, 0, 0, 0}),
            Map.entry("c-chan-05", new int[] {255, 0, 0, 128}),
            Map.entry("c-chan-06", new int[] {128, 128, 128, 128}),
            Map.entry("c-deg-01", new int[] {0, 0, 0, 0}),
            Map.entry("c-deg-02", new int[] {255, 255, 255, 0}),
            Map.entry("c-deg-03", new int[] {255, 255, 255, 1}));

    /** An RGB fixture and the split it came from. */
    public record ImageCase(LoadedFixture fixture, FixtureSplit split) {

        public String label() {
            return fixture.row().id() + "@" + fixture.row().size();
        }

        int size() {
            return fixture.row().size();
        }
    }

    /**
     * The lossless measurements of one image.
     *
     * @param identityBytes decode then encode returns the fixture bytes (the no conversion baseline)
     * @param linearBytes decode, convert to linear, encode from linear returns the fixture bytes
     * @param roundTripBytes decode, convert to linear and back to sRGB, encode returns the fixture bytes
     * @param maxRoundTripError largest {@code |toSrgb(toLinear(s)) - s|} over the color samples, in doubles
     * @param maxReferenceError largest {@code |toLinear(s) - reference(s)|} over the color samples, where the reference
     *                          is the contract formula evaluated here
     * @param alignmentMismatches decoded samples that differ from {@code byte / 255} at their interleaved offset (a
     *                            swapped channel or a shifted pixel)
     * @param transparentPixels pixels with alpha byte {@code 0}; their color must survive like any other
     * @param goldMismatches samples that differ from the flat gold, decoded or linear; {@code -1} for an id without
     *                       flat gold
     */
    public record Lossless(boolean identityBytes, boolean linearBytes, boolean roundTripBytes,
                           double maxRoundTripError, double maxReferenceError, int alignmentMismatches,
                           int transparentPixels, int goldMismatches) {

        /** H-A1's conversion rows hold for this image. */
        public boolean holds() {
            return identityBytes && linearBytes && roundTripBytes
                    && maxRoundTripError <= SRGB_FIRST_TOLERANCE
                    && maxReferenceError == 0
                    && alignmentMismatches == 0
                    && goldMismatches <= 0;
        }
    }

    /**
     * One evaluated image, with the wall clock of each operation.
     *
     * @param linear the decoded image converted to linear, for the digest
     */
    public record Evaluated(ImageCase imageCase, Lossless lossless, RgbaImage linear, long decodeNanos,
                            long toLinearNanos, long toSrgbNanos, long encodeNanos) {
    }

    /**
     * The transfer function rows of Section 9.2, checked on the codec's public scalar functions.
     *
     * @param bytesIdentical how many of the 256 byte values survive sRGB to linear to sRGB to byte
     * @param worstSrgbFirst largest sRGB first round trip error over every byte value and a dense grid
     * @param worstLinearFirst largest linear first round trip error over a dense grid and the breakpoint window
     * @param worstInBreakpointWindow the same, inside {@code [b, b + 1e-8]} with {@code b = 0.04045 / 12.92} only
     * @param srgbFirstSamples how many values the sRGB first round trip checked: every byte value and the sweep
     * @param linearFirstSamples how many values the linear first round trip checked: the sweep
     * @param maxReferenceDeviation largest difference between the codec and the reference, both directions
     */
    public record TransferChecks(int bytesIdentical, double worstSrgbFirst, double worstLinearFirst,
                                 double worstInBreakpointWindow, int srgbFirstSamples, int linearFirstSamples,
                                 double maxReferenceDeviation) {

        public boolean holds() {
            return bytesIdentical == 256
                    && worstSrgbFirst <= SRGB_FIRST_TOLERANCE
                    && worstLinearFirst <= LINEAR_FIRST_TOLERANCE
                    && maxReferenceDeviation == 0;
        }
    }

    /** The RGB fixtures among {@code fixtures}, in the given order. */
    public List<ImageCase> cases(List<LoadedFixture> fixtures) {
        List<ImageCase> cases = new ArrayList<>();
        for (LoadedFixture fixture : fixtures) {
            if (fixture.row().kind() == FixtureKind.RGB) {
                cases.add(new ImageCase(fixture, fixture.row().split()));
            }
        }
        return cases;
    }

    /** Evaluates every case, in order, on this thread. */
    public List<Evaluated> evaluate(List<ImageCase> cases) {
        List<Evaluated> evaluated = new ArrayList<>(cases.size());
        for (ImageCase imageCase : cases) {
            evaluated.add(evaluate(imageCase));
        }
        return evaluated;
    }

    /** Checks the transfer functions of the codec against Section 9.2 and the reference. */
    public TransferChecks transferChecks() {
        int identical = 0;
        double worstSrgbFirst = 0;
        double deviation = 0;
        for (int v = 0; v <= 255; v++) {
            double c = v / 255.0;
            double linear = SrgbCodec.toLinear(c);
            if (SrgbCodec.toByte(SrgbCodec.toSrgb(linear)) == v) {
                identical++;
            }
            worstSrgbFirst = Math.max(worstSrgbFirst, Math.abs(SrgbCodec.toSrgb(linear) - c));
            deviation = Math.max(deviation, Math.abs(linear - referenceToLinear(c)));
        }
        double worstLinearFirst = 0;
        double worstInWindow = 0;
        int samples = 0;
        for (double c : unitSamples()) {
            samples++;
            double linear = SrgbCodec.toLinear(c);
            worstSrgbFirst = Math.max(worstSrgbFirst, Math.abs(SrgbCodec.toSrgb(linear) - c));
            deviation = Math.max(deviation, Math.abs(linear - referenceToLinear(c)));
            double encoded = SrgbCodec.toSrgb(c);
            double error = Math.abs(SrgbCodec.toLinear(encoded) - c);
            worstLinearFirst = Math.max(worstLinearFirst, error);
            if (c >= LINEAR_BREAKPOINT && c <= LINEAR_BREAKPOINT + 1e-8) {
                worstInWindow = Math.max(worstInWindow, error);
            }
            deviation = Math.max(deviation, Math.abs(encoded - referenceToSrgb(c)));
        }
        return new TransferChecks(identical, worstSrgbFirst, worstLinearFirst, worstInWindow, 256 + samples, samples,
                deviation);
    }

    private Evaluated evaluate(ImageCase imageCase) {
        LoadedFixture fixture = imageCase.fixture();
        byte[] bytes = fixture.pixels();
        int n = imageCase.size();

        long start = System.nanoTime();
        RgbaImage decoded = ok(SrgbCodec.decode(bytes, n, n));
        long decodeNanos = System.nanoTime() - start;
        start = System.nanoTime();
        RgbaImage linear = decoded.toLinear();
        long toLinearNanos = System.nanoTime() - start;
        start = System.nanoTime();
        RgbaImage back = linear.toSrgb();
        long toSrgbNanos = System.nanoTime() - start;
        start = System.nanoTime();
        byte[] identity = SrgbCodec.encode(decoded);
        long encodeNanos = System.nanoTime() - start;

        double[][] stored = {decoded.r().samples(), decoded.g().samples(), decoded.b().samples(),
                decoded.alpha().samples()};
        double[][] linearPlanes = {linear.r().samples(), linear.g().samples(), linear.b().samples()};
        double[][] backPlanes = {back.r().samples(), back.g().samples(), back.b().samples()};

        int alignment = 0;
        int transparent = 0;
        for (int i = 0; i < n * n; i++) {
            for (int c = 0; c < 4; c++) {
                if (stored[c][i] != (bytes[4 * i + c] & 0xff) / 255.0) {
                    alignment++;
                }
            }
            if (bytes[4 * i + 3] == 0) {
                transparent++;
            }
        }
        double roundTrip = 0;
        double reference = 0;
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < n * n; i++) {
                roundTrip = Math.max(roundTrip, Math.abs(backPlanes[c][i] - stored[c][i]));
                reference = Math.max(reference, Math.abs(linearPlanes[c][i] - referenceToLinear(stored[c][i])));
            }
        }
        int gold = goldMismatches(fixture.row().id(), stored, linearPlanes);

        Lossless lossless = new Lossless(
                Arrays.equals(bytes, identity),
                Arrays.equals(bytes, SrgbCodec.encode(linear)),
                Arrays.equals(bytes, SrgbCodec.encode(back)),
                roundTrip, reference, alignment, transparent, gold);
        return new Evaluated(imageCase, lossless, linear, decodeNanos, toLinearNanos, toSrgbNanos, encodeNanos);
    }

    private int goldMismatches(String id, double[][] stored, double[][] linear) {
        int[] gold = FLAT_GOLD.get(id);
        if (gold == null) {
            return -1;
        }
        int mismatches = 0;
        for (int i = 0; i < stored[0].length; i++) {
            for (int c = 0; c < 4; c++) {
                if (stored[c][i] != gold[c] / 255.0) {
                    mismatches++;
                }
            }
            for (int c = 0; c < 3; c++) {
                if (Math.abs(linear[c][i] - HAND_LINEAR.get(gold[c])) > GOLD_TOLERANCE) {
                    mismatches++;
                }
            }
        }
        return mismatches;
    }

    /** Section 5, sRGB to linear, as the contract writes it. */
    private double referenceToLinear(double c) {
        return c <= 0.04045 ? c / 12.92 : StrictMath.pow((c + 0.055) / 1.055, 2.4);
    }

    /** Section 5, linear to sRGB, as the contract writes it, clamped to the unit interval like the codec's output. */
    private double referenceToSrgb(double c) {
        double value = c <= 0.04045 / 12.92 ? 12.92 * c : 1.055 * StrictMath.pow(c, 1 / 2.4) - 0.055;
        return Math.min(value, 1.0);
    }

    /** A grid of 100 001 points, 1001 points over the breakpoint window and the 64 values on each side of it. */
    private List<Double> unitSamples() {
        List<Double> samples = new ArrayList<>();
        for (int i = 0; i <= 100_000; i++) {
            samples.add(i / 100_000.0);
        }
        for (int i = 0; i <= 1000; i++) {
            samples.add(LINEAR_BREAKPOINT + i * 1e-11);
        }
        double up = LINEAR_BREAKPOINT;
        double down = LINEAR_BREAKPOINT;
        for (int i = 0; i < 64; i++) {
            up = Math.nextUp(up);
            down = Math.nextDown(down);
            samples.add(up);
            samples.add(down);
        }
        return samples;
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected ->
                    throw new IllegalStateException("a fixture of the corpus was rejected: " + rejected);
        };
    }
}
