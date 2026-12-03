package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #147: the transfer functions and the 8 bit codec of contract {@code visual-geometry/1} Section 5, against the
 * tolerance rows of Section 9.2 and hand computed channel fixtures.
 */
class SrgbCodecTest {

    /** Section 9.2: transfer function round trip in doubles, sRGB first. */
    private static final double SRGB_FIRST_TOLERANCE = 1e-12;

    /** Section 9.2: transfer function round trip in doubles, linear first. */
    private static final double LINEAR_FIRST_TOLERANCE = 1e-8;

    private static final double LINEAR_BREAKPOINT = 0.04045 / 12.92;

    @Test
    void everyByteSurvivesSrgbToLinearToSrgbUnchanged() {
        for (int v = 0; v <= 255; v++) {
            double linear = SrgbCodec.toLinear(v / 255.0);
            assertEquals(v, SrgbCodec.toByte(SrgbCodec.toSrgb(linear)), "byte " + v);
        }
    }

    @Test
    void everyByteSurvivesADecodeThroughLinearAndEncodeInEveryChannel() {
        // A 16x16 image holds each of the 256 byte values once per channel, each channel in a different order.
        byte[] bytes = new byte[16 * 16 * 4];
        for (int i = 0; i < 256; i++) {
            bytes[4 * i] = (byte) i;
            bytes[4 * i + 1] = (byte) (255 - i);
            bytes[4 * i + 2] = (byte) (i * 7 + 3);
            bytes[4 * i + 3] = (byte) (i * 11 + 5);
        }
        RgbaImage decoded = ok(SrgbCodec.decode(bytes, 16, 16));

        assertArrayEquals(bytes, SrgbCodec.encode(decoded), "no conversion");
        assertArrayEquals(bytes, SrgbCodec.encode(decoded.toLinear()), "through linear, encoded from linear");
        assertArrayEquals(bytes, SrgbCodec.encode(decoded.toLinear().toSrgb()), "through linear and back");
    }

    @Test
    void srgbFirstRoundTripStaysWithinOneETwelve() {
        double worst = 0;
        for (double c : srgbFirstSamples()) {
            worst = Math.max(worst, Math.abs(SrgbCodec.toSrgb(SrgbCodec.toLinear(c)) - c));
        }
        assertTrue(worst <= SRGB_FIRST_TOLERANCE, "worst error " + worst);
    }

    @Test
    void linearFirstRoundTripStaysWithinOneEEightIncludingTheBreakpointWindow() {
        double worst = 0;
        double worstInWindow = 0;
        for (double c : linearFirstSamples()) {
            double error = Math.abs(SrgbCodec.toLinear(SrgbCodec.toSrgb(c)) - c);
            worst = Math.max(worst, error);
            if (c >= LINEAR_BREAKPOINT && c <= LINEAR_BREAKPOINT + 1e-8) {
                worstInWindow = Math.max(worstInWindow, error);
            }
        }
        assertTrue(worst <= LINEAR_FIRST_TOLERANCE, "worst error " + worst);
        // The window is where the branch step lives; it must have been sampled and must have shown the step.
        assertTrue(worstInWindow > SRGB_FIRST_TOLERANCE,
                "the breakpoint window must show the branch step, worst " + worstInWindow);
    }

    @Test
    void theTwoBranchesMissEachOtherByAboutTwoPointThreeThreeENineAtTheBreakpoint() {
        double powerBranch = StrictMath.pow((0.04045 + 0.055) / 1.055, 2.4);
        double step = powerBranch - LINEAR_BREAKPOINT;
        assertTrue(step > 2.3e-9 && step < 2.4e-9, "step " + step);
        // The breakpoint itself takes the linear branch on the way in and on the way out.
        assertEquals(LINEAR_BREAKPOINT, SrgbCodec.toLinear(0.04045));
        assertEquals(12.92 * LINEAR_BREAKPOINT, SrgbCodec.toSrgb(LINEAR_BREAKPOINT));
    }

