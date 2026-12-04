package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #148: the bounds, layout, provenance, units and immutability of {@link Spectrum2D}, and the checks of
 * {@link Inverse} and {@link RgbaSpectrum} (contract Sections 3.3, 6.1 and 7).
 */
class Spectrum2DTest {

    @Test
    void binsAreRowMajorInFrequencyWithDcFirstAndKeepTheirProvenance() {
        double[] re = {1, 2, 3, 4, 5, 6};
        double[] im = {0, -1, 0.5, 0, 0, 2};
        Spectrum2D spectrum = ok(Spectrum2D.of(3, 2, re, im, ColorSpace.SRGB, ImageChannel.G));

        assertAll(
                () -> assertEquals(3, spectrum.width()),
                () -> assertEquals(2, spectrum.height()),
                () -> assertEquals(SpatialBasis.DFT2D, spectrum.basis()),
                () -> assertEquals(ColorSpace.SRGB, spectrum.sourceColorSpace()),
                () -> assertEquals(ImageChannel.G, spectrum.sourceChannel()),
                () -> assertEquals(1, spectrum.re(0, 0)),
                () -> assertEquals(-1, spectrum.im(1, 0)),
                () -> assertEquals(4, spectrum.re(0, 1)),
                () -> assertEquals(2, spectrum.im(2, 1)),
                () -> assertEquals(StrictMath.hypot(6, 2), spectrum.magnitude(2, 1)),
                () -> assertEquals(12.0, spectrum.coefficientBound()),
                () -> assertArrayEquals(re, spectrum.re()),
                () -> assertArrayEquals(im, spectrum.im()),
                () -> assertTrue(spectrum.toString().contains("DFT2D")),
                () -> assertTrue(spectrum.toString().contains("channel G")));
    }

