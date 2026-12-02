// ABOUTME: Tests the public instance render path of issue #146: result order, the two pixel rule and clipping.
// ABOUTME: Also checks that a hypothesis render of issue #144 goes through the same path (spec 0015, AC-7 to AC-9).
package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.BASE_POSE;
import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.GOLD_POSES;
import static monada.neuron.visual.VisualFixtures.NOTCH;
import static monada.neuron.visual.VisualFixtures.SQUARE;
import static monada.neuron.visual.VisualFixtures.T1;
import static monada.neuron.visual.VisualFixtures.T2;
import static monada.neuron.visual.VisualFixtures.T3;
import static monada.neuron.visual.VisualFixtures.TWO_CIRCLES;
import static monada.neuron.visual.VisualFixtures.geometry;
import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static monada.neuron.visual.VisualFixtures.triangle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