    @Test
    void handComputedValuesMatch() {
        assertAll(
                () -> assertEquals(0.0, SrgbCodec.toLinear(0)),
                () -> assertEquals(1.0, SrgbCodec.toLinear(1)),
                () -> assertEquals(0.0, SrgbCodec.toSrgb(0)),
                () -> assertEquals(1.0, SrgbCodec.toSrgb(1), 1e-15),
                // 10 / 255 is below the breakpoint: the linear branch, exactly.
                () -> assertEquals(10 / 255.0 / 12.92, SrgbCodec.toLinear(10 / 255.0)),
                // sRGB 128 is about 0.216 in linear light, not 0.5 (truth table 2 of Section 2.3).
                () -> assertEquals(0.2158605, SrgbCodec.toLinear(128 / 255.0), 1e-7),
                // The gamma midpoint: half the linear light encodes to sRGB byte 188, not 128.
                () -> assertEquals(0.7353570, SrgbCodec.toSrgb(0.5), 1e-7),
                () -> assertEquals(188, SrgbCodec.toByte(SrgbCodec.toSrgb(0.5))),
                () -> assertEquals(128, SrgbCodec.toByte(0.5), "ties round up: floor(127.5 + 0.5)"),
                () -> assertEquals(1, SrgbCodec.toByte(0.5 / 255), "ties round up at the bottom too"),
                () -> assertEquals(0, SrgbCodec.toByte(0.49 / 255)),
                () -> assertEquals(255, SrgbCodec.toByte(1)));
    }

    @Test
    void outputsStayInTheUnitIntervalAndTheDecodingFunctionIsStrictlyIncreasingOnBytes() {
        double previous = -1;
        for (int v = 0; v <= 255; v++) {
            double linear = SrgbCodec.toLinear(v / 255.0);
            assertTrue(linear > previous, "byte " + v);
            previous = linear;
        }
        for (double c : linearFirstSamples()) {
            double srgb = SrgbCodec.toSrgb(c);
            assertTrue(srgb >= 0 && srgb <= 1, "toSrgb(" + c + ") = " + srgb);
        }
    }

    @Test
    void negativeZeroComesBackAsPositiveZero() {
        assertEquals(0L, Double.doubleToRawLongBits(SrgbCodec.toLinear(-0.0)));
        assertEquals(0L, Double.doubleToRawLongBits(SrgbCodec.toSrgb(-0.0)));
        assertEquals(0, SrgbCodec.toByte(-0.0));
    }

