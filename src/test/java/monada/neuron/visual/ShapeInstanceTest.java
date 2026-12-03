// ABOUTME: Tests the shape instance record of issue #146: its fields, the shared geometry reference and equality.
// ABOUTME: Covers the three pose operations, the gold poses of Section 8.4 and the no aliasing rule (spec 0015).
package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.BASE_POSE;
import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.GOLD_POSES;
import static monada.neuron.visual.VisualFixtures.T2;
import static monada.neuron.visual.VisualFixtures.T3;
import static monada.neuron.visual.VisualFixtures.geometry;
import static monada.neuron.visual.VisualFixtures.ok;
import static monada.neuron.visual.VisualFixtures.rejection;
import static monada.neuron.visual.VisualFixtures.triangle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShapeInstanceTest {

    private final VisualGeometry t3 = geometry(T3);

    @Test
    void anInstanceHasExactlyAGeometryATransformAndAnOrdinal() {
        List<String> components = Arrays.stream(ShapeInstance.class.getRecordComponents())
                .map(RecordComponent::getName).toList();
        ShapeInstance instance = new ShapeInstance(t3, BASE_POSE, 7);

        assertEquals(List.of("geometry", "transform", "ordinal"), components);
        assertSame(t3, instance.geometry());
        assertSame(BASE_POSE, instance.transform());
        assertEquals(7, instance.ordinal());
    }

    @Test
    void aNullGeometryOrTransformIsACallerBug() {
        assertThrows(IllegalArgumentException.class, () -> new ShapeInstance(null, BASE_POSE, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeInstance(t3, null, 0));
    }

    @Test
    void theOrdinalAcceptsEveryInt() {
        assertEquals(Integer.MIN_VALUE, new ShapeInstance(t3, BASE_POSE, Integer.MIN_VALUE).ordinal());
        assertEquals(Integer.MAX_VALUE, new ShapeInstance(t3, BASE_POSE, Integer.MAX_VALUE).ordinal());
        assertEquals(-1, new ShapeInstance(t3, BASE_POSE, -1).ordinal());
    }

    @Test
    void equalityIsByGeometryTransformAndOrdinal() {
        ShapeInstance instance = new ShapeInstance(t3, BASE_POSE, 1);

        assertEquals(instance, new ShapeInstance(geometry(T3), new Transform2D(0, 0, 0.75, 0), 1));
        assertEquals(instance.hashCode(),
                new ShapeInstance(geometry(T3), new Transform2D(0, 0, 0.75, 0), 1).hashCode());
        assertNotEquals(instance, new ShapeInstance(geometry(CIRCLE), BASE_POSE, 1));
        assertNotEquals(instance, new ShapeInstance(t3, new Transform2D(0, 0, 0.5, 0), 1));
        assertNotEquals(instance, new ShapeInstance(t3, BASE_POSE, 2));
    }

    @Test
    void manyInstancesShareOneGeometryByReferenceAndOperationsKeepItAndTheOrdinal() {
        for (int i = 0; i < 256; i++) {
            Transform2D pose = new Transform2D(i / 256.0 - 0.5, 0.25 - i / 512.0, 0.25 + i / 256.0, i / 128.0 - 1);
            ShapeInstance instance = new ShapeInstance(t3, pose, i - 128);

            assertSame(t3, instance.geometry());
            for (Result<ShapeInstance> result : List.of(instance.translatedBy(0.125, -0.125), instance.scaledBy(1.5),
                    instance.rotatedBy(0.75))) {
                ShapeInstance moved = ok(result);

                assertSame(t3, moved.geometry());
                assertEquals(i - 128, moved.ordinal());
                assertNotEquals(pose, moved.transform());
            }
            assertEquals(pose, instance.transform());
        }
    }

    @Test
    void translatedByAddsToTheTranslationOnly() {
        ShapeInstance instance = new ShapeInstance(t3, new Transform2D(0.25, -0.5, 0.75, 1), 3);

        assertEquals(new Transform2D(0.25 + 0.2, -0.5 + -0.1, 0.75, 1),
                ok(instance.translatedBy(0.2, -0.1)).transform());
        assertEquals(instance, ok(instance.translatedBy(0, 0)));
        assertEquals(instance, ok(instance.translatedBy(-0.0, -0.0)));
    }

    @Test
    void aTranslationSumOnABoundIsOkAndOneStepBeyondIsRejected() {
        ShapeInstance instance = new ShapeInstance(t3, new Transform2D(0.5, 0.5, 0.75, 0), 0);

        assertEquals(2.0, ok(instance.translatedBy(1.5, 0)).transform().tx());
        assertEquals(-1.0, ok(instance.translatedBy(-1.5, 0)).transform().tx());
        assertEquals(2.0, ok(instance.translatedBy(0, 1.5)).transform().ty());
        assertEquals(-1.0, ok(instance.translatedBy(0, -1.5)).transform().ty());
        // From translation 0 the sum is the delta itself, so one step past a bound is exact.
        ShapeInstance origin = new ShapeInstance(t3, BASE_POSE, 0);
        assertEquals(2.0, ok(origin.translatedBy(2, 2)).transform().tx());
        assertEquals(-1.0, ok(origin.translatedBy(-1, -1)).transform().ty());
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(origin.translatedBy(Math.nextUp(2.0), 0)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(origin.translatedBy(Math.nextDown(-1.0), 0)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(origin.translatedBy(0, Math.nextUp(2.0))));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(origin.translatedBy(0, Math.nextDown(-1.0))));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(instance.translatedBy(Double.MAX_VALUE, 0)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE,
                rejection(instance.translatedBy(0, -Double.MAX_VALUE)));
    }

    @Test
    void aTranslationThatIsNotFiniteIsACallerBug() {
        ShapeInstance instance = new ShapeInstance(t3, BASE_POSE, 0);

        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> instance.translatedBy(bad, 0));
            assertThrows(IllegalArgumentException.class, () -> instance.translatedBy(0, bad));
        }
    }

    @Test
    void scaledByMultipliesTheScaleOnly() {
        ShapeInstance instance = new ShapeInstance(t3, new Transform2D(0.25, -0.5, 0.75, 1), 3);

        assertEquals(new Transform2D(0.25, -0.5, 0.75 * 0.9, 1), ok(instance.scaledBy(0.9)).transform());
        assertEquals(new Transform2D(0.25, -0.5, 3, 1), ok(instance.scaledBy(4)).transform());
        assertEquals(instance, ok(instance.scaledBy(1)));
    }

    @Test
    void aScaleProductOfZeroOrInfinityIsRejected() {
        ShapeInstance smallest = new ShapeInstance(t3, new Transform2D(0, 0, Double.MIN_VALUE, 0), 0);
        ShapeInstance largest = new ShapeInstance(t3, new Transform2D(0, 0, Double.MAX_VALUE, 0), 0);

        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(smallest.scaledBy(0.5)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(largest.scaledBy(2)));
        assertEquals(Double.MIN_VALUE, ok(smallest.scaledBy(1)).transform().scale());
        assertEquals(Double.MAX_VALUE, ok(largest.scaledBy(1)).transform().scale());
    }

    @Test
    void aScaleFactorThatIsNotFiniteAndAboveZeroIsACallerBug() {
        ShapeInstance instance = new ShapeInstance(t3, BASE_POSE, 0);

        for (double bad : new double[] {0, -0.0, -1, Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> instance.scaledBy(bad), "factor " + bad);
        }
    }

    @Test
    void rotatedByAddsToTheRotationOnly() {
        ShapeInstance instance = new ShapeInstance(t3, new Transform2D(0.25, -0.5, 0.75, 1), 3);

        assertEquals(new Transform2D(0.25, -0.5, 0.75, 1 + 0.5), ok(instance.rotatedBy(0.5)).transform());
        assertEquals(new Transform2D(0.25, -0.5, 0.75, 1 + -2.5), ok(instance.rotatedBy(-2.5)).transform());
        assertEquals(instance, ok(instance.rotatedBy(0)));
    }

    @Test
    void aRotationSumOutsideTheRangeWrapsAndNeverRejects() {
        ShapeInstance instance = new ShapeInstance(t3, new Transform2D(0, 0, 0.75, 3), 0);
        ShapeInstance unturned = new ShapeInstance(t3, BASE_POSE, 0);

        double wrapped = ok(instance.rotatedBy(1)).transform().rotation();
        assertEquals(4 - 2 * Math.PI, wrapped, 1e-15);
        assertTrue(wrapped < 0);
        assertEquals(Math.PI, ok(unturned.rotatedBy(-Math.PI)).transform().rotation());
        assertEquals(Math.PI, ok(unturned.rotatedBy(Math.PI)).transform().rotation());
        assertEquals(Math.PI, ok(unturned.rotatedBy(3 * Math.PI)).transform().rotation(), 1e-15);
        for (double radians : new double[] {1e6, -1e6, Double.MAX_VALUE, -Double.MAX_VALUE, Double.MIN_VALUE}) {
            double rotation = ok(instance.rotatedBy(radians)).transform().rotation();

            assertTrue(rotation > -Math.PI && rotation <= Math.PI, radians + " gave " + rotation);
        }
    }

    // covers: AC-5 (the range is open at -π: one step past π lands just above -π, exactly)
    @Test
    void aTurnOneStepPastPiLandsJustAboveMinusPi() {
        ShapeInstance half = new ShapeInstance(t3, new Transform2D(0, 0, 0.75, Math.PI), 0);

        double rotation = ok(half.rotatedBy(Math.ulp(Math.PI))).transform().rotation();

        assertEquals(-Math.nextDown(Math.PI), rotation);
        assertTrue(rotation > -Math.PI);
    }

    // covers: AC-3, AC-4 (a rejected operation leaves the receiver as it was, and it stays usable)
    @Test
    void aRejectedOperationLeavesTheInstanceUnchanged() {
        Transform2D pose = new Transform2D(1.5, -0.5, Double.MIN_VALUE, 1);
        ShapeInstance instance = new ShapeInstance(t3, pose, 9);

        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(instance.translatedBy(1, 0)));
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(instance.scaledBy(0.25)));

        assertEquals(new ShapeInstance(t3, pose, 9), instance);
        assertEquals(new Transform2D(2, -0.5, Double.MIN_VALUE, 1), ok(instance.translatedBy(0.5, 0)).transform());
    }

    @Test
    void fourQuarterTurnsComeBackToTheStart() {
        ShapeInstance turned = new ShapeInstance(t3, BASE_POSE, 0);
        for (int i = 0; i < 4; i++) {
            turned = ok(turned.rotatedBy(Math.PI / 2));
        }

        assertEquals(0, turned.transform().rotation(), 1e-15);
    }

    @Test
    void aNegativeZeroRotationIsStoredAsPositiveZero() {
        ShapeInstance unturned = new ShapeInstance(t3, BASE_POSE, 0);

        // The remainder of a whole negative turn is -0.0; the wrap divides by the double 2 * Math.PI.
        assertEquals(Double.doubleToRawLongBits(0.0),
                Double.doubleToRawLongBits(ok(unturned.rotatedBy(-2 * Math.PI)).transform().rotation()));
        assertEquals(Double.doubleToRawLongBits(0.0),
                Double.doubleToRawLongBits(ok(unturned.rotatedBy(-0.0)).transform().rotation()));
    }

    @Test
    void aRotationThatIsNotFiniteIsACallerBug() {
        ShapeInstance instance = new ShapeInstance(t3, BASE_POSE, 0);

        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> instance.rotatedBy(bad));
        }
    }

    /** One pose delta of Section 8.4; a component that the delta leaves out is its identity value. */
    private record Delta(double dx, double dy, double factor, double radians) {
    }

    private static final Delta[] NON_CIRCLE_DELTAS = {
            new Delta(0, 0, 1, 0),
            new Delta(0.2, -0.1, 1, 0),
            new Delta(0, 0, 0.5, 0),
            new Delta(0, 0, 0.25, 0),
            new Delta(0, 0, 1, Math.toRadians(30)),
            new Delta(0, 0, 1, Math.toRadians(45)),
            new Delta(0.1, 0.1, 0.5, Math.toRadians(15)),
            new Delta(0.4, 0, 1, 0)};

    /** Every order of translate ({@code 0}), scale ({@code 1}) and rotate ({@code 2}). */
    private static final int[][] ORDERS = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};

    private Transform2D posed(VisualGeometry geometry, Delta delta, int[] order) {
        ShapeInstance instance = new ShapeInstance(geometry, BASE_POSE, 0);
        for (int operation : order) {
            instance = ok(switch (operation) {
                case 0 -> instance.translatedBy(delta.dx(), delta.dy());
                case 1 -> instance.scaledBy(delta.factor());
                default -> instance.rotatedBy(delta.radians());
            });
        }
        return instance.transform();
    }

    @Test
    void thePoseDeltasOfSection84GiveTheGoldTransformsExactlyInEveryOrder() {
        for (int pose = 0; pose < 8; pose++) {
            for (int[] order : ORDERS) {
                assertEquals(GOLD_POSES.get(pose), posed(t3, NON_CIRCLE_DELTAS[pose], order),
                        "pose " + (pose + 1) + " in order " + Arrays.toString(order));
            }
        }
    }

    @Test
    void theCirclePoseDeltasOfSection84GiveTheGoldTransformsExactlyInEveryOrder() {
        VisualGeometry circle = geometry(CIRCLE);
        // Circle poses 1 to 4 and 8 are the non circle ones; 5 and 6 replace the two rotations. Pose 7 is left out:
        // its gold rotation is reported folded to 0, and an instance stores the rotation it was given.
        Map<Integer, Transform2D> gold = Map.of(
                1, GOLD_POSES.get(0), 2, GOLD_POSES.get(1), 3, GOLD_POSES.get(2), 4, GOLD_POSES.get(3),
                5, new Transform2D(0x0.0p0, 0x0.0p0, 0x1.599999999999ap-1, 0x0.0p0),
                6, new Transform2D(-0x1.3333333333333p-2, 0x1.3333333333333p-2, 0x1.8p-1, 0x0.0p0),
                8, GOLD_POSES.get(7));
        Map<Integer, Delta> deltas = Map.of(
                1, NON_CIRCLE_DELTAS[0], 2, NON_CIRCLE_DELTAS[1], 3, NON_CIRCLE_DELTAS[2], 4, NON_CIRCLE_DELTAS[3],
                5, new Delta(0, 0, 0.9, 0), 6, new Delta(-0.3, 0.3, 1, 0), 8, NON_CIRCLE_DELTAS[7]);

        assertEquals(7, gold.size());
        for (int pose : gold.keySet()) {
            for (int[] order : ORDERS) {
                assertEquals(gold.get(pose), posed(circle, deltas.get(pose), order),
                        "circle pose " + pose + " in order " + Arrays.toString(order));
            }
        }
    }

    @Test
    void shapesWithDifferentCanonicalPrimitivesNeverAliasEvenWhenTheirRendersAreEqual() {
        Triangle nudged = triangle(1476, 1065, 4096, 3031, 0, 3031);
        VisualGeometry other = geometry(nudged);
        InstanceRasterizer rasterizer = new InstanceRasterizer();

        assertEquals(nudged, other.primitive());
        assertNotEquals(t3, other);
        assertEquals(ok(rasterizer.render(new ShapeInstance(t3, BASE_POSE, 0), 32)),
                ok(rasterizer.render(new ShapeInstance(other, BASE_POSE, 0), 32)));
        assertNotEquals(new ShapeInstance(t3, BASE_POSE, 0), new ShapeInstance(other, BASE_POSE, 0));

        Map<ShapePrimitive, VisualGeometry> callerMap = new HashMap<>();
        for (VisualGeometry geometry : List.of(t3, other, geometry(T3), geometry(T2))) {
            callerMap.putIfAbsent(geometry.primitive(), geometry);
        }
        assertEquals(3, callerMap.size());
        assertSame(t3, callerMap.get(T3));
        assertSame(other, callerMap.get(nudged));
        assertNotEquals(geometry(T2), t3);
    }

    @Test
    void aMovedAndUniformlyScaledCopyIsTheSameGeometryAndAStretchedCopyIsNot() {
        // T2 at a quarter of its size, moved by whole grid steps: every numerator stays whole.
        Triangle movedQuarter = triangle(512 + 100, 256 + 300, 1024 + 100, 768 + 300, 100, 768 + 300);
        // T3 with every x numerator doubled: a stretch along one axis, which changes the shape.
        Triangle stretched = triangle(2 * 1475, 1065, 2 * 4096, 3031, 0, 3031);

        Canonicalized same = ok(VisualGeometry.canonicalize(movedQuarter));
        assertEquals(geometry(T2), same.geometry());
        assertEquals(0.25, same.pose().scale());
        assertNotEquals(t3, geometry(stretched));
    }
}
