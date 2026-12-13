// ABOUTME: Tests the appearance values of issue #150: Flat, Texture, Appearance and Layer (spec 0017, AC-1).
// ABOUTME: Covers validation, the stored zero sign, sharing by reference and the absence of any label component.
package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.BASE_POSE;
import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.geometry;
import static monada.neuron.visual.VisualFixtures.ok;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AppearanceRecordsTest {

    private static final double[] MALFORMED = {
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.001, 1.5, Math.nextUp(1.0)};

    private final Flat red = new Flat(1, 0, 0);
    private final ShapeInstance instance = new ShapeInstance(geometry(CIRCLE), BASE_POSE, 0);

    @Test
    void aFlatFillKeepsItsChannels() {
        var flat = new Flat(0.25, 0.5, 1);

        assertAll(
                () -> assertEquals(0.25, flat.r()),
                () -> assertEquals(0.5, flat.g()),
                () -> assertEquals(1.0, flat.b()));
    }

    @Test
    void aFlatFillRejectsAChannelOutsideTheUnitRange() {
        for (double bad : MALFORMED) {
            assertAll("value " + bad,
                    () -> assertThrows(IllegalArgumentException.class, () -> new Flat(bad, 0, 0)),
                    () -> assertThrows(IllegalArgumentException.class, () -> new Flat(0, bad, 0)),
                    () -> assertThrows(IllegalArgumentException.class, () -> new Flat(0, 0, bad)));
        }
    }

    @Test
    void anAppearanceRejectsAnAlphaOutsideTheUnitRange() {
        for (double bad : MALFORMED) {
            assertThrows(IllegalArgumentException.class, () -> new Appearance(red, bad), "value " + bad);
        }
        assertEquals(0.0, new Appearance(red, 0).alpha());
        assertEquals(1.0, new Appearance(red, 1).alpha());
    }

    @Test
    void negativeZeroIsStoredAsPositiveZero() {
        var flat = new Flat(-0.0, -0.0, -0.0);

        assertAll(
                () -> assertEquals(0L, Double.doubleToRawLongBits(flat.r())),
                () -> assertEquals(0L, Double.doubleToRawLongBits(flat.g())),
                () -> assertEquals(0L, Double.doubleToRawLongBits(flat.b())),
                () -> assertEquals(0L, Double.doubleToRawLongBits(new Appearance(red, -0.0).alpha())),
                () -> assertEquals(new Flat(0, 0, 0), flat),
                () -> assertEquals(new Flat(0, 0, 0).hashCode(), flat.hashCode()));
    }

    @Test
    void aNullComponentIsACallerBug() {
        var appearance = new Appearance(red, 1);

        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new Texture(null)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Appearance(null, 1)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Layer(null, appearance)),
                () -> assertThrows(IllegalArgumentException.class, () -> new Layer(instance, null)));
    }

    @Test
    void aTextureHoldsItsImageByReferenceInEitherColorSpaceAndAnySize() {
        RgbaImage srgb = image(4, 2, ColorSpace.SRGB);
        RgbaImage linear = image(3, 5, ColorSpace.LINEAR);

        assertSame(srgb, new Texture(srgb).image());
        assertSame(linear, new Texture(linear).image());
    }

    @Test
    void layersShareOneInstanceAndOneAppearanceByReference() {
        var appearance = new Appearance(red, 0.5);
        var first = new Layer(instance, appearance);
        var second = new Layer(instance, appearance);

        assertAll(
                () -> assertSame(first.instance(), second.instance()),
                () -> assertSame(first.appearance(), second.appearance()),
                () -> assertSame(first.instance().geometry(), second.instance().geometry()),
                () -> assertEquals(first, second));
    }

    @Test
    void fillIsSealedOverFlatAndTexture() {
        assertTrue(Fill.class.isSealed());
        assertArrayEquals(new Class<?>[] {Flat.class, Texture.class}, Fill.class.getPermittedSubclasses());
        assertEquals(0, Fill.class.getDeclaredMethods().length);
    }

    @Test
    void noAppearanceTypeCarriesALabelANameOrAnId() {
        for (Class<?> type : new Class<?>[] {Flat.class, Texture.class, Appearance.class, Layer.class}) {
            for (RecordComponent component : type.getRecordComponents()) {
                assertTrue(component.getType() != String.class && !component.getType().isEnum(),
                        type.getSimpleName() + "." + component.getName() + " must not be a label");
            }
        }
        assertEquals(List.of("r", "g", "b"), names(Flat.class));
        assertEquals(List.of("image"), names(Texture.class));
        assertEquals(List.of("fill", "alpha"), names(Appearance.class));
        assertEquals(List.of("instance", "appearance"), names(Layer.class));
    }

    private List<String> names(Class<?> record) {
        return Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private RgbaImage image(int width, int height, ColorSpace colorSpace) {
        double[] samples = new double[width * height];
        Arrays.fill(samples, 0.5);
        ImagePlane color = ok(ImagePlane.of(width, height, samples, colorSpace));
        ImagePlane alpha = ok(ImagePlane.of(width, height, samples, ColorSpace.LINEAR));
        return ok(RgbaImage.of(color, color, color, alpha));
    }
}
