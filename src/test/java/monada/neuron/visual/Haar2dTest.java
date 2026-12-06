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
 * Issue #149: the Haar2D reference of contract {@code visual-geometry/1} Section 6.2 on closed form planes (impulse,
 * step edges, checkerboards, square and circle borders, mixed color), against an independent block sum reference,
 * with its round trip, energy, bounds, rejections and diagnostics.
 *
 * <p>The reference below shares no code with {@link Haar2d}: it is not recursive and does no pairing. It reads each
 * coefficient straight from the orthonormal basis: at level {@code j} the block of {@code 2^j x 2^j} pixels at
 * {@code (m · 2^j, n · 2^j)}, summed with weight {@code ±2^-j} by half ({@code LL} all plus, {@code HL} left minus
 * right, {@code LH} top minus bottom, {@code HH} the two diagonals).
 */
class Haar2dTest {

    /** Contract Section 9.2: Haar2D exact values, absolute. */
    private static final double EXACT = 1e-12;

    @Test
    void everyCoefficientEqualsTheBlockSumReferenceAtEverySizeAndDepth() {
        SplittableRandom random = new SplittableRandom(149);
        for (int[] size : new int[][] {{2, 2}, {4, 4}, {8, 8}, {16, 4}, {4, 16}, {32, 32}, {64, 64}, {64, 2}, {2, 64}}) {
            int w = size[0];
            int h = size[1];
            ImagePlane plane = plane(w, h, (x, y) -> random.nextDouble());
            int maxLevels = Math.min(6, Integer.numberOfTrailingZeros(Math.min(w, h)));
            for (int levels = 1; levels <= maxLevels; levels++) {
                WaveletPyramid2D pyramid = forward(new Haar2d(levels), plane, ImageChannel.R);
                double worst = 0;
                for (int level = 1; level <= levels; level++) {
                    for (Subband band : Subband.values()) {
                        if (band == Subband.LL && level != levels) {
                            continue;
                        }
                        for (int n = 0; n < h >> level; n++) {
                            for (int m = 0; m < w >> level; m++) {
                                worst = Math.max(worst, Math.abs(pyramid.coefficient(band, level, m, n)
                                        - reference(plane, band, level, m, n)));
                            }
                        }
                    }
                }
                assertTrue(worst <= EXACT, w + "x" + h + " levels " + levels + ": " + worst);
            }
        }
    }

    @Test
    void anImpulseHasThreeDetailsOfMagnitudeTwoToTheMinusJPerLevelAndAUnitEnergy() {
        int n = 64;
        int levels = 6;
        // An odd position, so both pair members are exercised: (33, 34) is odd in x and even in y at level 1.
        int px = 33;
        int py = 34;
        WaveletPyramid2D pyramid = forward(new Haar2d(levels), plane(n, n, (x, y) -> x == px && y == py ? 1 : 0),
                ImageChannel.G);

        for (int level = 1; level <= levels; level++) {
            int m = px >> level;
            int q = py >> level;
            double magnitude = Math.scalb(1.0, -level);
            // The pair rule d = (x0 - x1) / √2: positive when the impulse is in the even (left or top) half.
            double sx = ((px >> (level - 1)) & 1) == 0 ? 1 : -1;
            double sy = ((py >> (level - 1)) & 1) == 0 ? 1 : -1;
            for (Subband band : new Subband[] {Subband.LH, Subband.HL, Subband.HH}) {
                double expected = switch (band) {
                    case LH -> sy * magnitude;
                    case HL -> sx * magnitude;
                    default -> sx * sy * magnitude;
                };
                double[] subband = pyramid.subband(band, level);
                int width = n >> level;
                for (int i = 0; i < subband.length; i++) {
                    double want = i == q * width + m ? expected : 0;
                    assertEquals(want, subband[i], EXACT, band + " level " + level + " at " + i);
                }
            }
        }
        assertEquals(Math.scalb(1.0, -levels), pyramid.coefficient(Subband.LL, levels, 0, 0), EXACT);
        assertEquals(1, pyramid.energy(), 1e-12);
    }

