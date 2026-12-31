// ABOUTME: Tests the compositor of issue #150 (spec 0017, AC-2 to AC-10, AC-21): coverage, draw order, blending,
// ABOUTME: textures, clipping, holes, the order of the checks, determinism, geometry reuse and the allocation budget.
package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.BASE_POSE;
import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.DUCK;
import static monada.neuron.visual.VisualFixtures.GOLD_POSES;
import static monada.neuron.visual.VisualFixtures.IDENTITY;
import static monada.neuron.visual.VisualFixtures.RING;
import static monada.neuron.visual.VisualFixtures.SQUARE;
import static monada.neuron.visual.VisualFixtures.T2;
import static monada.neuron.visual.VisualFixtures.geometry;
import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import monada.neuron.testsupport.AllocationProbe;
import org.junit.jupiter.api.Test;

class CompositorTest {

    private static final Flat RED = new Flat(1, 0, 0);
    private static final Flat GREEN = new Flat(0, 1, 0);
    private static final Flat BLUE = new Flat(0, 0, 1);
    private static final Flat[] PALETTE = {
            RED, new Flat(0, 160 / 255.0, 0), BLUE, new Flat(1, 200 / 255.0, 0), new Flat(0, 200 / 255.0, 200 / 255.0),
            new Flat(200 / 255.0, 0, 200 / 255.0), new Flat(128 / 255.0, 128 / 255.0, 128 / 255.0), new Flat(1, 1, 1)};

    private final Compositor compositor = new Compositor();
    private final VisualGeometry circle = geometry(CIRCLE);
    private final VisualGeometry square = geometry(SQUARE);
    private final VisualGeometry ring = geometry(RING);
    private final VisualGeometry duck = geometry(DUCK);

    private Object sink;

    // Coverage and color of one layer (AC-2).

