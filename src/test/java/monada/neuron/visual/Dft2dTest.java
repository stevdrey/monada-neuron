package monada.neuron.visual;

import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.function.DoubleBinaryOperator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #148: the DFT2D reference of contract {@code visual-geometry/1} Section 6.1 on closed form fixtures, against
 * an independent direct double sum, with its round trip, Parseval, symmetry, units, bounds and diagnostics.
 *
 * <p>The reference below is the Section 9.2 one: {@code Σ f · (cos θ - i sin θ)} with
 * {@code θ = 2π (u x / W + v y / H)} computed per term by {@code StrictMath}. It shares no code with {@link Dft2d}:
 * no residue table, no separable pass.
 */
class Dft2dTest {

    private final Dft2d dft = new Dft2d();

    @Test
    void aFlatPlaneHasOnlyTheDcBinWhichIsTheSumOfTheSamples() {
        for (int[] size : new int[][] {{8, 8}, {16, 16}, {5, 3}, {1, 1}, {64, 64}}) {
            int w = size[0];
            int h = size[1];
            Spectrum2D spectrum = forward(plane(w, h, (x, y) -> 0.25), ImageChannel.R);

            assertBins(spectrum, 0.25, new double[][] {{0, 0, 0.25 * w * h, 0}});
            assertEquals(0.0, spectrum.phase(0, 0));
        }
    }

    @Test
    void aHorizontalToneLandsOnItsBinAndItsMirrorWithAQuarterOfTheEnergyEach() {
        int w = 16;
        int h = 8;
        Spectrum2D spectrum = forward(plane(w, h, (x, y) -> 0.5 + 0.5 * StrictMath.cos(2 * Math.PI * 3 * x / w)),
                ImageChannel.G);

        assertBins(spectrum, 1, new double[][] {
                {0, 0, 0.5 * w * h, 0}, {3, 0, 0.25 * w * h, 0}, {w - 3, 0, 0.25 * w * h, 0}});
        assertAll(
                () -> assertEquals(3, spectrum.horizontalCycles(3)),
                () -> assertEquals(-3, spectrum.horizontalCycles(w - 3)),
                () -> assertEquals(0, spectrum.verticalCycles(0)));
    }

    @Test
    void aVerticalToneLandsOnTheVerticalAxisNotTheHorizontalOne() {
        int w = 8;
        int h = 16;
        Spectrum2D spectrum = forward(plane(w, h, (x, y) -> 0.5 + 0.5 * StrictMath.cos(2 * Math.PI * y / h)),
                ImageChannel.B);

        assertBins(spectrum, 1, new double[][] {
                {0, 0, 0.5 * w * h, 0}, {0, 1, 0.25 * w * h, 0}, {0, h - 1, 0.25 * w * h, 0}});
        assertEquals(-1, spectrum.verticalCycles(h - 1));
    }

    @Test
    void aPhaseShiftedToneKeepsItsMagnitudesAndCarriesThePhaseOnItsBins() {
        int n = 16;
        double phi = Math.PI / 2;
        Spectrum2D shifted = forward(plane(n, n, (x, y) -> 0.5 + 0.5 * StrictMath.cos(2 * Math.PI * x / n + phi)),
                ImageChannel.R);
        Spectrum2D unshifted = forward(plane(n, n, (x, y) -> 0.5 + 0.5 * StrictMath.cos(2 * Math.PI * x / n)),
                ImageChannel.R);
        double tolerance = exactTolerance(n, n, 1);

        assertAll(
                () -> assertEquals(unshifted.magnitude(1, 0), shifted.magnitude(1, 0), tolerance),
                () -> assertEquals(0.25 * n * n, shifted.magnitude(1, 0), tolerance),
                () -> assertEquals(phi, shifted.phase(1, 0), 1e-12),
                () -> assertEquals(-phi, shifted.phase(n - 1, 0), 1e-12),
                () -> assertEquals(0.0, unshifted.phase(1, 0), 1e-12));
        assertMatchesReference(shifted, plane(n, n, (x, y) -> 0.5 + 0.5 * StrictMath.cos(2 * Math.PI * x / n + phi)));
    }