    @Test
    void aDyadicVerticalStepHasDetailOnlyAtTheCoarsestLevelInHl() {
        int n = 32;
        WaveletPyramid2D pyramid = forward(new Haar2d(5), plane(n, n, (x, y) -> x < n / 2 ? 0 : 1), ImageChannel.R);

        for (int level = 1; level < 5; level++) {
            assertDetailZero(pyramid, level);
        }
        // Left dark, right bright: left minus right is negative, |sum| = (n/2 · n) / 2^5 = 16.
        assertAll(
                () -> assertEquals(-16, pyramid.coefficient(Subband.HL, 5, 0, 0), EXACT),
                () -> assertEquals(0, pyramid.coefficient(Subband.LH, 5, 0, 0), EXACT),
                () -> assertEquals(0, pyramid.coefficient(Subband.HH, 5, 0, 0), EXACT),
                () -> assertEquals(16, pyramid.coefficient(Subband.LL, 5, 0, 0), EXACT));
    }

    @Test
    void aStepOnANonDyadicBoundaryFirstShowsDetailAtTheLevelWhoseBlocksItSplits() {
        // Contract Section 8.9, c-step-02 at 64: boundary 20 = 4 · 5 splits no block of side 2 or 4, splits blocks of 8.
        int n = 64;
        WaveletPyramid2D vertical = forward(new Haar2d(6), plane(n, n, (x, y) -> x < 20 ? 0 : 1), ImageChannel.R);
        // c-step-03 at 64: a horizontal edge at y = 16 first splits the blocks of side 32, level 5 = log2 N - 1.
        WaveletPyramid2D horizontal = forward(new Haar2d(6), plane(n, n, (x, y) -> y < n / 4 ? 0 : 1),
                ImageChannel.R);

        assertDetailZero(vertical, 1);
        assertDetailZero(vertical, 2);
        assertTrue(maxAbs(vertical.subband(Subband.HL, 3)) > EXACT);
        assertEquals(0, maxAbs(vertical.subband(Subband.LH, 3)), EXACT, "a vertical edge has no LH response");
        for (int level = 1; level <= 4; level++) {
            assertDetailZero(horizontal, level);
        }
        assertTrue(maxAbs(horizontal.subband(Subband.LH, 5)) > EXACT);
        assertEquals(0, maxAbs(horizontal.subband(Subband.HL, 5)), EXACT, "a horizontal edge has no HL response");
    }

    @Test
    void aCheckerboardOfCellCHasDetailEnergyOnlyInHhAtLevelLog2CPlusOne() {
        int n = 32;
        for (int cell : new int[] {1, 2, 4, 8}) {
            WaveletPyramid2D pyramid = forward(new Haar2d(5),
                    plane(n, n, (x, y) -> ((int) x / cell + (int) y / cell) % 2), ImageChannel.B);
            int active = Integer.numberOfTrailingZeros(cell) + 1;
            for (int level = 1; level <= 5; level++) {
                if (level != active) {
                    assertDetailZero(pyramid, level);
                }
            }
            double total = n * n / 2.0;
            assertAll("cell " + cell,
                    () -> assertEquals(total, pyramid.energy(Subband.HH, active) + pyramid.energy(Subband.LL, 5), 1e-9),
                    () -> assertEquals(0, pyramid.energy(Subband.LH, active), EXACT),
                    () -> assertEquals(0, pyramid.energy(Subband.HL, active), EXACT),
                    // The final LL carries the mean: Σ f / 2^levels = (n² / 2) / 32.
                    () -> assertEquals(n * n / 2.0 / 32, pyramid.coefficient(Subband.LL, 5, 0, 0), EXACT));
        }
    }

