package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import static monada.neuron.visual.Haar2dTest.ok;
import static monada.neuron.visual.Haar2dTest.plane;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #149: the {@link WaveletPyramid2D} value (layout, subband addressing, scale, provenance, bounds, copies) and
 * {@link RgbaWaveletPyramid}.
 */
class WaveletPyramid2DTest {

    @Test
    void subbandsAreAddressedByLevelOrientationAndPositionInTheMallatLayout() {
        // 8x4, two levels: level 1 subbands are 4x2, level 2 subbands 2x1. Coefficient i holds i / 4, within the bound 8.
        int w = 8;
        int h = 4;
        double[] coefficients = new double[w * h];
        for (int i = 0; i < coefficients.length; i++) {
            coefficients[i] = i / 4.0;
        }
        WaveletPyramid2D pyramid = ok(WaveletPyramid2D.of(w, h, 2, coefficients, ColorSpace.SRGB, ImageChannel.R));

        assertAll(
                () -> assertEquals(4, pyramid.subbandWidth(1)),
                () -> assertEquals(2, pyramid.subbandHeight(1)),
                () -> assertEquals(2, pyramid.subbandWidth(2)),
                () -> assertEquals(1, pyramid.subbandHeight(2)),
                () -> assertEquals(2, pyramid.supportPixels(1)),
                () -> assertEquals(4, pyramid.supportPixels(2)),
                // Level 1: HL top right (x 4..7, y 0..1), LH bottom left (x 0..3, y 2..3), HH bottom right.
                () -> assertArrayEquals(quarters(4, 5, 6, 7, 12, 13, 14, 15), pyramid.subband(Subband.HL, 1)),
                () -> assertArrayEquals(quarters(16, 17, 18, 19, 24, 25, 26, 27), pyramid.subband(Subband.LH, 1)),
                () -> assertArrayEquals(quarters(20, 21, 22, 23, 28, 29, 30, 31), pyramid.subband(Subband.HH, 1)),
                // Level 2 inside the top left 4x2: LL (0, 1), HL (2, 3), LH (8, 9), HH (10, 11).
                () -> assertArrayEquals(quarters(0, 1), pyramid.subband(Subband.LL, 2)),
                () -> assertArrayEquals(quarters(2, 3), pyramid.subband(Subband.HL, 2)),
                () -> assertArrayEquals(quarters(8, 9), pyramid.subband(Subband.LH, 2)),
                () -> assertArrayEquals(quarters(10, 11), pyramid.subband(Subband.HH, 2)),
                () -> assertEquals(29 / 4.0, pyramid.coefficient(Subband.HH, 1, 1, 1)),
                () -> assertEquals(1 / 16.0, pyramid.energy(Subband.LL, 2)),
                () -> assertEquals(sumOfSquares(coefficients), pyramid.energy()));
    }

    @Test
    void aForwardPyramidHasItsProvenanceAndAWhitePlaneReachesHalfTheBound() {
        WaveletPyramid2D white = ok(new Haar2d(6).forward(plane(64, 64, (x, y) -> 1), ImageChannel.B));

        assertAll(
                () -> assertEquals(SpatialBasis.HAAR2D, white.basis()),
                () -> assertEquals(ColorSpace.SRGB, white.sourceColorSpace()),
                () -> assertEquals(ImageChannel.B, white.sourceChannel()),
                () -> assertEquals(6, white.levels()),
                () -> assertEquals(128.0, white.coefficientBound()),
                () -> assertEquals(64.0, white.coefficient(Subband.LL, 6, 0, 0), 1e-12),
                () -> assertTrue(white.toString().contains("HAAR2D")));
    }