    @Test
    void oneOpaqueFlatLayerPaintsExactlyThePixelsOfItsInstanceMask() {
        Layer layer = layer(circle, BASE_POSE, 0, RED, 1);
        BinaryMask mask = ok(new InstanceRasterizer().render(layer.instance(), 32));

        RgbaImage image = ok(compositor.render(List.of(layer), 32, 32, ColorSpace.SRGB));

        assertEquals(32, image.width());
        assertEquals(32, image.height());
        assertEquals(ColorSpace.SRGB, image.colorSpace());
        assertEquals(ColorSpace.LINEAR, image.alpha().colorSpace());
        assertTrue(mask.cardinality() > 0 && mask.cardinality() < 32 * 32);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                if (mask.get(x, y)) {
                    assertPixel(image, x, y, 1, 0, 0, 1);
                } else {
                    assertPixel(image, x, y, 0, 0, 0, 0);
                }
            }
        }
    }

    @Test
    void theOutputColorSpaceDecidesHowTheColorPlanesAreEncoded() {
        Flat grey = new Flat(0.5, 0.25, 0.75);
        List<Layer> layers = List.of(layer(square, IDENTITY, 0, grey, 1));

        RgbaImage linear = ok(compositor.render(layers, 8, 8, ColorSpace.LINEAR));
        RgbaImage srgb = ok(compositor.render(layers, 8, 8, ColorSpace.SRGB));

        assertEquals(ColorSpace.LINEAR, linear.colorSpace());
        assertEquals(SrgbCodec.toLinear(0.5), linear.r().sample(3, 3));
        assertEquals(SrgbCodec.toLinear(0.25), linear.g().sample(3, 3));
        assertEquals(SrgbCodec.toLinear(0.75), linear.b().sample(3, 3));
        assertEquals(SrgbCodec.toSrgb(SrgbCodec.toLinear(0.5)), srgb.r().sample(3, 3));
        assertEquals(0.5, srgb.r().sample(3, 3), 1e-12);
        assertEquals(linear.alpha(), srgb.alpha());
        assertArrayEquals(SrgbCodec.encode(linear), SrgbCodec.encode(srgb));
    }

    @Test
    void aFlatColorOnTheByteGridEncodesBackToItsBytes() {
        List<Layer> layers = List.of(layer(square, IDENTITY, 0, new Flat(0, 160 / 255.0, 200 / 255.0), 1));

        byte[] bytes = SrgbCodec.encode(ok(compositor.render(layers, 4, 4, ColorSpace.SRGB)));

        for (int at = 0; at < bytes.length; at += 4) {
            assertArrayEquals(new byte[] {0, (byte) 160, (byte) 200, (byte) 255},
                    Arrays.copyOfRange(bytes, at, at + 4));
        }
    }

    // Blending (AC-2).

    @Test
    void aHalfAlphaLayerAloneKeepsItsColorAndHalfTheAlpha() {
        RgbaImage image = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, RED, 0.5)), 4, 4, ColorSpace.LINEAR));

        assertPixel(image, 1, 1, 1, 0, 0, 0.5);
    }

    @Test
    void aHalfAlphaLayerOverAnOpaqueOneMixesInLinearLight() {
        RgbaImage image = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, BLUE, 1), layer(square, IDENTITY, 1, RED, 0.5)),
                4, 4, ColorSpace.LINEAR));

        assertPixel(image, 2, 2, 0.5, 0, 0.5, 1);
        assertEquals(SrgbCodec.toSrgb(0.5), ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, BLUE, 1), layer(square, IDENTITY, 1, RED, 0.5)),
                4, 4, ColorSpace.SRGB)).r().sample(2, 2));
    }

    @Test
    void twoHalfAlphaLayersAccumulateAlphaAndWeighTheUpperColorMore() {
        // Source over: A = 0.5 + 0.5 * 0.5; premultiplied red 0.25 and blue 0.5, then divided by A.
        RgbaImage image = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, RED, 0.5), layer(square, IDENTITY, 1, BLUE, 0.5)),
                4, 4, ColorSpace.LINEAR));

        assertPixel(image, 0, 0, 0.25 / 0.75, 0, 0.5 / 0.75, 0.75);
    }

    @Test
    void aLayerWithAlphaZeroChangesNothing() {
        List<Layer> base = List.of(layer(circle, BASE_POSE, 0, RED, 1));
        List<Layer> withInvisible = List.of(
                layer(square, IDENTITY, -1, GREEN, 0), layer(circle, BASE_POSE, 0, RED, 1),
                layer(square, IDENTITY, 1, texture(checker(4, 4, ColorSpace.SRGB)), 0));

        assertEquals(ok(compositor.render(base, 32, 32, ColorSpace.SRGB)),
                ok(compositor.render(withInvisible, 32, 32, ColorSpace.SRGB)));
        assertEquals(transparent(8, ColorSpace.SRGB), ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, RED, 0)), 8, 8, ColorSpace.SRGB)));
    }

    // Draw order (AC-3).

    @Test
    void theHigherOrdinalIsDrawnOnTopWhateverTheListOrder() {
        Transform2D left = new Transform2D(-0.1, 0, 0.5, 0);
        Transform2D right = new Transform2D(0.1, 0, 0.5, 0);
        List<Layer> redOnTop = List.of(layer(circle, left, 5, RED, 1), layer(circle, right, 2, BLUE, 1));
        List<Layer> swappedList = List.of(layer(circle, right, 2, BLUE, 1), layer(circle, left, 5, RED, 1));

        RgbaImage image = ok(compositor.render(redOnTop, 32, 32, ColorSpace.SRGB));

        assertPixel(image, 16, 16, 1, 0, 0, 1);
        assertEquals(image, ok(compositor.render(swappedList, 32, 32, ColorSpace.SRGB)));
        assertEquals(reference(redOnTop, 32, ColorSpace.SRGB), image);
    }

    @Test
    void equalOrdinalsFollowListOrder() {
        Layer red = layer(square, IDENTITY, 7, RED, 1);
        Layer blue = layer(square, IDENTITY, 7, BLUE, 1);

        assertPixel(ok(compositor.render(List.of(red, blue), 4, 4, ColorSpace.SRGB)), 1, 1, 0, 0, 1, 1);
        assertPixel(ok(compositor.render(List.of(blue, red), 4, 4, ColorSpace.SRGB)), 1, 1, 1, 0, 0, 1);
    }

    @Test
    void anUnsortedListOfTwoHundredLayersIsDrawnInOrdinalOrder() {
        List<Layer> layers = new ArrayList<>();
        for (int k = 0; k < 200; k++) {
            double tx = -0.3 + 0.6 * ((k * 37) % 100) / 99;
            double ty = -0.3 + 0.6 * ((k * 61) % 100) / 99;
            // 50 distinct ordinals, so every ordinal is shared by four layers and ties matter.
            layers.add(layer(circle, new Transform2D(tx, ty, 0.25, 0), (k * 73) % 50 - 25, PALETTE[k % 8], 0.5));
        }
        List<Layer> sorted = new ArrayList<>(layers);
        sorted.sort(Comparator.comparingInt((Layer layer) -> layer.instance().ordinal()));

        RgbaImage image = ok(compositor.render(layers, 64, 64, ColorSpace.SRGB));

        assertEquals(ok(compositor.render(sorted, 64, 64, ColorSpace.SRGB)), image);
        assertEquals(reference(layers, 64, ColorSpace.SRGB), image);
        Collections.reverse(sorted);
        assertNotEquals(ok(compositor.render(sorted, 64, 64, ColorSpace.SRGB)), image);
    }

    @Test
    void ordinalsAtTheEndsOfTheIntRangeSortWithoutOverflow() {
        // A subtraction compare would put MAX_VALUE below MIN_VALUE.
        List<Layer> layers = List.of(
                layer(square, IDENTITY, Integer.MAX_VALUE, RED, 1),
                layer(square, IDENTITY, 0, GREEN, 1),
                layer(square, IDENTITY, Integer.MIN_VALUE, BLUE, 1));

        assertPixel(ok(compositor.render(layers, 4, 4, ColorSpace.SRGB)), 0, 0, 1, 0, 0, 1);
    }

    @Test
    void aFullListIsSortedWithUnsignedIndices() {
        // Indices 128 to 255 do not fit a signed byte; the last list entry has the lowest ordinal but one.
        List<Layer> layers = new ArrayList<>();
        for (int k = 0; k < 256; k++) {
            layers.add(layer(square, IDENTITY, 255 - k, k == 0 ? RED : BLUE, 1));
        }

        assertPixel(ok(compositor.render(layers, 4, 4, ColorSpace.SRGB)), 0, 0, 1, 0, 0, 1);
        layers.set(255, layer(square, IDENTITY, 1000, GREEN, 1));
        assertPixel(ok(compositor.render(layers, 4, 4, ColorSpace.SRGB)), 0, 0, 0, 1, 0, 1);
    }

    // Textures (AC-7).

    @Test
    void aRectangularTextureIsReadWithNearestNeighbourSamplingInCanonicalSpace() {
        // 4x2 texels over an 8x8 square at the identity pose: each texel covers 2 columns and 4 rows.
        double[] red = {0, 0.25, 0.5, 1, 1, 0.5, 0.25, 0};
        double[] green = {1, 1, 1, 1, 0, 0, 0, 0};
        double[] blue = new double[8];
        double[] alpha = {1, 1, 1, 1, 1, 1, 0.5, 1};
        RgbaImage texels = image(4, 2, red, green, blue, alpha, ColorSpace.LINEAR);

        RgbaImage image = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, new Texture(texels), 1)), 8, 8, ColorSpace.LINEAR));

        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int texel = (y / 4) * 4 + x / 2;
                assertPixel(image, x, y, red[texel], green[texel], 0, alpha[texel]);
            }
        }
    }

    @Test
    void theTexelAlphaMultipliesTheAppearanceAlpha() {
        RgbaImage texels = image(1, 1, new double[] {1}, new double[] {0}, new double[] {0}, new double[] {0.5},
                ColorSpace.LINEAR);

        RgbaImage image = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, new Texture(texels), 0.5)), 4, 4, ColorSpace.LINEAR));

        assertPixel(image, 2, 1, 1, 0, 0, 0.25);
    }

    @Test
    void anSrgbTextureAndItsLinearCopyGiveTheSameImage() {
        RgbaImage srgb = checker(8, 8, ColorSpace.SRGB);
        Transform2D pose = new Transform2D(0.05, -0.1, 0.6, 0.4);

        for (ColorSpace out : ColorSpace.values()) {
            RgbaImage fromSrgb = ok(compositor.render(
                    List.of(layer(square, pose, 0, new Texture(srgb), 0.75)), 32, 32, out));
            RgbaImage fromLinear = ok(compositor.render(
                    List.of(layer(square, pose, 0, new Texture(srgb.toLinear()), 0.75)), 32, 32, out));

            assertEquals(fromLinear, fromSrgb);
            assertEquals(reference(List.of(layer(square, pose, 0, new Texture(srgb), 0.75)), 32, out), fromSrgb);
        }
    }

    @Test
    void aTextureFollowsTheRotationOfItsShape() {
        // Left half red, right half blue; a half turn swaps the halves on screen.
        RgbaImage texels = image(2, 1, new double[] {1, 0}, new double[] {0, 0}, new double[] {0, 1},
                new double[] {1, 1}, ColorSpace.LINEAR);
        Transform2D halfTurn = new Transform2D(0, 0, 1, Math.PI);

        RgbaImage upright = ok(compositor.render(
                List.of(layer(square, IDENTITY, 0, new Texture(texels), 1)), 8, 8, ColorSpace.LINEAR));
        RgbaImage turned = ok(compositor.render(
                List.of(layer(square, halfTurn, 0, new Texture(texels), 1)), 8, 8, ColorSpace.LINEAR));

        assertPixel(upright, 1, 4, 1, 0, 0, 1);
        assertPixel(upright, 6, 4, 0, 0, 1, 1);
        assertPixel(turned, 1, 4, 0, 0, 1, 1);
        assertPixel(turned, 6, 4, 1, 0, 0, 1);
    }

    // Holes, clipping and layers outside the raster (AC-2).

    @Test
    void aHoleShowsTheLayerBelow() {
        List<Layer> layers = List.of(
                layer(square, IDENTITY, 0, new Flat(0, 0, 200 / 255.0), 1), layer(ring, BASE_POSE, 1, RED, 1));

        RgbaImage image = ok(compositor.render(layers, 64, 64, ColorSpace.SRGB));

        assertPixel(image, 32, 32, 0, 0, 200 / 255.0, 1);
        assertPixel(image, 32, 12, 1, 0, 0, 1);
        assertPixel(image, 1, 1, 0, 0, 200 / 255.0, 1);
        assertEquals(reference(layers, 64, ColorSpace.SRGB), image);
    }

    @Test
    void aHoleOverNothingStaysTransparent() {
        RgbaImage image = ok(compositor.render(List.of(layer(ring, BASE_POSE, 0, RED, 1)), 64, 64, ColorSpace.SRGB));

        assertPixel(image, 32, 32, 0, 0, 0, 0);
        assertPixel(image, 32, 12, 1, 0, 0, 1);
    }

    @Test
    void aLayerThatCrossesAnEdgeIsClippedThere() {
        Layer layer = layer(circle, GOLD_POSES.get(7), 0, RED, 1);
        BinaryMask mask = ok(new InstanceRasterizer().render(layer.instance(), 32));

        RgbaImage image = ok(compositor.render(List.of(layer), 32, 32, ColorSpace.SRGB));

        assertTrue(mask.get(31, 16), "pose 8 must reach the right edge");
        assertPixel(image, 31, 16, 1, 0, 0, 1);
        assertEquals(mask.cardinality(), covered(image));
        assertEquals(reference(List.of(layer), 32, ColorSpace.SRGB), image);
    }

    @Test
    void aLayerWhollyOutsideTheRasterDrawsNothingAndIsNotARejection() {
        Layer outside = layer(circle, new Transform2D(2, 2, 0.5, 0), 0, RED, 1);
        Layer inside = layer(circle, BASE_POSE, 1, BLUE, 1);

        assertEquals(transparent(32, ColorSpace.SRGB),
                ok(compositor.render(List.of(outside), 32, 32, ColorSpace.SRGB)));
        assertEquals(ok(compositor.render(List.of(inside), 32, 32, ColorSpace.SRGB)),
                ok(compositor.render(List.of(outside, inside), 32, 32, ColorSpace.SRGB)));
    }

    // Empty list (AC-4).

    @Test
    void anEmptyListIsATransparentImageWithZeroColor() {
        for (ColorSpace out : ColorSpace.values()) {
            RgbaImage image = ok(compositor.render(List.of(), 16, 16, out));

            assertEquals(transparent(16, out), image);
            assertEquals(out, image.colorSpace());
            assertArrayEquals(new byte[16 * 16 * 4], SrgbCodec.encode(image));
        }
    }

    // Checks and their order (AC-5, AC-6).

    @Test
    void aNullListOrANullColorSpaceIsACallerBugBeforeAnyOtherCheck() {
        List<Layer> layers = List.of(layer(circle, BASE_POSE, 0, RED, 1));

        assertThrows(IllegalArgumentException.class, () -> compositor.render(null, 32, 32, ColorSpace.SRGB));
        assertThrows(IllegalArgumentException.class, () -> compositor.render(layers, 32, 32, null));
        assertThrows(IllegalArgumentException.class, () -> compositor.render(null, 0, 99, ColorSpace.SRGB));
        assertThrows(IllegalArgumentException.class, () -> compositor.render(layers, 0, 99, null));
    }

    @Test
    void aNonSquareOrOutOfRangeSizeIsRejected() {
        List<Layer> layers = List.of(layer(circle, BASE_POSE, 0, RED, 1));
        int[][] sizes = {{32, 16}, {16, 32}, {0, 0}, {65, 65}, {-1, -1}, {64, 65}, {1, 0},
                {Integer.MAX_VALUE, Integer.MAX_VALUE}, {Integer.MIN_VALUE, Integer.MIN_VALUE}};

        for (int[] size : sizes) {
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                    rejection(compositor.render(layers, size[0], size[1], ColorSpace.SRGB)),
                    size[0] + "x" + size[1]);
        }
        assertEquals(1, ok(compositor.render(List.of(), 1, 1, ColorSpace.SRGB)).width());
        assertEquals(64, ok(compositor.render(layers, 64, 64, ColorSpace.SRGB)).width());
    }

    @Test
    void theLayerCapIsCheckedAfterTheSizeAndBeforeNullElements() {
        List<Layer> tooMany = new ArrayList<>(Collections.nCopies(257, layer(circle, BASE_POSE, 0, RED, 1)));
        List<Layer> full = new ArrayList<>(Collections.nCopies(256, layer(circle, BASE_POSE, 0, RED, 1)));

        assertEquals(VisualRejectionReason.CAP_EXCEEDED,
                rejection(compositor.render(tooMany, 32, 32, ColorSpace.SRGB)));
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                rejection(compositor.render(tooMany, 65, 65, ColorSpace.SRGB)));
        tooMany.set(3, null);
        assertEquals(VisualRejectionReason.CAP_EXCEEDED,
                rejection(compositor.render(tooMany, 32, 32, ColorSpace.SRGB)));
        assertEquals(32, ok(compositor.render(full, 32, 32, ColorSpace.SRGB)).width());
    }

    @Test
    void aNullElementIsACallerBugEvenBehindALayerUnderTwoPixels() {
        Layer tiny = layer(circle, new Transform2D(0, 0, 0.001, 0), 0, RED, 1);
        Layer valid = layer(circle, BASE_POSE, 0, RED, 1);
        List<Layer> layers = new ArrayList<>(List.of(tiny, valid, valid, valid, valid));
        layers.add(null);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> compositor.render(layers, 32, 32, ColorSpace.SRGB));

        assertTrue(thrown.getMessage().contains("5"), thrown.getMessage());
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED,
                rejection(compositor.render(layers, 32, 31, ColorSpace.SRGB)));
    }

    @Test
    void oneLayerUnderTwoPixelsRejectsTheWholeRender() {
        Layer valid = layer(circle, BASE_POSE, 0, RED, 1);
        Layer tiny = layer(circle, new Transform2D(0, 0, 0.001, 0), 1, BLUE, 1);
        Layer invisibleTiny = layer(circle, new Transform2D(0, 0, 0.001, 0), 1, BLUE, 0);
        Layer justEnough = layer(circle, new Transform2D(0, 0, 2.0 / 32, 0), 1, BLUE, 1);

        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(compositor.render(List.of(valid, valid, tiny, valid), 32, 32, ColorSpace.SRGB)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(compositor.render(List.of(valid, invisibleTiny), 32, 32, ColorSpace.SRGB)));
        assertEquals(32, ok(compositor.render(List.of(valid, justEnough), 32, 32, ColorSpace.SRGB)).width());
        // The compositor and the instance rasterizer agree on every pose, size and geometry.
        for (VisualGeometry geometry : List.of(circle, duck, ring, geometry(T2))) {
            for (double scale : new double[] {0.01, 0.03, 0.0625, 0.07, 0.125, 0.2}) {
                for (int n : new int[] {8, 16, 32, 64}) {
                    Layer layer = layer(geometry, new Transform2D(0, 0, scale, 0), 0, RED, 1);
                    boolean renders = InstanceRasterizer.rendersAtLeastTwoPixels(
                            geometry, layer.instance().transform(), n);
                    Result<RgbaImage> result = compositor.render(List.of(layer), n, n, ColorSpace.SRGB);

                    assertEquals(renders, result instanceof Result.Ok<?>, geometry + " scale " + scale + " n " + n);
                }
            }
        }
        // The rule depends on the raster size: the same layer passes at 64 and fails at 16.
        assertEquals(64, ok(compositor.render(List.of(justEnough), 64, 64, ColorSpace.SRGB)).width());
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(compositor.render(List.of(justEnough), 16, 16, ColorSpace.SRGB)));
    }

    // Determinism and sharing (AC-8).

    @Test
    void twoCallsWithEqualInputGiveBitIdenticalImages() {
        List<Layer> layers = mixedLayers();

        RgbaImage first = ok(compositor.render(layers, 64, 64, ColorSpace.SRGB));
        RgbaImage second = ok(new Compositor().render(new ArrayList<>(layers), 64, 64, ColorSpace.SRGB));

        assertArrayEquals(bits(first), bits(second));
        assertEquals(reference(layers, 64, ColorSpace.SRGB), first);
    }

    @Test
    void oneCompositorSharedByFourThreadsGivesEqualImages() throws Exception {
        List<Layer> layers = mixedLayers();
        RgbaImage expected = ok(compositor.render(layers, 64, 64, ColorSpace.LINEAR));
        Callable<Boolean> task = () -> {
            for (int i = 0; i < 50; i++) {
                if (!expected.equals(ok(compositor.render(layers, 64, 64, ColorSpace.LINEAR)))) {
                    return false;
                }
            }
            return true;
        };

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            for (Future<Boolean> result : executor.invokeAll(List.of(task, task, task, task))) {
                assertTrue(result.get());
            }
        }
    }

    @Test
    void aRenderLeavesItsInputUnchanged() {
        RgbaImage texels = checker(8, 8, ColorSpace.SRGB);
        double[] texelsBefore = texels.r().samples();
        List<Layer> layers = new ArrayList<>(List.of(
                layer(duck, BASE_POSE, 3, new Texture(texels), 0.5), layer(circle, BASE_POSE, 1, RED, 1)));
        List<Layer> before = List.copyOf(layers);
        BinaryMask witness = duck.canonicalMask();

        ok(compositor.render(layers, 64, 64, ColorSpace.SRGB));

        assertEquals(before, layers);
        for (int i = 0; i < layers.size(); i++) {
            assertSame(before.get(i), layers.get(i));
        }
        assertArrayEquals(texelsBefore, texels.r().samples());
        assertSame(witness, duck.canonicalMask());
        assertEquals(geometry(DUCK), duck);
    }

    // Geometry reuse (AC-10).

    @Test
    void eightLayersOnOneGeometryShareItByReferenceAndMatchDirectMaskFilling() {
        List<Layer> layers = new ArrayList<>();
        for (int k = 0; k < GOLD_POSES.size(); k++) {
            layers.add(layer(duck, GOLD_POSES.get(k), k, PALETTE[k], 1));
        }
        for (Layer layer : layers) {
            assertSame(duck, layer.instance().geometry());
        }

        for (int n : new int[] {32, 64}) {
            List<Layer> renderable = layers.stream()
                    .filter(layer -> InstanceRasterizer.rendersAtLeastTwoPixels(duck, layer.instance().transform(), n))
                    .toList();
            assertTrue(renderable.size() >= 7, "poses rendered at " + n + ": " + renderable.size());

            RgbaImage image = ok(compositor.render(renderable, n, n, ColorSpace.SRGB));

            assertArrayEquals(SrgbCodec.encode(reference(renderable, n, ColorSpace.SRGB)), SrgbCodec.encode(image));
            assertEquals(reference(renderable, n, ColorSpace.SRGB), image);
        }
        for (Layer layer : layers) {
            assertSame(duck, layer.instance().geometry());
        }
    }

    @Test
    void aLayerMovedScaledOrTurnedWithWithInstanceReadsTheSameCompiledTest() {
        Layer layer = layer(duck, BASE_POSE, 0, RED, 1);
        CenterRuleRasterizer.PointTest compiled = duck.pointTest();

        for (Result<ShapeInstance> next : List.of(layer.instance().translatedBy(0.1, -0.2),
                layer.instance().scaledBy(0.5), layer.instance().rotatedBy(1))) {
            Layer made = layer.withInstance(ok(next));

            assertNotEquals(layer, made);
            assertSame(duck, made.instance().geometry());
            assertSame(compiled, made.instance().geometry().pointTest());
        }
    }

    @Test
    void layersMadeFromAnotherRenderTheBitsOfLayersBuiltDirectly() {
        Layer start = layer(duck, new Transform2D(0, 0, 0.5, 1), 0, RED, 0.5);
        Appearance paint = new Appearance(texture(checker(5, 3, ColorSpace.SRGB)), 0.75);

        for (double rotation : new double[] {1, 0, -2.5}) {
            ShapeInstance next = new ShapeInstance(duck, new Transform2D(0.1, -0.05, 0.75, rotation), 2);

            RgbaImage made = ok(compositor.render(
                    List.of(start, start.withInstance(next).withAppearance(paint)), 64, 64, ColorSpace.SRGB));
            RgbaImage built = ok(compositor.render(List.of(start, new Layer(next, paint)), 64, 64, ColorSpace.SRGB));

            assertArrayEquals(bits(built), bits(made), "rotation " + rotation);
        }
    }

    // Negative controls (AC-21): the checks above can fail.

    @Test
    void aStalePairIsSeenAgainstTheInstanceMask() {
        ShapeInstance turned = new ShapeInstance(geometry(T2), new Transform2D(0, 0, 0.75, 1), 0);
        BinaryMask mask = ok(new InstanceRasterizer().render(turned, 64));
        Appearance opaque = new Appearance(RED, 1);

        assertEquals(0, pixelsOffTheMask(new Layer(turned, opaque), mask));
        assertTrue(pixelsOffTheMask(new Layer(turned, opaque, 1, 0), mask) > 0,
                "a layer holding the pair of rotation 0 must not match the mask at rotation 1");
    }

    @Test
    void aGeometryCanonicalizedAgainForANewPoseIsSeenByTheIdentityCheck() {
        VisualGeometry rebuilt = geometry(DUCK);

        assertEquals(duck, rebuilt);
        assertNotSame(duck, rebuilt);
        assertNotSame(duck.pointTest(), rebuilt.pointTest());
    }

    // Allocation budget (AC-9).

    @Test
    void aRenderOfTwoHundredFiftySixFlatLayersAllocatesTheOutputArraysPlusAtMostOneKibibyte() {
        assertWithinBudget(benchmarkLayers(circle, 256, k -> new Appearance(PALETTE[k % 8], 1)));
        assertWithinBudget(benchmarkLayers(circle, 256, k -> new Appearance(PALETTE[k % 8], 0.5)));
    }

    @Test
    void theBudgetHoldsForTexturedLayers() {
        Texture srgb = new Texture(checker(64, 64, ColorSpace.SRGB));
        Texture linear = new Texture(checker(64, 64, ColorSpace.LINEAR));

        assertWithinBudget(benchmarkLayers(circle, 256, k -> new Appearance(k % 2 == 0 ? srgb : linear, 0.5)));
    }

    @Test
    void theBudgetHoldsForCompositeGeometriesAndAnUnsortedList() {
        List<Layer> layers = new ArrayList<>(benchmarkLayers(duck, 128, k -> new Appearance(PALETTE[k % 8], 1)));
        layers.addAll(benchmarkLayers(ring, 128, k -> new Appearance(PALETTE[k % 8], 0.5)));
        Collections.reverse(layers);

        assertWithinBudget(layers);
    }

    @Test
    void theBudgetHoldsForRotatedLayers() {
        // ADR 0054: the JDK's trigonometry scratch counts, so a render must not call it; each layer keeps its pair.
        List<Layer> rotated = new ArrayList<>();
        for (int k = 0; k < 256; k++) {
            double tx = -0.3 + 0.6 * ((k * 37) % 100) / 99;
            rotated.add(layer(duck, new Transform2D(tx, 0, 0.25, 1 + k / 256.0), k, PALETTE[k % 8], 1));
        }

        assertWithinBudget(rotated);
    }

    private void assertWithinBudget(List<Layer> layers) {
        int n = 64;
        long outputArrays = outputArrayBytes(n);

        long allocated = AllocationProbe.measure(40, () -> sink = compositor.render(layers, n, n, ColorSpace.SRGB));

        assertTrue(sink instanceof Result.Ok<?>, "the measured render must succeed");
        assertTrue(allocated <= outputArrays + 1024,
                "render allocated " + allocated + " bytes, budget " + (outputArrays + 1024));
    }

    /** The four output arrays as this JVM sizes them, so the array header size is read, not assumed. */
    private long outputArrayBytes(int n) {
        long bytes = AllocationProbe.measure(20, () -> sink = new double[][] {
                new double[n * n], new double[n * n], new double[n * n], new double[n * n]})
                - AllocationProbe.measure(20, () -> sink = new double[4][]);
        assertTrue(bytes >= 4L * 8 * n * n && bytes <= 4L * (8 * n * n + 24), "arrays " + bytes);
        return bytes;
    }

    private interface AppearanceOf {

        Appearance at(int k);
    }

    /** The workload of the spec's benchmark row: one shared geometry at a fixed scatter of poses, ordinal {@code k}. */
    private List<Layer> benchmarkLayers(VisualGeometry geometry, int count, AppearanceOf appearance) {
        List<Layer> layers = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            double tx = -0.3 + 0.6 * ((k * 37) % 100) / 99;
            double ty = -0.3 + 0.6 * ((k * 61) % 100) / 99;
            layers.add(new Layer(new ShapeInstance(geometry, new Transform2D(tx, ty, 0.25, 0), k), appearance.at(k)));
        }
        return layers;
    }

    // Helpers.

    private List<Layer> mixedLayers() {
        return List.of(
                layer(square, IDENTITY, 0, new Flat(200 / 255.0, 200 / 255.0, 200 / 255.0), 1),
                layer(duck, BASE_POSE, 4, texture(checker(8, 8, ColorSpace.SRGB)), 0.75),
                layer(ring, new Transform2D(0.1, -0.05, 0.5, 0.3), 2, RED, 0.5),
                layer(geometry(T2), new Transform2D(-0.2, 0.2, 0.4, -1.1), 9, GREEN, 0.25),
                layer(circle, GOLD_POSES.get(7), 2, texture(checker(5, 3, ColorSpace.LINEAR)), 1));
    }

    private Layer layer(VisualGeometry geometry, Transform2D pose, int ordinal, Fill fill, double alpha) {
        return new Layer(new ShapeInstance(geometry, pose, ordinal), new Appearance(fill, alpha));
    }

    private Texture texture(RgbaImage image) {
        return new Texture(image);
    }

    /** A checker of two colors with a varying alpha, so every channel and the texel alpha matter. */
    private RgbaImage checker(int width, int height, ColorSpace colorSpace) {
        double[] red = new double[width * height];
        double[] green = new double[width * height];
        double[] blue = new double[width * height];
        double[] alpha = new double[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int at = y * width + x;
                boolean dark = (x + y) % 2 == 0;
                red[at] = dark ? 40 / 255.0 : 230 / 255.0;
                green[at] = (x * 255 / Math.max(1, width - 1)) / 255.0;
                blue[at] = dark ? 1 : 10 / 255.0;
                alpha[at] = y == 0 ? 0 : (128 + (at * 31) % 128) / 255.0;
            }
        }
        return image(width, height, red, green, blue, alpha, colorSpace);
    }

    private RgbaImage image(int width, int height, double[] red, double[] green, double[] blue, double[] alpha,
            ColorSpace colorSpace) {
        return ok(RgbaImage.of(
                ok(ImagePlane.of(width, height, red, colorSpace)),
                ok(ImagePlane.of(width, height, green, colorSpace)),
                ok(ImagePlane.of(width, height, blue, colorSpace)),
                ok(ImagePlane.of(width, height, alpha, ColorSpace.LINEAR))));
    }

    private RgbaImage transparent(int n, ColorSpace out) {
        double[] zeros = new double[n * n];
        return image(n, n, zeros, zeros, zeros, zeros, out);
    }

    /**
     * Asserts one pixel bit for bit. For a {@code LINEAR} image the expected color is linear. For an {@code SRGB}
     * image it is the sRGB value of the fill, compared after the codec's own round trip, which is exact to
     * {@code 1e-12} and not to the last bit ({@code toSrgb(1.0)} is {@code 0.9999999999999999}).
     */
    private void assertPixel(RgbaImage image, int x, int y, double r, double g, double b, double alpha) {
        String at = " at " + x + "," + y;
        boolean srgb = image.colorSpace() == ColorSpace.SRGB;
        assertEquals(srgb ? roundTrip(r) : r, image.r().sample(x, y), "r" + at);
        assertEquals(srgb ? roundTrip(g) : g, image.g().sample(x, y), "g" + at);
        assertEquals(srgb ? roundTrip(b) : b, image.b().sample(x, y), "b" + at);
        assertEquals(alpha, image.alpha().sample(x, y), "alpha" + at);
    }

    private double roundTrip(double srgb) {
        return SrgbCodec.toSrgb(SrgbCodec.toLinear(srgb));
    }

    /** The pixels of a 64x64 render of {@code layer} alone whose alpha disagrees with {@code mask}. */
    private int pixelsOffTheMask(Layer layer, BinaryMask mask) {
        RgbaImage image = ok(compositor.render(List.of(layer), 64, 64, ColorSpace.SRGB));
        int count = 0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                if (image.alpha().sample(x, y) > 0 != mask.get(x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    private int covered(RgbaImage image) {
        int count = 0;
        for (double alpha : image.alpha().samples()) {
            if (alpha > 0) {
                count++;
            }
        }
        return count;
    }

    private long[] bits(RgbaImage image) {
        return Arrays.stream(new double[][] {
                image.r().samples(), image.g().samples(), image.b().samples(), image.alpha().samples()})
                .flatMapToDouble(Arrays::stream)
                .mapToLong(Double::doubleToRawLongBits)
                .toArray();
    }

    /**
     * Direct mask filling: one {@link InstanceRasterizer} mask per layer, then the Section 5 blend pixel by pixel in
     * draw order. It shares no loop with the compositor, only the public mask render and the public pose map.
     */
    private RgbaImage reference(List<Layer> layers, int n, ColorSpace out) {
        List<Layer> ordered = new ArrayList<>(layers);
        ordered.sort(Comparator.comparingInt((Layer layer) -> layer.instance().ordinal()));
        List<BinaryMask> masks = new ArrayList<>();
        for (Layer layer : ordered) {
            masks.add(ok(new InstanceRasterizer().render(layer.instance(), n)));
        }
        double[] red = new double[n * n];
        double[] green = new double[n * n];
        double[] blue = new double[n * n];
        double[] alpha = new double[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double r = 0;
                double g = 0;
                double b = 0;
                double a = 0;
                for (int i = 0; i < ordered.size(); i++) {
                    if (!masks.get(i).get(x, y)) {
                        continue;
                    }
                    double[] source = source(ordered.get(i), (x + 0.5) / n, (y + 0.5) / n);
                    r = source[0] * source[3] + r * (1 - source[3]);
                    g = source[1] * source[3] + g * (1 - source[3]);
                    b = source[2] * source[3] + b * (1 - source[3]);
                    a = source[3] + a * (1 - source[3]);
                }
                int at = y * n + x;
                red[at] = encode(a == 0 ? 0 : r / a, out);
                green[at] = encode(a == 0 ? 0 : g / a, out);
                blue[at] = encode(a == 0 ? 0 : b / a, out);
                alpha[at] = a;
            }
        }
        return image(n, n, red, green, blue, alpha, out);
    }

    private double encode(double linear, ColorSpace out) {
        return out == ColorSpace.SRGB ? SrgbCodec.toSrgb(linear) : linear;
    }

    /** The linear color and the alpha of {@code layer} at the unit square point {@code (px, py)}. */
    private double[] source(Layer layer, double px, double py) {
        double layerAlpha = layer.appearance().alpha();
        return switch (layer.appearance().fill()) {
            case Flat flat -> new double[] {SrgbCodec.toLinear(flat.r()), SrgbCodec.toLinear(flat.g()),
                    SrgbCodec.toLinear(flat.b()), layerAlpha};
            case Texture texture -> {
                RgbaImage linear = texture.image().toLinear();
                double[] uv = layer.instance().transform().applyInverse(px, py);
                int tx = Math.min((int) Math.floor(uv[0] * linear.width()), linear.width() - 1);
                int ty = Math.min((int) Math.floor(uv[1] * linear.height()), linear.height() - 1);
                yield new double[] {linear.r().sample(tx, ty), linear.g().sample(tx, ty), linear.b().sample(tx, ty),
                        layerAlpha * linear.alpha().sample(tx, ty)};
            }
        };
    }
}