    @Test
    void squareAndCircleBordersOnlyLightUpTheBlocksTheyCross() {
        int n = 64;
        // A square on dyadic borders (16 to 48) splits no block below side 32.
        ImagePlane square = plane(n, n, (x, y) -> x >= 16 && x < 48 && y >= 16 && y < 48 ? 1 : 0);
        double r = 20.5;
        ImagePlane circle = plane(n, n, (x, y) -> sq(x + 0.5 - 32) + sq(y + 0.5 - 32) <= r * r ? 1 : 0);
        WaveletPyramid2D squarePyramid = forward(new Haar2d(6), square, ImageChannel.R);
        WaveletPyramid2D circlePyramid = forward(new Haar2d(6), circle, ImageChannel.R);

        for (int level = 1; level <= 4; level++) {
            assertDetailZero(squarePyramid, level);
        }
        assertTrue(squarePyramid.energy(Subband.HH, 5) > 1, "the corners light up HH at level 5");
        // Locality: a detail coefficient is non zero only if its block holds both inside and outside pixels.
        int crossing = 0;
        for (int level = 1; level <= 6; level++) {
            int side = 1 << level;
            for (Subband band : new Subband[] {Subband.LH, Subband.HL, Subband.HH}) {
                for (int q = 0; q < n >> level; q++) {
                    for (int m = 0; m < n >> level; m++) {
                        boolean constant = constantBlock(circle, m * side, q * side, side);
                        double c = circlePyramid.coefficient(band, level, m, q);
                        if (constant) {
                            assertEquals(0, c, EXACT, band + " level " + level + " (" + m + ", " + q + ")");
                        } else if (Math.abs(c) > EXACT) {
                            crossing++;
                        }
                    }
                }
            }
        }
        assertTrue(crossing > 0);
        // At level 1 only blocks on the border are non constant: fewer than a quarter of the 3 · 32² details.
        assertTrue(nonZero(circlePyramid.subband(Subband.HH, 1)) + nonZero(circlePyramid.subband(Subband.HL, 1))
                + nonZero(circlePyramid.subband(Subband.LH, 1)) < 3 * 32 * 32 / 4);
    }

    @Test
    void eachChannelOfAMixedColorImageIsDecomposedOnItsOwn() {
        int n = 16;
        ImagePlane red = plane(n, n, (x, y) -> x < 8 ? 1 : 0);
        ImagePlane green = plane(n, n, (x, y) -> (x + y) / 30.0);
        ImagePlane blue = plane(n, n, (x, y) -> ((int) x + (int) y) % 2);
        ImagePlane alpha = plane(n, n, ColorSpace.LINEAR, (x, y) -> 0.5);
        Haar2d haar = new Haar2d(4);
        RgbaWaveletPyramid pyramid = ok(haar.forward(ok(RgbaImage.of(red, green, blue, alpha))));
        RgbaWaveletPyramid otherRed = ok(haar.forward(ok(RgbaImage.of(plane(n, n, (x, y) -> 0.25), green, blue,
                alpha))));

        assertAll(
                () -> assertEquals(forward(haar, red, ImageChannel.R), pyramid.r()),
                () -> assertEquals(forward(haar, green, ImageChannel.G), pyramid.g()),
                () -> assertEquals(forward(haar, blue, ImageChannel.B), pyramid.b()),
                () -> assertEquals(forward(haar, alpha, ImageChannel.A), pyramid.alpha()),
                () -> assertEquals(ColorSpace.SRGB, pyramid.colorSpace()),
                () -> assertEquals(ColorSpace.LINEAR, pyramid.alpha().sourceColorSpace()),
                () -> assertTrue(!pyramid.r().equals(otherRed.r())),
                () -> assertEquals(pyramid.g(), otherRed.g(), "a change to R leaves G untouched"),
                () -> assertEquals(pyramid.b(), otherRed.b()),
                () -> assertEquals(pyramid.alpha(), otherRed.alpha()));
    }

