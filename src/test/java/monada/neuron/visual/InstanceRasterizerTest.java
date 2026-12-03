// ABOUTME: Tests the public instance render path of issue #146: result order, the two pixel rule and clipping.
// ABOUTME: Also checks that a hypothesis render of issue #144 goes through the same path (spec 0015, AC-7 to AC-9).
package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.BASE_POSE;
import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.GOLD_POSES;
import static monada.neuron.visual.VisualFixtures.NOTCH;
import static monada.neuron.visual.VisualFixtures.RING;
import static monada.neuron.visual.VisualFixtures.SQUARE;
import static monada.neuron.visual.VisualFixtures.T1;
import static monada.neuron.visual.VisualFixtures.T2;
import static monada.neuron.visual.VisualFixtures.T3;
import static monada.neuron.visual.VisualFixtures.TWO_CIRCLES;
import static monada.neuron.visual.VisualFixtures.circle;
import static monada.neuron.visual.VisualFixtures.geometry;
import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static monada.neuron.visual.VisualFixtures.triangle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InstanceRasterizerTest {

    private final InstanceRasterizer rasterizer = new InstanceRasterizer();
    private final VisualGeometry circle = geometry(CIRCLE);
    private final VisualGeometry t3 = geometry(T3);

    @Test
    void aRenderIsTheCenterRuleRasterOfTheGeometryAtTheInstancePose() {
        for (Transform2D pose : GOLD_POSES) {
            for (int n : new int[] {1, 32, 64}) {
                if (!InstanceRasterizer.rendersAtLeastTwoPixels(t3, pose, n)) {
                    continue;
                }
                BinaryMask mask = ok(rasterizer.render(new ShapeInstance(t3, pose, 3), n));

                assertEquals(n, mask.width());
                assertEquals(n, mask.height());
                assertEquals(new CenterRuleRasterizer().render(T3, pose, n), mask);
            }
        }
    }

    @Test
    void aNullInstanceIsACallerBug() {
        assertThrows(IllegalArgumentException.class, () -> rasterizer.render(null, 32));
        assertThrows(IllegalArgumentException.class, () -> rasterizer.render(null, 0));
    }

    @Test
    void anUnsupportedSizeIsRejectedBeforeTheTwoPixelRule() {
        ShapeInstance tiny = new ShapeInstance(circle, new Transform2D(0, 0, 0.001, 0), 0);
        ShapeInstance base = new ShapeInstance(circle, BASE_POSE, 0);

        for (int n : new int[] {0, -1, 65, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(rasterizer.render(tiny, n)));
            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(rasterizer.render(base, n)));
        }
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(rasterizer.render(tiny, 32)));
        assertEquals(1, ok(rasterizer.render(new ShapeInstance(circle, new Transform2D(0, 0, 2, 0), 0), 1))
                .cardinality());
        assertEquals(64, ok(rasterizer.render(base, 64)).width());
    }

    @Test
    void twoRendersOfEqualInstancesAreEqual() {
        ShapeInstance first = new ShapeInstance(t3, GOLD_POSES.get(6), 4);
        ShapeInstance second = new ShapeInstance(geometry(T3), GOLD_POSES.get(6), 4);

        assertEquals(first, second);
        assertEquals(ok(rasterizer.render(first, 64)), ok(rasterizer.render(second, 64)));
        assertEquals(ok(rasterizer.render(first, 64)), ok(new InstanceRasterizer().render(first, 64)));
    }

    @Test
    void aRenderExactlyAtTwoPixelsPassesAndTheNextSmallerScaleIsRejected() {
        double atTwo = 2.0 / 32;

        assertEquals(4, ok(rasterizer.render(new ShapeInstance(circle, new Transform2D(0, 0, atTwo, 0), 0), 32))
                .cardinality());
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(rasterizer.render(
                new ShapeInstance(circle, new Transform2D(0, 0, Math.nextDown(atTwo), 0), 0), 32)));
    }

    @Test
    void aNeedleThinShapeIsRejectedEvenWhenItsLongSideIsLarge() {
        Triangle needle = triangle(2048, 2000, 4096, 2096, 0, 2096);
        VisualGeometry thin = geometry(needle);
        assertEquals(needle, thin.primitive());

        // Long side 24 px, short side 96 / 4096 * 0.75 * 32 = 0.5625 px.
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(rasterizer.render(new ShapeInstance(thin, BASE_POSE, 0), 32)));
        assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(thin, BASE_POSE, 32));
        assertTrue(InstanceRasterizer.rendersAtLeastTwoPixels(thin, new Transform2D(0, 0, 4, 0), 64));
    }

    @Test
    void aCompositeIsMeasuredOnTheUnionOfItsPartsWithHolesLeftOut() {
        VisualGeometry twoCircles = geometry(TWO_CIRCLES);
        VisualGeometry notch = geometry(NOTCH);
        // Two circles of radius 964 side by side: the union is 4096 wide and 1928 high, so the height decides.
        double floor = 2 / (1928 / 4096.0 * 32);

        Transform2D above = new Transform2D(0, 0, floor * 1.001, 0);
        Transform2D below = new Transform2D(0, 0, floor * 0.999, 0);
        assertTrue(InstanceRasterizer.rendersAtLeastTwoPixels(twoCircles, above, 32));
        assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(twoCircles, below, 32));
        // The notch is a full square with a hole of side 410: the hole does not shrink the measured box.
        assertTrue(InstanceRasterizer.rendersAtLeastTwoPixels(notch, new Transform2D(0, 0, 2.0 / 32, 0), 32));
        assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(notch, new Transform2D(0, 0, Math.nextDown(2.0 / 32), 0),
                32));
    }

    // covers: AC-8 (a hole that reaches past the parts must not move the two pixel floor)
    @Test
    void aHoleThatReachesPastThePartsDoesNotChangeTheTwoPixelRule() {
        // The parts are the two circles (union 4096 wide, 1928 high). The hole is 3000 high, so a box that
        // counted it would be 3000 on its smaller side and the floor would drop by a third.
        Composite pierced = new Composite(TWO_CIRCLES.parts(), List.of(circle(2048, 2048, 1500)));
        VisualGeometry geometry = geometry(pierced);
        assertEquals(pierced, geometry.primitive());
        double partsFloor = 2 / (1928 / 4096.0 * 32);
        double holeFloor = 2 / (3000 / 4096.0 * 32);

        assertTrue(InstanceRasterizer.rendersAtLeastTwoPixels(geometry, new Transform2D(0, 0, partsFloor * 1.001, 0),
                32));
        assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(geometry, new Transform2D(0, 0, partsFloor * 0.999, 0),
                32));
        assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(geometry, new Transform2D(0, 0, holeFloor * 1.001, 0),
                32));
        assertEquals(InstanceRasterizer.minimumScale(geometry(TWO_CIRCLES), 32),
                InstanceRasterizer.minimumScale(geometry, 32));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(rasterizer.render(
                new ShapeInstance(geometry, new Transform2D(0, 0, holeFloor * 1.001, 0), 0), 32)));
    }

    @Test
    void theMinimumScaleIsTheSmallestScaleTheTwoPixelRuleAccepts() {
        for (VisualGeometry geometry : List.of(circle, t3, geometry(TWO_CIRCLES), geometry(T1))) {
            for (int n : new int[] {32, 64}) {
                double minimum = InstanceRasterizer.minimumScale(geometry, n);

                assertTrue(InstanceRasterizer.rendersAtLeastTwoPixels(geometry, new Transform2D(0, 0, minimum, 0), n));
                assertFalse(InstanceRasterizer.rendersAtLeastTwoPixels(geometry,
                        new Transform2D(0, 0, Math.nextDown(minimum), 0), n));
            }
        }
    }

    @Test
    void aHypothesisRenderIsTheInstanceRender() {
        for (ShapePrimitive shape : List.of(CIRCLE, SQUARE, T1, T2, T3)) {
            VisualGeometry geometry = geometry(shape);
            for (Transform2D pose : GOLD_POSES) {
                for (int n : new int[] {32, 64}) {
                    ShapeHypothesis hypothesis = new ShapeHypothesis(geometry, pose, 0.5, 5);

                    assertEquals(rasterizer.render(new ShapeInstance(geometry, pose, 0), n), hypothesis.render(n),
                            shape + " at " + pose + " and " + n);
                }
            }
            ShapeHypothesis tiny = new ShapeHypothesis(geometry, new Transform2D(0, 0, 0.01, 0), 0.5, 0);
            ShapeInstance tinyInstance = new ShapeInstance(geometry, tiny.pose(), 0);

            assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(tiny.render(65)));
            assertEquals(rasterizer.render(tinyInstance, 65), tiny.render(65));
            assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(tiny.render(32)));
            assertEquals(rasterizer.render(tinyInstance, 32), tiny.render(32));
        }
    }

    @Test
    void anInstanceWhollyOutsideTheRasterRendersAnEmptyMask() {
        BinaryMask mask = ok(rasterizer.render(new ShapeInstance(t3, new Transform2D(2, 0, 0.75, 0), 0), 32));

        assertEquals(32, mask.width());
        assertEquals(0, mask.cardinality());
    }

    @Test
    void aNegativeTranslationShiftsTheRenderAndDropsTheColumnsThatLeaveTheRaster() {
        int n = 32;
        // -0.375 is dyadic and 12 pixels wide at 32, so every term of the inverse map is exact.
        BinaryMask base = ok(rasterizer.render(new ShapeInstance(t3, BASE_POSE, 0), n));
        BinaryMask moved = ok(rasterizer.render(new ShapeInstance(t3, new Transform2D(-0.375, 0, 0.75, 0), 0), n));

        int dropped = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                boolean expected = x + 12 < n && base.get(x + 12, y);
                assertEquals(expected, moved.get(x, y), "(" + x + ", " + y + ")");
                if (x < 12 && base.get(x, y)) {
                    dropped++;
                }
            }
        }
        assertTrue(dropped > 0, "the shift must clip some foreground");
        assertEquals(base.cardinality() - dropped, moved.cardinality());
    }

    // covers: AC-7, AC-8 (every size, with the rule written out for shapes whose smaller side is exactly 1)
    @Test
    void everySizeFromOneToSixtyFourGivesAnNByNMaskOrTheTwoPixelRejection() {
        for (ShapePrimitive shape : List.of(CIRCLE, SQUARE)) {
            VisualGeometry geometry = geometry(shape);
            for (double scale : new double[] {0.75, 0.1, 0.05, 2.0 / 64}) {
                ShapeInstance instance = new ShapeInstance(geometry, new Transform2D(0, 0, scale, 0), 0);
                for (int n = 1; n <= 64; n++) {
                    Result<BinaryMask> result = rasterizer.render(instance, n);

                    if (scale * n >= 2) {
                        assertEquals(n, ok(result).width(), shape + " scale " + scale + " n " + n);
                        assertEquals(n, ok(result).height(), shape + " scale " + scale + " n " + n);
                        assertTrue(ok(result).cardinality() > 0, shape + " scale " + scale + " n " + n);
                    } else {
                        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(result),
                                shape + " scale " + scale + " n " + n);
                    }
                }
            }
        }
    }

    // covers: AC-1, AC-7 (the ordinal is draw order only and never reaches a pixel)
    @Test
    void theOrdinalNeverChangesTheRender() {
        Transform2D pose = GOLD_POSES.get(3);
        BinaryMask reference = ok(rasterizer.render(new ShapeInstance(t3, pose, 0), 64));

        for (int ordinal : new int[] {1, -1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertEquals(reference, ok(rasterizer.render(new ShapeInstance(t3, pose, ordinal), 64)));
        }
    }

    // covers: AC-7 (a composite instance renders its parts with its holes left as background)
    @Test
    void aCompositeInstanceRendersItsPartsAndLeavesItsHolesAsBackground() {
        BinaryMask disc = ok(rasterizer.render(new ShapeInstance(circle, BASE_POSE, 0), 32));
        BinaryMask ring = ok(rasterizer.render(new ShapeInstance(geometry(RING), BASE_POSE, 0), 32));

        assertEquals(new CenterRuleRasterizer().render(RING, BASE_POSE, 32), ring);
        assertTrue(disc.get(16, 16));
        assertFalse(ring.get(16, 16));
        assertTrue(ring.cardinality() < disc.cardinality());
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                assertTrue(!ring.get(x, y) || disc.get(x, y), "ring pixel outside the disc at (" + x + ", " + y + ")");
            }
        }
    }

    // covers: AC-7 (clipping at the bottom edge, the vertical twin of the negative translation test)
    @Test
    void aPositiveVerticalTranslationShiftsTheRenderAndDropsTheRowsThatLeaveTheRaster() {
        int n = 32;
        // 0.375 is dyadic and 12 pixels high at 32, so every term of the inverse map is exact.
        BinaryMask base = ok(rasterizer.render(new ShapeInstance(circle, BASE_POSE, 0), n));
        BinaryMask moved = ok(rasterizer.render(new ShapeInstance(circle, new Transform2D(0, 0.375, 0.75, 0), 0), n));

        int dropped = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                boolean expected = y >= 12 && base.get(x, y - 12);
                assertEquals(expected, moved.get(x, y), "(" + x + ", " + y + ")");
                if (y >= n - 12 && base.get(x, y)) {
                    dropped++;
                }
            }
        }
        assertTrue(dropped > 0, "the shift must clip some foreground");
        assertEquals(base.cardinality() - dropped, moved.cardinality());
    }

    // covers: AC-4, AC-7 (the pose operation does not police the render size; the rasterizer does)
    @Test
    void anInstanceScaledBelowTwoPixelsIsAValidInstanceThatTheRenderRejects() {
        ShapeInstance base = new ShapeInstance(circle, BASE_POSE, 0);
        ShapeInstance shrunk = ok(base.scaledBy(0.0625));

        assertEquals(32, ok(rasterizer.render(base, 32)).width());
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(rasterizer.render(shrunk, 32)));
        assertEquals(base.transform(), ok(shrunk.scaledBy(16)).transform());
    }

    // covers: AC-7 (the class comment promises one rasterizer is safe to share across threads)
    @Test
    void oneRasterizerSharedAcrossThreadsGivesTheSerialMasks() {
        List<ShapeInstance> instances = new ArrayList<>();
        for (ShapePrimitive shape : List.of(CIRCLE, SQUARE, T1, T2, T3, RING, NOTCH)) {
            for (Transform2D pose : GOLD_POSES) {
                instances.add(new ShapeInstance(geometry(shape), pose, instances.size()));
            }
        }
        List<Result<BinaryMask>> serial = instances.stream().map(instance -> rasterizer.render(instance, 64)).toList();

        for (int round = 0; round < 8; round++) {
            List<Result<BinaryMask>> parallel = instances.parallelStream()
                    .map(instance -> rasterizer.render(instance, 64)).toList();

            assertEquals(serial, parallel);
        }
    }
}