    @Test
    void outOfRangeAddressesThrow() {
        WaveletPyramid2D pyramid = ok(new Haar2d(2).forward(plane(8, 8, (x, y) -> 0.5), ImageChannel.R));

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> pyramid.subband(Subband.LL, 1),
                        "LL is stored at the coarsest level only"),
                () -> assertThrows(IllegalArgumentException.class, () -> pyramid.coefficient(null, 1, 0, 0)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.subband(Subband.HH, 0)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.subband(Subband.HH, 3)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.coefficient(Subband.HL, 1, 4, 0)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.coefficient(Subband.HL, 2, 0, -1)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.supportPixels(3)),
                () -> assertThrows(IndexOutOfBoundsException.class, () -> pyramid.subbandWidth(0)));
    }

    @Test
    void theFactoryRejectsInTheDocumentedOrderAndThrowsForMalformedArrays() {
        double[] four = new double[16];
        assertAll(
                () -> assertRejected(WaveletPyramid2D.of(0, 4, 1, four, ColorSpace.SRGB, ImageChannel.R),
                        VisualRejectionReason.SIZE_UNSUPPORTED),
                () -> assertRejected(WaveletPyramid2D.of(128, 128, 9, four, ColorSpace.SRGB, ImageChannel.R),
                        VisualRejectionReason.SIZE_UNSUPPORTED),
                () -> assertRejected(WaveletPyramid2D.of(6, 4, 1, four, ColorSpace.SRGB, ImageChannel.R),
                        VisualRejectionReason.NOT_POWER_OF_TWO),
                () -> assertRejected(WaveletPyramid2D.of(4, 4, 3, four, ColorSpace.SRGB, ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(WaveletPyramid2D.of(4, 4, 0, four, ColorSpace.SRGB, ImageChannel.R),
                        VisualRejectionReason.LEVELS_UNSUPPORTED),
                () -> assertRejected(WaveletPyramid2D.of(4, 4, 2, four, ColorSpace.SRGB, ImageChannel.A),
                        VisualRejectionReason.COLOR_SPACE_MISMATCH),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, new double[15], ColorSpace.SRGB, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, null, ColorSpace.SRGB, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, four, null, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, four, ColorSpace.SRGB, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, with(four, 5, Double.NaN), ColorSpace.SRGB,
                                ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, with(four, 5, Double.NEGATIVE_INFINITY), ColorSpace.SRGB,
                                ImageChannel.R)),
                // Bound 2^(2 + 1) = 8: 8 is accepted, the next double is not.
                () -> ok(WaveletPyramid2D.of(4, 4, 2, with(four, 0, -8), ColorSpace.SRGB, ImageChannel.R)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> WaveletPyramid2D.of(4, 4, 2, with(four, 0, Math.nextUp(8.0)), ColorSpace.SRGB,
                                ImageChannel.R)));
    }

    @Test
    void arraysAreCopiedInAndOutAndNegativeZeroIsStoredAsPositive() {
        double[] coefficients = new double[16];
        coefficients[3] = -0.0;
        coefficients[4] = 2;
        WaveletPyramid2D pyramid = ok(WaveletPyramid2D.of(4, 4, 2, coefficients, ColorSpace.LINEAR, ImageChannel.A));
        coefficients[4] = 3;
        double[] out = pyramid.coefficients();
        out[4] = 5;

        assertAll(
                () -> assertEquals(2.0, pyramid.coefficients()[4]),
                () -> assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(pyramid.coefficients()[3])),
                () -> assertEquals(pyramid, ok(WaveletPyramid2D.of(4, 4, 2, pyramid.coefficients(), ColorSpace.LINEAR,
                        ImageChannel.A))),
                () -> assertNotEquals(pyramid, ok(WaveletPyramid2D.of(4, 4, 1, pyramid.coefficients(),
                        ColorSpace.LINEAR, ImageChannel.A)), "the depth is part of the value"),
                () -> assertNotEquals(pyramid, ok(WaveletPyramid2D.of(4, 4, 2, pyramid.coefficients(),
                        ColorSpace.LINEAR, ImageChannel.R)), "the channel is part of the value"));
    }

    @Test
    void anRgbaPyramidRequiresItsFourChannelsInOrderWithOneShape() {
        Haar2d haar = new Haar2d(2);
        WaveletPyramid2D r = ok(haar.forward(plane(8, 8, (x, y) -> 0.1), ImageChannel.R));
        WaveletPyramid2D g = ok(haar.forward(plane(8, 8, (x, y) -> 0.2), ImageChannel.G));
        WaveletPyramid2D b = ok(haar.forward(plane(8, 8, (x, y) -> 0.3), ImageChannel.B));
        WaveletPyramid2D a = ok(haar.forward(plane(8, 8, ColorSpace.LINEAR, (x, y) -> 1), ImageChannel.A));
        WaveletPyramid2D shallowB = ok(new Haar2d(1).forward(plane(8, 8, (x, y) -> 0.3), ImageChannel.B));
        WaveletPyramid2D linearB = ok(haar.forward(plane(8, 8, ColorSpace.LINEAR, (x, y) -> 0.3), ImageChannel.B));

        assertAll(
                () -> assertEquals(ColorSpace.SRGB, new RgbaWaveletPyramid(r, g, b, a).colorSpace()),
                () -> assertThrows(IllegalArgumentException.class, () -> new RgbaWaveletPyramid(r, g, b, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> new RgbaWaveletPyramid(g, r, b, a)),
                () -> assertThrows(IllegalArgumentException.class, () -> new RgbaWaveletPyramid(r, g, shallowB, a)),
                () -> assertThrows(IllegalArgumentException.class, () -> new RgbaWaveletPyramid(r, g, linearB, a)));
    }

    private double[] quarters(double... indices) {
        double[] values = new double[indices.length];
        for (int i = 0; i < indices.length; i++) {
            values[i] = indices[i] / 4;
        }
        return values;
    }

    private double[] with(double[] values, int index, double value) {
        double[] copy = values.clone();
        copy[index] = value;
        return copy;
    }

    private double sumOfSquares(double[] values) {
        double sum = 0;
        // Not the canonical order, but the values are small integers, so every order gives the exact same sum.
        for (double v : values) {
            sum += v * v;
        }
        return sum;
    }

    private static void assertRejected(Result<?> result, VisualRejectionReason reason) {
        assertEquals(new Result.Rejected<>(new VisualRejection(reason)), result);
    }
}