    @Test
    void scalarFunctionsRejectValuesOutsideTheUnitInterval() {
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                -Double.MIN_VALUE, -1e-12, Math.nextUp(1.0), 255}) {
            assertAll(String.valueOf(bad),
                    () -> assertThrows(IllegalArgumentException.class, () -> SrgbCodec.toLinear(bad)),
                    () -> assertThrows(IllegalArgumentException.class, () -> SrgbCodec.toSrgb(bad)),
                    () -> assertThrows(IllegalArgumentException.class, () -> SrgbCodec.toByte(bad)));
        }
    }

    @Test
    void decodeKeepsChannelOrderAndPixelAlignmentOnARectangle() {
        // 3 wide, 2 high; every (x, y, channel) has its own byte, so any swapped channel or misplaced pixel shows.
        int width = 3;
        int height = 2;
        byte[] bytes = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                for (int c = 0; c < 4; c++) {
                    bytes[4 * (y * width + x) + c] = (byte) (60 * c + 10 * y + x);
                }
            }
        }
        RgbaImage image = ok(SrgbCodec.decode(bytes, width, height));

        assertEquals(width, image.width());
        assertEquals(height, image.height());
        ImagePlane[] planes = {image.r(), image.g(), image.b(), image.alpha()};
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                for (int c = 0; c < 4; c++) {
                    assertEquals((60 * c + 10 * y + x) / 255.0, planes[c].sample(x, y),
                            "channel " + c + " at (" + x + ", " + y + ")");
                }
            }
        }
        // Row major with stride width: (2, 1) is index 5.
        assertEquals((10 + 2) / 255.0, image.r().samples()[5]);
    }

    @Test
    void decodeGivesSrgbColorAndLinearStraightAlphaAndNeverLinearizes() {
        byte[] bytes = {(byte) 128, 10, (byte) 255, (byte) 128};
        RgbaImage image = ok(SrgbCodec.decode(bytes, 1, 1));

        assertEquals(ColorSpace.SRGB, image.colorSpace());
        assertEquals(ColorSpace.SRGB, image.r().colorSpace());
        assertEquals(ColorSpace.LINEAR, image.alpha().colorSpace());
        assertEquals(128 / 255.0, image.r().sample(0, 0), "stored sRGB, not linearized");
        assertEquals(10 / 255.0, image.g().sample(0, 0));
        assertEquals(1.0, image.b().sample(0, 0), "not premultiplied by alpha");
        assertEquals(128 / 255.0, image.alpha().sample(0, 0), "alpha decoded as stored");
    }

    @Test
    void transparentPixelsKeepTheirColorThroughDecodeConversionAndEncode() {
        // Transparent white, transparent black, the smallest non zero alpha, half alpha red.
        byte[] bytes = {
                (byte) 255, (byte) 255, (byte) 255, 0,
                0, 0, 0, 0,
                (byte) 255, (byte) 255, (byte) 255, 1,
                (byte) 255, 0, 0, (byte) 128};
        RgbaImage image = ok(SrgbCodec.decode(bytes, 2, 2));

        assertEquals(1.0, image.r().sample(0, 0), "alpha 0 does not erase the color");
        assertEquals(0.0, image.alpha().sample(0, 0));
        assertArrayEquals(bytes, SrgbCodec.encode(image));
        assertArrayEquals(bytes, SrgbCodec.encode(image.toLinear()));
        assertSame(image.alpha(), image.toLinear().alpha(), "conversions never touch alpha");
    }

    @Test
    void encodeOfALinearImageConvertsColorButNotAlpha() {
        ImagePlane half = ok(ImagePlane.of(1, 1, new double[] {0.5}, ColorSpace.LINEAR));
        RgbaImage linear = ok(RgbaImage.of(half, half, half, half));

        byte[] bytes = SrgbCodec.encode(linear);

        assertArrayEquals(new byte[] {(byte) 188, (byte) 188, (byte) 188, (byte) 128}, bytes);
    }

    @Test
    void decodeChecksTheSizeBeforeTheLength() {
        for (int[] size : new int[][] {{0, 1}, {1, 0}, {-1, 4}, {65, 1}, {1, 65}, {Integer.MAX_VALUE, 2}}) {
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                    rejection(SrgbCodec.decode(new byte[3], size[0], size[1])),
                    size[0] + "x" + size[1]);
        }
        assertTrue(SrgbCodec.decode(new byte[64 * 64 * 4], 64, 64) instanceof Result.Ok<RgbaImage>);
    }

    @Test
    void decodeAndEncodeRejectMalformedInput() {
        assertThrows(IllegalArgumentException.class, () -> SrgbCodec.decode(null, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SrgbCodec.decode(new byte[3], 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SrgbCodec.decode(new byte[5], 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SrgbCodec.decode(new byte[8], 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SrgbCodec.encode(null));
    }

    @Test
    void decodeAndEncodeShareNoArrayWithTheCaller() {
        byte[] bytes = {1, 2, 3, 4};
        RgbaImage image = ok(SrgbCodec.decode(bytes, 1, 1));
        bytes[0] = 99;
        assertEquals(1 / 255.0, image.r().sample(0, 0), "the input is not kept");

        byte[] first = SrgbCodec.encode(image);
        byte[] second = SrgbCodec.encode(image);
        assertNotSame(first, second);
        first[0] = 77;
        assertArrayEquals(new byte[] {1, 2, 3, 4}, SrgbCodec.encode(image), "the output is a fresh array");
        assertNotEquals(first[0], second[0]);
    }

    /** Every byte value, a dense grid, both sides of the sRGB breakpoint and the ends. */
    private List<Double> srgbFirstSamples() {
        List<Double> samples = new ArrayList<>();
        for (int v = 0; v <= 255; v++) {
            samples.add(v / 255.0);
        }
        for (int i = 0; i <= 100_000; i++) {
            samples.add(i / 100_000.0);
        }
        double c = 0.04045;
        for (int i = 0; i < 64; i++) {
            samples.add(c);
            samples.add(0.04045 - (c - 0.04045));
            c = Math.nextUp(c);
        }
        samples.add(Double.MIN_VALUE);
        samples.add(Math.nextDown(1.0));
        return samples;
    }

    /** A dense grid, 1001 points over the breakpoint window {@code [b, b + 1e-8]}, its neighbours and the ends. */
    private List<Double> linearFirstSamples() {
        List<Double> samples = new ArrayList<>();
        for (int i = 0; i <= 100_000; i++) {
            samples.add(i / 100_000.0);
        }
        for (int i = 0; i <= 1000; i++) {
            samples.add(LINEAR_BREAKPOINT + i * 1e-11);
        }
        double c = LINEAR_BREAKPOINT;
        for (int i = 0; i < 64; i++) {
            samples.add(c);
            samples.add(Math.max(0, LINEAR_BREAKPOINT - (c - LINEAR_BREAKPOINT)));
            c = Math.nextUp(c);
        }
        samples.add(Double.MIN_VALUE);
        samples.add(Math.nextDown(1.0));
        return samples;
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
