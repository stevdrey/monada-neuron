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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import monada.neuron.testsupport.AllocationProbe;
import org.junit.jupiter.api.Test;

class AppearanceRecordsTest {

    private static final double[] MALFORMED = {
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.001, 1.5, Math.nextUp(1.0)};

    private Object sink;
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
    void layerEqualityIsItsInstanceAndItsAppearance() {
        var appearance = new Appearance(red, 0.5);
        var layer = new Layer(instance, appearance);
        var turned = new ShapeInstance(geometry(CIRCLE), new Transform2D(0, 0, 0.75, 1), 0);

        assertAll(
                () -> assertEquals(layer, new Layer(new ShapeInstance(geometry(CIRCLE), BASE_POSE, 0),
                        new Appearance(new Flat(1, 0, 0), 0.5))),
                () -> assertEquals(layer.hashCode(), new Layer(instance, appearance).hashCode()),
                () -> assertNotEquals(layer, new Layer(turned, appearance)),
                () -> assertNotEquals(layer, new Layer(instance, new Appearance(red, 1))),
                () -> assertNotEquals(layer, null),
                () -> assertNotEquals(layer, instance),
                () -> assertEquals("Layer[instance=" + instance + ", appearance=" + appearance + "]",
                        layer.toString()));
    }

    // ADR 0054: the trigonometry of a pose is evaluated once, by the layer that owns the pose.

    @Test
    void aLayerKeepsTheStrictMathPairOfItsPose() {
        for (double rotation : new double[] {1, -2.5, Math.PI, 0x1.0p-40, Math.PI / 4}) {
            var layer = new Layer(new ShapeInstance(geometry(CIRCLE), new Transform2D(0, 0, 0.75, rotation), 0),
                    new Appearance(red, 1));

            assertEquals(Double.doubleToRawLongBits(StrictMath.cos(rotation)),
                    Double.doubleToRawLongBits(layer.poseCos()), "cos of " + rotation);
            assertEquals(Double.doubleToRawLongBits(StrictMath.sin(rotation)),
                    Double.doubleToRawLongBits(layer.poseSin()), "sin of " + rotation);
        }
    }

    @Test
    void anUnrotatedLayerHasThePairOneAndPositiveZero() {
        var layer = new Layer(instance, new Appearance(red, 1));

        assertEquals(0.0, instance.transform().rotation());
        assertEquals(Double.doubleToRawLongBits(1.0), Double.doubleToRawLongBits(layer.poseCos()));
        assertEquals(0L, Double.doubleToRawLongBits(layer.poseSin()));
    }

    @Test
    void buildingAnUnrotatedLayerAllocatesOnlyTheLayer() {
        var appearance = new Appearance(red, 1);
        long empty = AllocationProbe.measure(2000, () -> sink = new Object());

        long allocated = AllocationProbe.measure(2000, () -> sink = new Layer(instance, appearance));

        // Two references and two doubles, 32 bytes at most; the scratch of a sine and a cosine would add 64 more.
        assertTrue(allocated <= empty + 32, "a layer allocated " + allocated + " bytes, an object " + empty);
    }

    @Test
    void noAppearanceTypeCarriesALabelANameOrAnId() {
        for (Class<?> type : new Class<?>[] {Flat.class, Texture.class, Appearance.class}) {
            for (RecordComponent component : type.getRecordComponents()) {
                assertTrue(component.getType() != String.class && !component.getType().isEnum(),
                        type.getSimpleName() + "." + component.getName() + " must not be a label");
            }
        }
        assertEquals(List.of("r", "g", "b"), names(Flat.class));
        assertEquals(List.of("image"), names(Texture.class));
        assertEquals(List.of("fill", "alpha"), names(Appearance.class));
    }

    @Test
    void aLayerHoldsItsTwoPartsAndThePairOfItsPoseAndNothingElse() {
        var fields = Arrays.stream(Layer.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .toList();

        assertEquals(List.of("appearance", "instance", "poseCos", "poseSin"),
                fields.stream().map(Field::getName).sorted().toList());
        assertTrue(fields.stream().allMatch(field -> Modifier.isFinal(field.getModifiers())
                && Modifier.isPrivate(field.getModifiers())), "every field is private and final");
        assertTrue(Modifier.isFinal(Layer.class.getModifiers()));
        // The pair is derived, so it is not part of the public surface.
        assertEquals(List.of("appearance", "equals", "hashCode", "instance", "toString"),
                Arrays.stream(Layer.class.getDeclaredMethods())
                        .filter(method -> Modifier.isPublic(method.getModifiers()))
                        .map(Method::getName).sorted().toList());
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