    @Test
    void anImpulseHasUnitMagnitudeEverywhereAndALinearPhase() {
        int w = 12;
        int h = 6;
        int x0 = 6;
        int y0 = 3;
        Spectrum2D spectrum = forward(plane(w, h, (x, y) -> x == x0 && y == y0 ? 1 : 0), ImageChannel.R);

        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                // exp(-2πi (6u / 12 + 3v / 6)) = (-1)^(u + v): phase 0 or π, the Section 8.9 c-imp-01 rule.
                double expectedPhase = (u + v) % 2 == 0 ? 0 : Math.PI;
                assertEquals(1, spectrum.magnitude(u, v), exactTolerance(w, h, 1), "|F| at " + u + "," + v);
                assertEquals(0, circular(expectedPhase, spectrum.phase(u, v)), 1e-12, "phase at " + u + "," + v);
            }
        }
    }

    @Test
    void aCheckerboardOfCellOneIsDcPlusTheCornerNyquistBinWithPhasePi() {
        int n = 8;
        Spectrum2D spectrum = forward(plane(n, n, (x, y) -> (x + y) % 2), ImageChannel.R);

        assertBins(spectrum, 1, new double[][] {{0, 0, n * n / 2.0, 0}, {n / 2, n / 2, n * n / 2.0, Math.PI}});
        assertAll(
                () -> assertTrue(spectrum.isSelfConjugate(n / 2, n / 2)),
                () -> assertEquals(n / 2, spectrum.horizontalCycles(n / 2), "Nyquist reported as +W / 2"));
    }

    @Test
    void aCheckerboardOfCellTwoMatchesTheSectionEightNineClosedForm() {
        int n = 16;
        int c = 2;
        Spectrum2D spectrum = forward(plane(n, n, (x, y) -> (Math.floor(x / c) + Math.floor(y / c)) % 2), ImageChannel.R);
        int step = n / (2 * c);
        double[][] bins = new double[c * c + 1][];
        bins[0] = new double[] {0, 0, n * n / 2.0, 0};
        int k = 1;
        for (int m = 1; m < 2 * c; m += 2) {
            for (int p = 1; p < 2 * c; p += 2) {
                double magnitude = 2.0 * step * step
                        / (StrictMath.sin(Math.PI * m / (2 * c)) * StrictMath.sin(Math.PI * p / (2 * c)));
                bins[k++] = new double[] {m * step, p * step, magnitude, wrap(Math.PI * (m + p) / (2 * c))};
            }
        }

        assertBins(spectrum, 1, bins);
    }

    @Test
    void aMixedFrequencyPlaneSeparatesIntoItsTwoTonesAndMatchesTheReference() {
        int n = 32;
        DoubleBinaryOperator formula = (x, y) -> 0.5 + 0.3 * StrictMath.cos(2 * Math.PI * x / n)
                + 0.2 * StrictMath.cos(2 * Math.PI * (3 * x + 2 * y) / n);
        Spectrum2D spectrum = forward(plane(n, n, formula), ImageChannel.R);

        assertBins(spectrum, 1, new double[][] {
                {0, 0, 0.5 * n * n, 0},
                {1, 0, 0.15 * n * n, 0}, {n - 1, 0, 0.15 * n * n, 0},
                {3, 2, 0.1 * n * n, 0}, {n - 3, n - 2, 0.1 * n * n, 0}});
        assertMatchesReference(spectrum, plane(n, n, formula));
    }

    @Test
    void rectangularAndNonPowerOfTwoSizesMatchTheReferenceAndRoundTrip() {
        SplittableRandom random = new SplittableRandom(148);
        for (int[] size : new int[][] {{1, 1}, {2, 3}, {3, 2}, {5, 7}, {7, 5}, {13, 16}, {31, 17}, {64, 3},
                {1, 64}, {64, 1}, {9, 9}}) {
            ImagePlane plane = plane(size[0], size[1], (x, y) -> random.nextDouble());
            Spectrum2D spectrum = forward(plane, ImageChannel.R);

            assertMatchesReference(spectrum, plane);
            assertRoundTrip(plane, spectrum);
            assertConjugateSymmetric(spectrum, plane);
            assertParseval(spectrum, plane);
        }
    }

    @Test
    void theFixtureSizesRoundTripAndKeepParsevalOnNoise() {
        SplittableRandom random = new SplittableRandom(1480);
        for (int n : new int[] {8, 16, 32, 64}) {
            ImagePlane plane = plane(n, n, (x, y) -> random.nextInt(256) / 255.0);
            Spectrum2D spectrum = forward(plane, ImageChannel.R);

            assertRoundTrip(plane, spectrum);
            assertParseval(spectrum, plane);
            assertConjugateSymmetric(spectrum, plane);
        }
    }

    @Test
    void aWholePixelCyclicShiftKeepsEveryMagnitudeAndMovesOnlyThePhase() {
        int w = 12;
        int h = 10;
        SplittableRandom random = new SplittableRandom(7);
        double[] samples = new double[w * h];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = random.nextDouble();
        }
        ImagePlane plane = plane(w, h, (x, y) -> samples[(int) y * w + (int) x]);
        int dx = 5;
        int dy = 3;
        ImagePlane shifted = plane(w, h, (x, y) -> samples[(((int) y - dy + h) % h) * w + ((int) x - dx + w) % w]);
        Spectrum2D original = forward(plane, ImageChannel.R);
        Spectrum2D moved = forward(shifted, ImageChannel.R);

        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                assertEquals(original.magnitude(u, v), moved.magnitude(u, v), exactTolerance(w, h, 1),
                        "magnitude at " + u + "," + v);
                if (original.magnitude(u, v) > 1e-6) {
                    double expected = wrap(original.phase(u, v) - 2 * Math.PI * ((double) u * dx / w
                            + (double) v * dy / h));
                    assertEquals(0, circular(expected, moved.phase(u, v)), 1e-10, "phase at " + u + "," + v);
                }
            }
        }
    }

    @Test
    void eachNamedChannelIsTransformedOnItsOwnStoredValuesAndKeepsItsProvenance() {
        int n = 8;
        byte[] bytes = new byte[4 * n * n];
        for (int i = 0; i < n * n; i++) {
            bytes[4 * i] = (byte) 255;
            bytes[4 * i + 1] = (byte) (i % n < n / 2 ? 0 : 255);
            bytes[4 * i + 2] = 10;
            bytes[4 * i + 3] = (byte) 128;
        }
        RgbaImage image = ok(SrgbCodec.decode(bytes, n, n));
        RgbaSpectrum spectrum = ok(dft.forward(image));

        assertAll(
                () -> assertEquals(ImageChannel.R, spectrum.r().sourceChannel()),
                () -> assertEquals(ImageChannel.G, spectrum.g().sourceChannel()),
                () -> assertEquals(ImageChannel.B, spectrum.b().sourceChannel()),
                () -> assertEquals(ImageChannel.A, spectrum.alpha().sourceChannel()),
                () -> assertEquals(ColorSpace.SRGB, spectrum.colorSpace()),
                () -> assertEquals(ColorSpace.LINEAR, spectrum.alpha().sourceColorSpace()),
                () -> assertEquals(SpatialBasis.DFT2D, spectrum.r().basis()),
                // Stored sRGB values, not linear light: 10 / 255 per pixel, never 10 / 255 / 12.92.
                () -> assertEquals(n * n * 10 / 255.0, spectrum.b().re(0, 0), exactTolerance(n, n, 1)),
                () -> assertEquals(n * n * 128 / 255.0, spectrum.alpha().re(0, 0), exactTolerance(n, n, 1)),
                () -> assertEquals(n * n, spectrum.r().re(0, 0), exactTolerance(n, n, 1)),
                () -> assertEquals(forward(image.g(), ImageChannel.G), spectrum.g()));
        assertBins(spectrum.r(), 1, new double[][] {{0, 0, n * n, 0}});

        RgbaSpectrum linear = ok(dft.forward(image.toLinear()));
        assertAll(
                () -> assertEquals(ColorSpace.LINEAR, linear.colorSpace()),
                () -> assertEquals(n * n * 10 / 255.0 / 12.92, linear.b().re(0, 0), exactTolerance(n, n, 1)),
                () -> assertEquals(spectrum.alpha(), linear.alpha(), "alpha is never converted"));

        for (Spectrum2D channel : new Spectrum2D[] {spectrum.r(), spectrum.g(), spectrum.b(), spectrum.alpha()}) {
            Inverse inverse = ok(dft.inverse(channel));
            assertEquals(channel.sourceColorSpace(), inverse.plane().colorSpace());
        }
        RgbaImage back = ok(RgbaImage.of(ok(dft.inverse(spectrum.r())).plane(), ok(dft.inverse(spectrum.g())).plane(),
                ok(dft.inverse(spectrum.b())).plane(), ok(dft.inverse(spectrum.alpha())).plane()));
        assertArrayEquals(bytes, SrgbCodec.encode(back), "re encoded bytes identical");
    }

    @Test
    void anAlphaPlaneThatIsNotLinearIsAColorSpaceMismatch() {
        ImagePlane srgb = plane(4, 4, (x, y) -> 1);

        assertAll(
                () -> assertEquals(VisualRejectionReason.COLOR_SPACE_MISMATCH,
                        rejection(dft.forward(srgb, ImageChannel.A))),
                () -> assertEquals(ColorSpace.SRGB, forward(srgb, ImageChannel.R).sourceColorSpace()),
                () -> assertEquals(ColorSpace.LINEAR, forward(ok(ImagePlane.of(4, 4, new double[16], ColorSpace.LINEAR)),
                        ImageChannel.A).sourceColorSpace()));
    }

    @Test
    void theTransformIsBitIdenticalAcrossCallsAndInstancesAndDoesNotTouchItsInput() {
        SplittableRandom random = new SplittableRandom(99);
        ImagePlane plane = plane(17, 23, (x, y) -> random.nextDouble());
        double[] before = plane.samples();
        Spectrum2D first = forward(plane, ImageChannel.R);
        Spectrum2D second = ok(new Dft2d().forward(plane, ImageChannel.R));
        double[] reBefore = first.re();
        Inverse inverse = ok(dft.inverse(first));

        assertAll(
                () -> assertEquals(first, second),
                () -> assertEquals(first.hashCode(), second.hashCode()),
                () -> assertArrayEquals(before, plane.samples()),
                () -> assertArrayEquals(reBefore, first.re()),
                () -> assertEquals(inverse, ok(new Dft2d().inverse(second))));
        for (int i = 0; i < reBefore.length; i++) {
            assertTrue(Double.doubleToRawLongBits(reBefore[i]) != Double.doubleToRawLongBits(-0.0),
                    "no -0.0 is stored");
        }
    }

    @Test
    void anEditedSpectrumReportsItsImaginaryResidueAndOvershootAndIsClamped() {
        int n = 4;
        double[] re = new double[n * n];
        double[] im = new double[n * n];
        // Only bin (1, 0), no mirror: a complex exponential, not a real plane.
        re[1] = n * n;
        Inverse oneSided = ok(dft.inverse(ok(Spectrum2D.of(n, n, re, im, ColorSpace.LINEAR, ImageChannel.R))));
        // DC of 2 · W · H: every sample is 2, one above the top of the range.
        double[] dc = new double[n * n];
        dc[0] = 2.0 * n * n;
        Inverse bright = ok(dft.inverse(ok(Spectrum2D.of(n, n, dc, new double[n * n], ColorSpace.SRGB,
                ImageChannel.G))));
        double[] negative = new double[n * n];
        negative[0] = -0.5 * n * n;
        Inverse dark = ok(dft.inverse(ok(Spectrum2D.of(n, n, negative, new double[n * n], ColorSpace.SRGB,
                ImageChannel.G))));

        assertAll(
                () -> assertEquals(1, oneSided.maxImaginary(), 1e-12, "e^{2πi x / 4} has imaginary part up to 1"),
                () -> assertEquals(1, oneSided.maxOvershoot(), 1e-12, "its real part reaches -1 at x = 2"),
                () -> assertEquals(0.0, oneSided.plane().sample(2, 0)),
                () -> assertEquals(1, bright.maxOvershoot(), 1e-12),
                () -> assertEquals(0, bright.maxImaginary(), 1e-12),
                () -> assertEquals(ColorSpace.SRGB, bright.plane().colorSpace()),
                () -> assertEquals(1.0, bright.plane().sample(3, 3)),
                () -> assertEquals(0.5, dark.maxOvershoot(), 1e-12),
                () -> assertEquals(0L, Double.doubleToRawLongBits(dark.plane().sample(0, 0))));
    }

    @Test
    void phaseKeepsTheHalfOpenRangeAndSignedZerosCollapse() {
        double[] re = {-1, -1, 0, 1};
        double[] im = {-0.0, 0.0, -0.0, -0.0};
        Spectrum2D spectrum = ok(Spectrum2D.of(4, 1, re, im, ColorSpace.LINEAR, ImageChannel.R));

        assertAll(
                () -> assertEquals(Math.PI, spectrum.phase(0, 0),
                        "-0.0 imaginary is stored as +0.0, so the phase is π"),
                () -> assertEquals(Math.PI, spectrum.phase(1, 0)),
                () -> assertEquals(0L, Double.doubleToRawLongBits(spectrum.phase(2, 0)), "zero magnitude, phase +0"),
                () -> assertEquals(0L, Double.doubleToRawLongBits(spectrum.phase(3, 0)), "-0.0 becomes +0.0"));
    }

    @Test
    void theLargestSpectrumAllowedInvertsWithoutOverflow() {
        int n = 64;
        double bound = 2.0 * n * n;
        double[] re = new double[n * n];
        double[] im = new double[n * n];
        Arrays.fill(re, bound);
        Arrays.fill(im, -bound);
        Inverse inverse = ok(dft.inverse(ok(Spectrum2D.of(n, n, re, im, ColorSpace.LINEAR, ImageChannel.R))));

        assertAll(
                () -> assertTrue(Double.isFinite(inverse.maxOvershoot())),
                () -> assertTrue(Double.isFinite(inverse.maxImaginary())),
                () -> assertEquals(bound - 1, inverse.maxOvershoot(), 1e-6, "sample (0, 0) is the DC sum / (W H)"));
    }

    @Test
    void malformedInputThrowsAndNothingIsReturned() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> dft.forward(null, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class, () -> dft.forward(plane(1, 1, (x, y) -> 0), null)),
                () -> assertThrows(IllegalArgumentException.class, () -> dft.forward((RgbaImage) null)),
                () -> assertThrows(IllegalArgumentException.class, () -> dft.inverse(null)));
    }

    private void assertMatchesReference(Spectrum2D spectrum, ImagePlane plane) {
        int w = plane.width();
        int h = plane.height();
        double tolerance = exactTolerance(w, h, maxAbs(plane));
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                double sumRe = 0;
                double sumIm = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        double theta = 2 * Math.PI * ((double) u * x / w + (double) v * y / h);
                        double f = plane.sample(x, y);
                        sumRe += f * StrictMath.cos(theta);
                        sumIm -= f * StrictMath.sin(theta);
                    }
                }
                assertEquals(sumRe, spectrum.re(u, v), tolerance, w + "x" + h + " re at " + u + "," + v);
                assertEquals(sumIm, spectrum.im(u, v), tolerance, w + "x" + h + " im at " + u + "," + v);
            }
        }
    }

    private void assertRoundTrip(ImagePlane plane, Spectrum2D spectrum) {
        Inverse inverse = ok(dft.inverse(spectrum));
        double tolerance = 1e-9 * Math.max(1, maxAbs(plane));
        double worst = 0;
        for (int y = 0; y < plane.height(); y++) {
            for (int x = 0; x < plane.width(); x++) {
                worst = Math.max(worst, Math.abs(inverse.plane().sample(x, y) - plane.sample(x, y)));
            }
        }
        double error = worst;
        assertAll(plane.width() + "x" + plane.height(),
                () -> assertTrue(error + inverse.maxOvershoot() <= tolerance, "round trip " + error),
                () -> assertTrue(inverse.maxImaginary() <= tolerance, "imaginary " + inverse.maxImaginary()),
                () -> assertEquals(plane.colorSpace(), inverse.plane().colorSpace()));
    }

    private void assertParseval(Spectrum2D spectrum, ImagePlane plane) {
        double samples = 0;
        double bins = 0;
        for (int y = 0; y < plane.height(); y++) {
            for (int x = 0; x < plane.width(); x++) {
                samples += plane.sample(x, y) * plane.sample(x, y);
                bins += spectrum.re(x, y) * spectrum.re(x, y) + spectrum.im(x, y) * spectrum.im(x, y);
            }
        }
        bins /= (double) plane.width() * plane.height();
        double tolerance = samples == 0 ? 1e-9 : 1e-9 * samples;
        assertEquals(samples, bins, tolerance, "Parseval " + plane.width() + "x" + plane.height());
    }

    private void assertConjugateSymmetric(Spectrum2D spectrum, ImagePlane plane) {
        int w = spectrum.width();
        int h = spectrum.height();
        double tolerance = exactTolerance(w, h, maxAbs(plane));
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                int mu = (w - u) % w;
                int mv = (h - v) % h;
                assertEquals(spectrum.re(u, v), spectrum.re(mu, mv), tolerance, "re mirror of " + u + "," + v);
                assertEquals(-spectrum.im(u, v), spectrum.im(mu, mv), tolerance, "im mirror of " + u + "," + v);
                if (spectrum.isSelfConjugate(u, v)) {
                    assertEquals(0, spectrum.im(u, v), tolerance, "self conjugate " + u + "," + v);
                }
            }
        }
    }

    /** Asserts the listed bins {u, v, magnitude, phase} and that every other bin is zero, within Section 9.2. */
    private void assertBins(Spectrum2D spectrum, double maxAbs, double[][] expected) {
        int w = spectrum.width();
        int h = spectrum.height();
        double tolerance = exactTolerance(w, h, maxAbs);
        double[] magnitudes = new double[w * h];
        double[] phases = new double[w * h];
        boolean[] listed = new boolean[w * h];
        for (double[] bin : expected) {
            int i = (int) bin[1] * w + (int) bin[0];
            listed[i] = true;
            magnitudes[i] = bin[2];
            phases[i] = bin[3];
        }
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                int i = v * w + u;
                assertEquals(magnitudes[i], spectrum.magnitude(u, v), tolerance, "|F| at " + u + "," + v);
                if (listed[i]) {
                    assertEquals(0, circular(phases[i], spectrum.phase(u, v)), tolerance, "phase at " + u + "," + v);
                }
            }
        }
    }

    private double exactTolerance(int w, int h, double maxAbs) {
        return 1e-12 * w * h * Math.max(1, maxAbs);
    }

    private double maxAbs(ImagePlane plane) {
        double max = 0;
        for (double sample : plane.samples()) {
            max = Math.max(max, Math.abs(sample));
        }
        return max;
    }

    private double wrap(double angle) {
        double wrapped = Math.IEEEremainder(angle, 2 * Math.PI);
        return wrapped <= -Math.PI ? Math.PI : wrapped;
    }

    private double circular(double a, double b) {
        return Math.abs(wrap(a - b));
    }

    private ImagePlane plane(int w, int h, DoubleBinaryOperator formula) {
        double[] samples = new double[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                samples[y * w + x] = Math.min(1, Math.max(0, formula.applyAsDouble(x, y)));
            }
        }
        return ok(ImagePlane.of(w, h, samples, ColorSpace.SRGB));
    }

    private Spectrum2D forward(ImagePlane plane, ImageChannel channel) {
        return ok(dft.forward(plane, channel));
    }

    private static <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError("rejected: " + rejected);
        };
    }

    private static VisualRejectionReason rejection(Result<?> result) {
        return switch (result) {
            case Result.Ok<?> ok -> throw new AssertionError("expected a rejection, got " + ok);
            case Result.Rejected<?> rejected -> rejected.rejection().reason();
        };
    }
}