    @Test
    void signedCyclesAndSelfConjugateBinsFollowTheSizeParity() {
        Spectrum2D even = ok(Spectrum2D.of(8, 4, new double[32], new double[32], ColorSpace.LINEAR, ImageChannel.R));
        Spectrum2D odd = ok(Spectrum2D.of(5, 3, new double[15], new double[15], ColorSpace.LINEAR, ImageChannel.R));

        assertAll(
                () -> assertEquals(0, even.horizontalCycles(0)),
                () -> assertEquals(3, even.horizontalCycles(3)),
                () -> assertEquals(4, even.horizontalCycles(4), "Nyquist is +W / 2"),
                () -> assertEquals(-3, even.horizontalCycles(5)),
                () -> assertEquals(-1, even.horizontalCycles(7)),
                () -> assertEquals(2, even.verticalCycles(2)),
                () -> assertEquals(-1, even.verticalCycles(3)),
                () -> assertEquals(2, odd.horizontalCycles(2)),
                () -> assertEquals(-2, odd.horizontalCycles(3)),
                () -> assertEquals(-1, odd.verticalCycles(2)),
                () -> assertTrue(even.isSelfConjugate(0, 0)),
                () -> assertTrue(even.isSelfConjugate(4, 0)),
                () -> assertTrue(even.isSelfConjugate(0, 2)),
                () -> assertTrue(even.isSelfConjugate(4, 2)),
                () -> assertFalse(even.isSelfConjugate(1, 0)),
                () -> assertFalse(even.isSelfConjugate(4, 1)),
                () -> assertTrue(odd.isSelfConjugate(0, 0)),
                () -> assertFalse(odd.isSelfConjugate(2, 0)),
                () -> assertFalse(odd.isSelfConjugate(0, 1)));
        assertThrows(IndexOutOfBoundsException.class, () -> even.horizontalCycles(8));
        assertThrows(IndexOutOfBoundsException.class, () -> even.verticalCycles(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> even.re(8, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> even.im(0, 4));
        assertThrows(IndexOutOfBoundsException.class, () -> even.phase(-1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> even.isSelfConjugate(0, 4));
    }

    @Test
    void sizesOutsideOneToSixtyFourAreRejectedBeforeTheArraysAreChecked() {
        for (int[] size : new int[][] {{0, 1}, {1, 0}, {-1, 4}, {65, 1}, {1, 65}, {Integer.MAX_VALUE, 1},
                {Integer.MIN_VALUE, Integer.MIN_VALUE}}) {
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                    rejection(Spectrum2D.of(size[0], size[1], new double[] {Double.NaN}, new double[0],
                            ColorSpace.LINEAR, ImageChannel.R)), size[0] + "x" + size[1]);
        }
        assertTrue(Spectrum2D.of(64, 64, new double[4096], new double[4096], ColorSpace.LINEAR, ImageChannel.R)
                instanceof Result.Ok<Spectrum2D>);
    }

    @Test
    void anAlphaSpectrumMustDescribeLinearSamples() {
        assertEquals(VisualRejectionReason.COLOR_SPACE_MISMATCH,
                rejection(Spectrum2D.of(1, 1, new double[1], new double[1], ColorSpace.SRGB, ImageChannel.A)));
    }

    @Test
    void malformedPartsThrowIncludingAnyPartAboveTheCoefficientBound() {
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(1, 1, null, new double[1], ColorSpace.LINEAR, ImageChannel.R));
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(1, 1, new double[1], null, ColorSpace.LINEAR, ImageChannel.R));
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(1, 1, new double[1], new double[1], null, ImageChannel.R));
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(1, 1, new double[1], new double[1], ColorSpace.LINEAR, null));
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(2, 2, new double[4], new double[3], ColorSpace.LINEAR, ImageChannel.R));
        assertThrows(IllegalArgumentException.class,
                () -> Spectrum2D.of(2, 2, new double[5], new double[4], ColorSpace.LINEAR, ImageChannel.R));
        double bound = 2.0 * 2 * 2;
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Double.MAX_VALUE, -Double.MAX_VALUE, Math.nextUp(bound), -Math.nextUp(bound), 1e300}) {
            assertThrows(IllegalArgumentException.class,
                    () -> Spectrum2D.of(2, 2, new double[] {0, 0, bad, 0}, new double[4], ColorSpace.LINEAR,
                            ImageChannel.R), "re " + bad);
            assertThrows(IllegalArgumentException.class,
                    () -> Spectrum2D.of(2, 2, new double[4], new double[] {0, bad, 0, 0}, ColorSpace.LINEAR,
                            ImageChannel.R), "im " + bad);
        }
        assertTrue(Spectrum2D.of(2, 2, new double[] {bound, -bound, 0, 0}, new double[] {-bound, 0, 0, bound},
                ColorSpace.LINEAR, ImageChannel.R) instanceof Result.Ok<Spectrum2D>, "the bound itself is valid");
    }

    @Test
    void theArraysAreCopiedInAndOutAndNegativeZeroIsStoredAsPositiveZero() {
        double[] re = {1, -0.0};
        double[] im = {-0.0, 2};
        Spectrum2D spectrum = ok(Spectrum2D.of(2, 1, re, im, ColorSpace.LINEAR, ImageChannel.B));
        re[0] = 3;
        im[1] = 3;
        spectrum.re()[0] = 3;
        spectrum.im()[1] = 3;

        assertAll(
                () -> assertEquals(1, spectrum.re(0, 0)),
                () -> assertEquals(2, spectrum.im(1, 0)),
                () -> assertEquals(0L, Double.doubleToRawLongBits(spectrum.re(1, 0))),
                () -> assertEquals(0L, Double.doubleToRawLongBits(spectrum.im(0, 0))));
    }

    @Test
    void equalityCoversSizeValuesColorSpaceAndChannel() {
        Spectrum2D base = ok(Spectrum2D.of(2, 1, new double[] {1, 0}, new double[2], ColorSpace.LINEAR,
                ImageChannel.R));

        assertAll(
                () -> assertEquals(base, ok(Spectrum2D.of(2, 1, new double[] {1, -0.0}, new double[2],
                        ColorSpace.LINEAR, ImageChannel.R))),
                () -> assertEquals(base.hashCode(), ok(Spectrum2D.of(2, 1, new double[] {1, 0}, new double[2],
                        ColorSpace.LINEAR, ImageChannel.R)).hashCode()),
                () -> assertNotEquals(base, ok(Spectrum2D.of(1, 2, new double[] {1, 0}, new double[2],
                        ColorSpace.LINEAR, ImageChannel.R))),
                () -> assertNotEquals(base, ok(Spectrum2D.of(2, 1, new double[] {1, 0}, new double[2],
                        ColorSpace.SRGB, ImageChannel.R))),
                () -> assertNotEquals(base, ok(Spectrum2D.of(2, 1, new double[] {1, 0}, new double[2],
                        ColorSpace.LINEAR, ImageChannel.G))),
                () -> assertNotEquals(base, ok(Spectrum2D.of(2, 1, new double[] {1, 0}, new double[] {0, 1},
                        ColorSpace.LINEAR, ImageChannel.R))));
    }

    @Test
    void anInverseNeedsAPlaneAndFiniteNonNegativeDiagnostics() {
        ImagePlane plane = ok(ImagePlane.of(1, 1, new double[] {0.5}, ColorSpace.LINEAR));

        assertEquals(0L, Double.doubleToRawLongBits(new Inverse(plane, -0.0, -0.0).maxOvershoot()));
        assertThrows(IllegalArgumentException.class, () -> new Inverse(null, 0, 0));
        for (double bad : new double[] {-1e-300, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new Inverse(plane, bad, 0), "overshoot " + bad);
            assertThrows(IllegalArgumentException.class, () -> new Inverse(plane, 0, bad), "imaginary " + bad);
        }
    }

    @Test
    void anRgbaSpectrumNeedsTheFourNamedChannelsOfOneSizeAndOneColorSpace() {
        Spectrum2D r = spectrum(2, ColorSpace.SRGB, ImageChannel.R);
        Spectrum2D g = spectrum(2, ColorSpace.SRGB, ImageChannel.G);
        Spectrum2D b = spectrum(2, ColorSpace.SRGB, ImageChannel.B);
        Spectrum2D a = spectrum(2, ColorSpace.LINEAR, ImageChannel.A);

        assertEquals(ColorSpace.SRGB, new RgbaSpectrum(r, g, b, a).colorSpace());
        assertThrows(IllegalArgumentException.class, () -> new RgbaSpectrum(null, g, b, a));
        assertThrows(IllegalArgumentException.class, () -> new RgbaSpectrum(g, r, b, a), "channels swapped");
        assertThrows(IllegalArgumentException.class,
                () -> new RgbaSpectrum(r, g, spectrum(4, ColorSpace.SRGB, ImageChannel.B), a), "sizes differ");
        assertThrows(IllegalArgumentException.class,
                () -> new RgbaSpectrum(r, spectrum(2, ColorSpace.LINEAR, ImageChannel.G), b, a), "color spaces");
    }

    private Spectrum2D spectrum(int n, ColorSpace colorSpace, ImageChannel channel) {
        return ok(Spectrum2D.of(n, n, new double[n * n], new double[n * n], colorSpace, channel));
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