    @Test
    void theInverseIsExactUpToRoundingAndPreservesEnergyAtEverySizeAndDepth() {
        SplittableRandom random = new SplittableRandom(1490);
        for (int[] size : new int[][] {{2, 2}, {8, 8}, {32, 8}, {8, 32}, {64, 64}, {64, 4}}) {
            int w = size[0];
            int h = size[1];
            ImagePlane plane = plane(w, h, (x, y) -> random.nextDouble());
            double energy = 0;
            for (double s : plane.samples()) {
                energy += s * s;
            }
            int maxLevels = Math.min(6, Integer.numberOfTrailingZeros(Math.min(w, h)));
            for (int levels = 1; levels <= maxLevels; levels++) {
                Haar2d haar = new Haar2d(levels);
                WaveletPyramid2D pyramid = forward(haar, plane, ImageChannel.R);
                Inverse inverse = ok(haar.inverse(pyramid));
                double error = maxDifference(plane, inverse.plane()) + inverse.maxOvershoot();
                String label = w + "x" + h + " levels " + levels;
                double finalEnergy = energy;
                assertAll(label,
                        () -> assertTrue(error <= 1e-9, "round trip " + error),
                        () -> assertEquals(0.0, inverse.maxImaginary()),
                        () -> assertTrue(Math.abs(pyramid.energy() - finalEnergy) / finalEnergy <= 1e-9, "energy"),
                        () -> assertEquals(ColorSpace.SRGB, inverse.plane().colorSpace()));
            }
        }
    }

    @Test
    void silenceDecomposesToZerosAndInvertsToZeros() {
        Haar2d haar = new Haar2d(6);
        WaveletPyramid2D pyramid = forward(haar, plane(64, 64, (x, y) -> 0), ImageChannel.R);
        Inverse inverse = ok(haar.inverse(pyramid));

        assertAll(
                () -> assertArrayEquals(new double[64 * 64], pyramid.coefficients()),
                () -> assertEquals(0.0, pyramid.energy()),
                () -> assertArrayEquals(new double[64 * 64], inverse.plane().samples()),
                () -> assertEquals(0.0, inverse.maxOvershoot()));
    }

