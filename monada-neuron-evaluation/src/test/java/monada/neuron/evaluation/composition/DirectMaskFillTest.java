// ABOUTME: Tests the direct mask fill reference that the compositor is compared with (issue #150, spec 0017).
// ABOUTME: Shows it agrees with the compositor in draw order, ignores ordinals and never refers to Compositor.
package monada.neuron.evaluation.composition;

import monada.neuron.visual.Appearance;
import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Compositor;
import monada.neuron.visual.Layer;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.SrgbCodec;
import monada.neuron.visual.Texture;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.VisualGeometry;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirectMaskFillTest {

    private final CompositionWorkloads workloads = new CompositionWorkloads();
    private final DirectMaskFill reference = new DirectMaskFill();
    private final Compositor compositor = new Compositor();

    private byte[] composed(List<Layer> layers, int n, ColorSpace out) {
        return switch (compositor.render(layers, n, n, out)) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> SrgbCodec.encode(image);
            case Result.Rejected<RgbaImage> rejected -> throw new AssertionError(rejected.rejection().reason());
        };
    }

    private List<Layer> withReversedOrdinals(List<Layer> layers) {
        List<Layer> reversed = new ArrayList<>();
        for (int k = 0; k < layers.size(); k++) {
            ShapeInstance instance = layers.get(k).instance();
            reversed.add(layers.get(k).withInstance(
                    new ShapeInstance(instance.geometry(), instance.transform(), layers.size() - 1 - k)));
        }
        return List.copyOf(reversed);
    }

    @Test
    void opaqueAndHalfTransparentFlatLayersInDrawOrderGiveTheBytesOfTheCompositor() {
        for (var fill : List.of(CompositionWorkloads.FillKind.FLAT, CompositionWorkloads.FillKind.ALPHA)) {
            for (boolean rotated : new boolean[] {false, true}) {
                List<Layer> layers = workloads.layers(100, fill, rotated);
                for (ColorSpace out : ColorSpace.values()) {
                    assertArrayEquals(composed(layers, 64, out), SrgbCodec.encode(reference.fill(layers, 64, out)),
                            fill + " rotated " + rotated + " " + out);
                }
            }
        }
    }

    @Test
    void theEightPosesOfOneCompositeGiveTheBytesOfTheCompositorAtBothSizes() {
        VisualGeometry squares = workloads.canonical(workloads.twoSquares());
        List<Layer> layers = workloads.eightPoses(squares);

        for (int n : new int[] {32, 64}) {
            assertArrayEquals(composed(layers, n, ColorSpace.SRGB),
                    SrgbCodec.encode(reference.fill(layers, n, ColorSpace.SRGB)));
        }
    }

    @Test
    void texturedLayersStayWithinOneByteOfTheCompositor() {
        List<Layer> layers = workloads.layers(10, CompositionWorkloads.FillKind.TEXTURE, true);

        byte[] expected = composed(layers, 64, ColorSpace.SRGB);
        byte[] actual = SrgbCodec.encode(reference.fill(layers, 64, ColorSpace.SRGB));

        int covered = 0;
        for (int i = 0; i < expected.length; i++) {
            assertTrue(Math.abs((expected[i] & 0xff) - (actual[i] & 0xff)) <= 1, "byte " + i);
            covered += i % 4 == 3 && actual[i] != 0 ? 1 : 0;
        }
        assertTrue(covered > 500, "the textured layers cover pixels, covered " + covered);
    }

    @Test
    void theReferenceDrawsInListOrderAndNeverReadsAnOrdinal() {
        VisualGeometry squares = workloads.canonical(workloads.twoSquares());
        List<Layer> layers = workloads.eightPoses(squares);
        List<Layer> reversedOrdinals = withReversedOrdinals(layers);

        byte[] listOrder = SrgbCodec.encode(reference.fill(layers, 64, ColorSpace.SRGB));

        assertArrayEquals(listOrder, SrgbCodec.encode(reference.fill(reversedOrdinals, 64, ColorSpace.SRGB)),
                "ordinals do not change the reference");
        assertFalse(java.util.Arrays.equals(listOrder, composed(reversedOrdinals, 64, ColorSpace.SRGB)),
                "the compositor does follow the ordinals, so the two differ when the orders differ");
    }

    @Test
    void anEmptyListGivesATransparentBlackImage() {
        byte[] bytes = SrgbCodec.encode(reference.fill(List.of(), 32, ColorSpace.SRGB));

        assertEquals(32 * 32 * 4, bytes.length);
        assertArrayEquals(new byte[32 * 32 * 4], bytes);
    }

    @Test
    void aLayerThatDoesNotRenderAtTheSizeIsACallerBug() {
        VisualGeometry circle = workloads.canonical(workloads.circle());
        var tiny = new Layer(new ShapeInstance(circle, new Transform2D(0, 0, 0.01, 0), 0),
                new Appearance(workloads.palette(0), 1));

        assertThrows(IllegalArgumentException.class, () -> reference.fill(List.of(tiny), 32, ColorSpace.SRGB));
    }

    @Test
    void aTextureKeepsItsColorSpaceMeaningInTheReference() {
        RgbaImage srgb = workloads.gradientTexture();
        VisualGeometry square = workloads.canonical(workloads.square());
        var instance = new ShapeInstance(square, new Transform2D(0, 0, 0.75, 0), 0);
        List<Layer> fromSrgb = List.of(new Layer(instance, new Appearance(new Texture(srgb), 1)));
        List<Layer> fromLinear = List.of(new Layer(instance, new Appearance(new Texture(srgb.toLinear()), 1)));

        byte[] a = SrgbCodec.encode(reference.fill(fromSrgb, 64, ColorSpace.SRGB));
        byte[] b = SrgbCodec.encode(reference.fill(fromLinear, 64, ColorSpace.SRGB));

        for (int i = 0; i < a.length; i++) {
            assertTrue(Math.abs((a[i] & 0xff) - (b[i] & 0xff)) <= 1, "byte " + i);
        }
    }

    @Test
    void theCompiledReferenceNeverNamesTheCompositor() throws IOException {
        try (InputStream in = DirectMaskFill.class.getResourceAsStream("DirectMaskFill.class")) {
            // ISO 8859 1 maps every byte to one char, so an ASCII constant pool entry is found unchanged.
            String constants = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);

            assertTrue(constants.contains("monada/neuron/visual/InstanceRasterizer"), "the scan reads the class");
            assertFalse(constants.contains("monada/neuron/visual/Compositor"));
        }
    }
}
