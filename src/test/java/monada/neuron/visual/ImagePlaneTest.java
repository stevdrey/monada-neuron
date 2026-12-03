package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Issue #147: the bounds, layout, immutability and conversions of {@link ImagePlane} (contract Sections 3.3, 5, 7). */
class ImagePlaneTest {

    @Test
    void samplesAreRowMajorWithStrideWidthOnARectangle() {
        double[] samples = {0.0, 0.1, 0.2, 0.3, 0.4, 0.5};
        ImagePlane plane = ok(ImagePlane.of(3, 2, samples, ColorSpace.SRGB));

        assertAll(
                () -> assertEquals(3, plane.width()),
                () -> assertEquals(2, plane.height()),
                () -> assertEquals(ColorSpace.SRGB, plane.colorSpace()),
                () -> assertEquals(0.1, plane.sample(1, 0)),
                () -> assertEquals(0.3, plane.sample(0, 1)),
                () -> assertEquals(0.5, plane.sample(2, 1)),
                () -> assertArrayEquals(samples, plane.samples()));
    }

    @Test
    void sizesOutsideOneToSixtyFourAreRejectedBeforeTheSamplesAreChecked() {
        for (int[] size : new int[][] {{0, 1}, {1, 0}, {-3, 2}, {65, 1}, {1, 65}, {Integer.MIN_VALUE, 1}}) {
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                    rejection(ImagePlane.of(size[0], size[1], new double[] {Double.NaN}, ColorSpace.LINEAR)),
                    size[0] + "x" + size[1]);
        }
        assertTrue(ImagePlane.of(64, 64, new double[64 * 64], ColorSpace.LINEAR) instanceof Result.Ok<ImagePlane>);
        assertTrue(ImagePlane.of(1, 64, new double[64], ColorSpace.LINEAR) instanceof Result.Ok<ImagePlane>);
    }

    @Test
    void malformedInputThrows() {
        assertThrows(IllegalArgumentException.class, () -> ImagePlane.of(1, 1, null, ColorSpace.SRGB));
        assertThrows(IllegalArgumentException.class, () -> ImagePlane.of(1, 1, new double[1], null));
        assertThrows(IllegalArgumentException.class, () -> ImagePlane.of(2, 2, new double[3], ColorSpace.SRGB));
        assertThrows(IllegalArgumentException.class, () -> ImagePlane.of(2, 2, new double[5], ColorSpace.SRGB));
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                -Double.MIN_VALUE, -1e-9, Math.nextUp(1.0), 2, 255}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ImagePlane.of(2, 1, new double[] {0.5, bad}, ColorSpace.LINEAR), String.valueOf(bad));
        }
    }

    @Test
    void theEndsOfTheUnitIntervalAreValidAndNegativeZeroIsStoredAsPositiveZero() {
        ImagePlane plane = ok(ImagePlane.of(3, 1, new double[] {0.0, 1.0, -0.0}, ColorSpace.LINEAR));

        assertEquals(0L, Double.doubleToRawLongBits(plane.sample(2, 0)));
        assertEquals(ok(ImagePlane.of(3, 1, new double[] {0.0, 1.0, 0.0}, ColorSpace.LINEAR)), plane);
    }

    @Test
    void noCallerCanReachTheStoredSamples() {
        double[] samples = {0.25, 0.75};
        ImagePlane plane = ok(ImagePlane.of(2, 1, samples, ColorSpace.SRGB));
        samples[0] = 0.9;
        double[] out = plane.samples();
        out[1] = 0.1;

        assertEquals(0.25, plane.sample(0, 0), "the input array is copied");
        assertEquals(0.75, plane.sample(1, 0), "the output array is a copy");
    }

    @Test
    void readsOutsideThePlaneThrow() {
        ImagePlane plane = ok(ImagePlane.of(3, 2, new double[6], ColorSpace.SRGB));
        assertThrows(IndexOutOfBoundsException.class, () -> plane.sample(3, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> plane.sample(0, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> plane.sample(-1, 0));
    }

    @Test
    void conversionsApplyTheTransferFunctionPerSampleAndTagTheResult() {
        double[] values = {0.0, 0.02, 0.04045, 0.5, 128 / 255.0, 1.0};
        ImagePlane srgb = ok(ImagePlane.of(3, 2, values, ColorSpace.SRGB));

        ImagePlane linear = srgb.toLinear();
        ImagePlane back = linear.toSrgb();

        assertEquals(ColorSpace.LINEAR, linear.colorSpace());
        assertEquals(ColorSpace.SRGB, back.colorSpace());
        assertEquals(3, linear.width());
        assertEquals(2, linear.height());
        for (int i = 0; i < values.length; i++) {
            assertEquals(SrgbCodec.toLinear(values[i]), linear.samples()[i], "sample " + i);
            assertEquals(values[i], back.samples()[i], 1e-12, "sample " + i);
        }
        assertArrayEquals(values, srgb.samples(), "the source plane is unchanged");
    }

    @Test
    void aConversionToTheSameColorSpaceReturnsThePlaneItself() {
        ImagePlane srgb = ok(ImagePlane.of(1, 1, new double[] {0.5}, ColorSpace.SRGB));
        ImagePlane linear = ok(ImagePlane.of(1, 1, new double[] {0.5}, ColorSpace.LINEAR));

        assertSame(srgb, srgb.toSrgb());
        assertSame(linear, linear.toLinear());
    }

    @Test
    void equalityIsOnSizeColorSpaceAndSamples() {
        double[] six = {0.1, 0.2, 0.3, 0.4, 0.5, 0.6};
        ImagePlane plane = ok(ImagePlane.of(3, 2, six, ColorSpace.SRGB));

        assertEquals(plane, ok(ImagePlane.of(3, 2, six.clone(), ColorSpace.SRGB)));
        assertEquals(plane.hashCode(), ok(ImagePlane.of(3, 2, six.clone(), ColorSpace.SRGB)).hashCode());
        assertNotEquals(plane, ok(ImagePlane.of(2, 3, six, ColorSpace.SRGB)), "same samples, other shape");
        assertNotEquals(plane, ok(ImagePlane.of(3, 2, six, ColorSpace.LINEAR)), "same samples, other color space");
        assertNotEquals(plane, plane.toLinear());
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError(rejected.toString());
        };
    }

    private VisualRejectionReason rejection(Result<?> result) {
        return switch (result) {
            case Result.Ok<?> ok -> throw new AssertionError("expected a rejection, got " + ok);
            case Result.Rejected<?>(VisualRejection rejection) -> rejection.reason();
        };
    }
}