    @Test
    void sizesAndDepthsOutsideTheContractAreTypedRejectionsInAFixedOrder() {
        assertAll(
                () -> assertRejected(new Haar2d(1).forward(plane(3, 4, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertRejected(new Haar2d(1).forward(plane(5, 7, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertRejected(new Haar2d(4).forward(plane(48, 64, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertRejected(new Haar2d(1).forward(plane(1, 3, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                // Power of two is checked before the depth.
                () -> assertRejected(new Haar2d(9).forward(plane(63, 63, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertRejected(new Haar2d(0).forward(plane(8, 8, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(-1).forward(plane(8, 8, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(7).forward(plane(64, 64, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(Integer.MAX_VALUE).forward(plane(64, 64, (x, y) -> 0),
                        ImageChannel.R), VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(4).forward(plane(64, 8, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(1).forward(plane(1, 1, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(1).forward(plane(64, 1, (x, y) -> 0), ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                // The depth is checked before the alpha color space.
                () -> assertRejected(new Haar2d(7).forward(plane(8, 8, (x, y) -> 1), ImageChannel.A),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(3).forward(plane(8, 8, (x, y) -> 1), ImageChannel.A),
                        VisualRejectionReason.COLOR_SPACE_MISMATCH),
                () -> assertRejected(new Haar2d(6).forward(ok(RgbaImage.of(plane(32, 32, (x, y) -> 0),
                        plane(32, 32, (x, y) -> 0), plane(32, 32, (x, y) -> 0),
                        plane(32, 32, ColorSpace.LINEAR, (x, y) -> 1)))), VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(new Haar2d(2).forward(ok(RgbaImage.of(plane(12, 8, (x, y) -> 0),
                        plane(12, 8, (x, y) -> 0), plane(12, 8, (x, y) -> 0),
                        plane(12, 8, ColorSpace.LINEAR, (x, y) -> 1)))), VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertEquals(7, new Haar2d(7).levels()));
    }

    @Test
    void nullArgumentsThrowIllegalArgumentException() {
        Haar2d haar = new Haar2d(1);
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> haar.forward(null, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> haar.forward(plane(2, 2, (x, y) -> 0), null)),
                () -> assertThrows(IllegalArgumentException.class, () -> haar.forward((RgbaImage) null)),
                () -> assertThrows(IllegalArgumentException.class, () -> haar.inverse(null)));
    }

    @Test
    void theTransformIsBitIdenticalAcrossCallsAndStoresNoNegativeZero() {
        SplittableRandom random = new SplittableRandom(7);
        ImagePlane plane = plane(32, 16, (x, y) -> random.nextDouble() < 0.5 ? 0 : random.nextDouble());
        Haar2d haar = new Haar2d(4);
        WaveletPyramid2D first = forward(haar, plane, ImageChannel.R);
        WaveletPyramid2D second = forward(new Haar2d(4), plane, ImageChannel.R);
        // A pair (0, 0) gives d = 0.0, and a pair (x, x) gives d = +0.0, never -0.0.
        WaveletPyramid2D zeros = forward(haar, plane(32, 16, (x, y) -> 0.5), ImageChannel.R);

        assertAll(
                () -> assertEquals(first, second),
                () -> assertEquals(first.hashCode(), second.hashCode()),
                () -> assertArrayEquals(first.coefficients(), second.coefficients()),
                () -> assertTrue(Arrays.stream(zeros.coefficients())
                        .noneMatch(c -> Double.doubleToRawLongBits(c) == Double.doubleToRawLongBits(-0.0))),
                () -> assertTrue(Arrays.stream(ok(haar.inverse(first)).plane().samples())
                        .noneMatch(c -> Double.doubleToRawLongBits(c) == Double.doubleToRawLongBits(-0.0))));
    }

    @Test
    void anEditedPyramidInvertsCompletelyAndReportsItsOvershoot() {
        int n = 8;
        double[] coefficients = new double[n * n];
        coefficients[0] = 16;               // LL of level 3: a white plane would be 8; 16 doubles every sample
        WaveletPyramid2D doubled = ok(WaveletPyramid2D.of(n, n, 3, coefficients, ColorSpace.LINEAR, ImageChannel.G));
        Inverse inverse = ok(new Haar2d(1).inverse(doubled));

        assertAll(
                () -> assertEquals(1.0, inverse.maxOvershoot(), 1e-12),
                () -> assertTrue(Arrays.stream(inverse.plane().samples()).allMatch(s -> s == 1.0), "clamped"),
                () -> assertEquals(ColorSpace.LINEAR, inverse.plane().colorSpace()),
                () -> assertEquals(0.0, inverse.maxImaginary()));
    }

    @Test
    void droppingOneFineCoefficientChangesOnlyItsOwnBlockUnlikeADftBin() {
        int n = 16;
        SplittableRandom random = new SplittableRandom(11);
        ImagePlane plane = plane(n, n, (x, y) -> 0.25 + 0.5 * random.nextDouble());
        Haar2d haar = new Haar2d(4);
        WaveletPyramid2D pyramid = forward(haar, plane, ImageChannel.R);
        double[] edited = pyramid.coefficients();
        // HH of level 1 at (m, n) = (3, 5) sits at (8 + 3, 8 + 5) in the layout and covers pixels (6..7, 10..11).
        edited[(8 + 5) * n + 8 + 3] = 0;
        Inverse haarInverse = ok(haar.inverse(ok(WaveletPyramid2D.of(n, n, 4, edited, ColorSpace.SRGB,
                ImageChannel.R))));
        Dft2d dft = new Dft2d();
        Spectrum2D spectrum = ok(dft.forward(plane, ImageChannel.R));
        double[] re = spectrum.re();
        double[] im = spectrum.im();
        re[3] = 0;                          // bin (3, 0) and its mirror (13, 0)
        im[3] = 0;
        re[13] = 0;
        im[13] = 0;
        Inverse dftInverse = ok(dft.inverse(ok(Spectrum2D.of(n, n, re, im, ColorSpace.SRGB, ImageChannel.R))));

        assertAll(
                () -> assertEquals(4, changed(plane, haarInverse.plane()), "one 2x2 block"),
                () -> assertTrue(Math.abs(haarInverse.plane().sample(6, 10) - plane.sample(6, 10)) > 1e-6),
                () -> assertEquals(2, pyramid.supportPixels(1)),
                () -> assertTrue(changed(plane, dftInverse.plane()) > n * n / 2, "a bin spans the plane"));
    }

    private int changed(ImagePlane a, ImagePlane b) {
        int count = 0;
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                if (Math.abs(a.sample(x, y) - b.sample(x, y)) > 1e-12) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Section 6.2's basis, read directly: block sums weighted by {@code ±2^-level}, no recursion and no pairing. */
    private double reference(ImagePlane plane, Subband band, int level, int m, int n) {
        int side = 1 << level;
        int half = side / 2;
        double sum = 0;
        for (int dy = 0; dy < side; dy++) {
            for (int dx = 0; dx < side; dx++) {
                double sign = switch (band) {
                    case LL -> 1;
                    case HL -> dx < half ? 1 : -1;
                    case LH -> dy < half ? 1 : -1;
                    case HH -> (dx < half) == (dy < half) ? 1 : -1;
                };
                sum += sign * plane.sample(m * side + dx, n * side + dy);
            }
        }
        return sum / side;
    }

    private void assertDetailZero(WaveletPyramid2D pyramid, int level) {
        for (Subband band : new Subband[] {Subband.LH, Subband.HL, Subband.HH}) {
            assertEquals(0, maxAbs(pyramid.subband(band, level)), EXACT, band + " at level " + level);
        }
    }

    private boolean constantBlock(ImagePlane plane, int x0, int y0, int side) {
        double first = plane.sample(x0, y0);
        for (int y = y0; y < y0 + side; y++) {
            for (int x = x0; x < x0 + side; x++) {
                if (plane.sample(x, y) != first) {
                    return false;
                }
            }
        }
        return true;
    }

    private int nonZero(double[] values) {
        return (int) Arrays.stream(values).filter(v -> Math.abs(v) > EXACT).count();
    }

    private double maxAbs(double[] values) {
        return Arrays.stream(values).map(Math::abs).max().orElse(0);
    }

    private double maxDifference(ImagePlane a, ImagePlane b) {
        double worst = 0;
        for (int y = 0; y < a.height(); y++) {
            for (int x = 0; x < a.width(); x++) {
                worst = Math.max(worst, Math.abs(a.sample(x, y) - b.sample(x, y)));
            }
        }
        return worst;
    }

    private double sq(double v) {
        return v * v;
    }

    private WaveletPyramid2D forward(Haar2d haar, ImagePlane plane, ImageChannel channel) {
        return ok(haar.forward(plane, channel));
    }

    static ImagePlane plane(int w, int h, DoubleBinaryOperator sample) {
        return plane(w, h, ColorSpace.SRGB, sample);
    }

    static ImagePlane plane(int w, int h, ColorSpace colorSpace, DoubleBinaryOperator sample) {
        double[] samples = new double[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                samples[y * w + x] = sample.applyAsDouble(x, y);
            }
        }
        return ok(ImagePlane.of(w, h, samples, colorSpace));
    }

    private static void assertRejected(Result<?> result, VisualRejectionReason reason) {
        assertEquals(new Result.Rejected<>(new VisualRejection(reason)), result);
    }

    static <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError("rejected: " + rejected);
        };
    }
}
