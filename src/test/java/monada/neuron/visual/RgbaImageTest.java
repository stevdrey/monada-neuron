package monada.neuron.visual;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Issue #147: named planes, one color space for color, straight linear alpha (contract Sections 3.3 and 5). */
class RgbaImageTest {

    private final ImagePlane red = plane(ColorSpace.SRGB, 1.0, 0.5);
    private final ImagePlane green = plane(ColorSpace.SRGB, 0.0, 0.25);
    private final ImagePlane blue = plane(ColorSpace.SRGB, 0.0, 0.75);
    private final ImagePlane alpha = plane(ColorSpace.LINEAR, 0.0, 1.0);

    @Test
    void namedPlanesComeBackAsGiven() {
        RgbaImage image = ok(RgbaImage.of(red, green, blue, alpha));

        assertAll(
                () -> assertSame(red, image.r()),
                () -> assertSame(green, image.g()),
                () -> assertSame(blue, image.b()),
                () -> assertSame(alpha, image.alpha()),
                () -> assertEquals(ColorSpace.SRGB, image.colorSpace()),
                () -> assertEquals(2, image.width()),
                () -> assertEquals(1, image.height()));
    }

    @Test
    void colorPlanesInTwoColorSpacesOrANonLinearAlphaAreAMismatch() {
        ImagePlane linearGreen = green.toLinear();
        ImagePlane srgbAlpha = plane(ColorSpace.SRGB, 0.0, 1.0);

        assertAll(
                () -> assertEquals(VisualRejectionReason.COLOR_SPACE_MISMATCH,
                        rejection(RgbaImage.of(red, linearGreen, blue, alpha))),
                () -> assertEquals(VisualRejectionReason.COLOR_SPACE_MISMATCH,
                        rejection(RgbaImage.of(red, green, blue.toLinear(), alpha))),
                () -> assertEquals(VisualRejectionReason.COLOR_SPACE_MISMATCH,
                        rejection(RgbaImage.of(red, green, blue, srgbAlpha))),
                () -> assertEquals(ColorSpace.LINEAR,
                        ok(RgbaImage.of(red.toLinear(), linearGreen, blue.toLinear(), alpha)).colorSpace()));
    }

    @Test
    void nullOrDifferentlySizedPlanesThrow() {
        ImagePlane tall = ok(ImagePlane.of(1, 2, new double[] {0, 0}, ColorSpace.SRGB));
        ImagePlane wide = ok(ImagePlane.of(3, 1, new double[] {0, 0, 0}, ColorSpace.LINEAR));

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> RgbaImage.of(null, green, blue, alpha)),
                () -> assertThrows(IllegalArgumentException.class, () -> RgbaImage.of(red, green, blue, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> RgbaImage.of(tall, green, blue, alpha)),
                () -> assertThrows(IllegalArgumentException.class, () -> RgbaImage.of(red, green, blue, wide)));
    }

    @Test
    void conversionsChangeOnlyTheColorPlanesAndShareAlpha() {
        RgbaImage srgb = ok(RgbaImage.of(red, green, blue, alpha));

        RgbaImage linear = srgb.toLinear();

        assertAll(
                () -> assertEquals(ColorSpace.LINEAR, linear.colorSpace()),
                () -> assertEquals(red.toLinear(), linear.r()),
                () -> assertEquals(green.toLinear(), linear.g()),
                () -> assertEquals(blue.toLinear(), linear.b()),
                () -> assertSame(alpha, linear.alpha(), "alpha is linear already and never converted"),
                () -> assertEquals(1.0, linear.r().sample(0, 0), "alpha 0 keeps its color: straight alpha"),
                () -> assertSame(linear, linear.toLinear()),
                () -> assertSame(srgb, srgb.toSrgb()),
                () -> assertSame(alpha, linear.toSrgb().alpha()));
    }

    @Test
    void equalityIsOnTheFourPlanes() {
        RgbaImage image = ok(RgbaImage.of(red, green, blue, alpha));
        RgbaImage same = ok(RgbaImage.of(plane(ColorSpace.SRGB, 1.0, 0.5), green, blue, alpha));

        assertEquals(image, same);
        assertEquals(image.hashCode(), same.hashCode());
        assertNotEquals(image, ok(RgbaImage.of(green, red, blue, alpha)), "swapped channels are another image");
        assertNotEquals(image, ok(RgbaImage.of(red, green, blue, plane(ColorSpace.LINEAR, 1.0, 1.0))));
    }

    private ImagePlane plane(ColorSpace colorSpace, double first, double second) {
        return ok(ImagePlane.of(2, 1, new double[] {first, second}, colorSpace));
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
