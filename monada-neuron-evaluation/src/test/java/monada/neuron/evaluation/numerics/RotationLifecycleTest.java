package monada.neuron.evaluation.numerics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import monada.neuron.evaluation.numerics.RotationLifecycle.CompiledGeometry;
import monada.neuron.evaluation.numerics.RotationLifecycle.CompiledLayer;
import monada.neuron.evaluation.numerics.RotationLifecycle.Layer;
import monada.neuron.evaluation.numerics.RotationLifecycle.Representation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class RotationLifecycleTest {

    private RotationLifecycle lifecycle(Representation representation, TrigArm arm, int layers, int renders, int change) {
        return new RotationLifecycle(representation, arm, layers, renders, change, 32);
    }

    private long count(RotationLifecycle lifecycle, Class<?> type) {
        return lifecycle.retained(lifecycle.construct()).stream().filter(type::isInstance).count();
    }

    @ParameterizedTest
    @EnumSource(Representation.class)
    void everyRepresentationPaintsTheSameBits(Representation representation) {
        for (int layers : new int[] {1, 8, 256}) {
            RotationLifecycle plain = lifecycle(Representation.PLAIN, TrigArm.STRICT, layers, 1, 0);
            for (TrigArm arm : new TrigArm[] {TrigArm.STRICT, TrigArm.PORT, TrigArm.PORT_SHARED}) {
                RotationLifecycle candidate = lifecycle(representation, arm, layers, 1, 0);
                assertArrayEquals(bits(plain.renderOnce(plain.construct())),
                        bits(candidate.renderOnce(candidate.construct())));
                for (int change : new int[] {0, 100}) {
                    assertEquals(lifecycle(Representation.PLAIN, TrigArm.STRICT, layers, 4, change).run(),
                            lifecycle(representation, arm, layers, 4, change).run());
                }
            }
        }
    }

    private long[] bits(double[][] planes) {
        return Arrays.stream(planes).flatMapToDouble(Arrays::stream).mapToLong(Double::doubleToRawLongBits).toArray();
    }

    @Test
    void changingRotationsChangesPixels() {
        assertTrue(lifecycle(Representation.PLAIN, TrigArm.STRICT, 8, 4, 0).run()
                != lifecycle(Representation.PLAIN, TrigArm.STRICT, 8, 4, 100).run());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 8, 256})
    void onlyTheSharedRepresentationKeepsOneCompiledGeometryForAllItsLayers(int layers) {
        assertEquals(Math.min(4, layers),
                count(lifecycle(Representation.PREPARED_SHARED, TrigArm.STRICT, layers, 1, 0), CompiledGeometry.class));
        assertEquals(layers,
                count(lifecycle(Representation.PREPARED_OWN, TrigArm.STRICT, layers, 1, 0), CompiledGeometry.class));
    }

    @Test
    void aNewPoseKeepsTheSharedGeometryAndTheControlRebuildsIt() {
        assertTrue(keepsGeometryAfterANewPose(Representation.PREPARED_SHARED));
        assertFalse(keepsGeometryAfterANewPose(Representation.PREPARED_OWN));
    }

    private boolean keepsGeometryAfterANewPose(Representation representation) {
        RotationLifecycle lifecycle = lifecycle(representation, TrigArm.STRICT, 8, 1, 0);
        Layer[] layers = (Layer[]) lifecycle.construct();
        int square = 6;
        CompiledGeometry before = ((CompiledLayer) layers[square]).geometry();
        return ((CompiledLayer) lifecycle.repose(layers, square, 0.5)).geometry() == before;
    }

    @Test
    void theFootprintSeesPreparedFieldsAndTheCostOfUnsharedGeometry() {
        RotationFootprint footprint = new RotationFootprint();
        long plain = footprint.retained(Representation.PLAIN, 256);
        long posed = footprint.retained(Representation.PREPARED_POSE, 256);
        long shared = footprint.retained(Representation.PREPARED_SHARED, 256);
        long own = footprint.retained(Representation.PREPARED_OWN, 256);
        assertEquals(256 * 2 * Double.BYTES, posed - plain, "two doubles for each layer");
        assertTrue(shared > posed, "the compiled geometries are counted");
        assertEquals(0, (own - shared) % 252);
        assertTrue(own - shared >= 252 * 2 * Double.BYTES, "252 more compiled geometries than the shared ones");
    }
}
