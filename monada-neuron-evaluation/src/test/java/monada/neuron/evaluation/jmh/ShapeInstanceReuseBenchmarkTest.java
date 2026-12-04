// ABOUTME: Smoke test of the shape instance reuse benchmark: runs its setup and every arm once as plain methods.
// ABOUTME: Shows that each arm does the work it is timed for before any JMH number is read (spec 0015, AC-13).
package monada.neuron.evaluation.jmh;

import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.Triangle;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShapeInstanceReuseBenchmarkTest {

    private ShapeInstanceReuseBenchmark benchmark(int geometries, int instancesPerGeometry, int size) {
        var benchmark = new ShapeInstanceReuseBenchmark();
        benchmark.geometries = geometries;
        benchmark.instancesPerGeometry = instancesPerGeometry;
        benchmark.size = size;
        benchmark.setup();
        return benchmark;
    }

    private int distinctGeometryObjects(ShapeInstance[] instances) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        for (ShapeInstance instance : instances) {
            seen.put(instance.geometry(), true);
        }
        return seen.size();
    }

    @Test
    void theReferenceArmBuildsEveryInstanceOnTheSharedGeometries() {
        ShapeInstance[] instances = benchmark(5, 8, 32).instancesByReference();

        assertEquals(40, instances.length);
        assertEquals(5, distinctGeometryObjects(instances));
        for (int i = 0; i < instances.length; i++) {
            assertEquals(i, instances[i].ordinal());
        }
        assertNotSame(instances[0].transform(), instances[8].transform());
        assertEquals(instances[0].transform(), instances[8].transform());
    }

    @Test
    void theCopyArmBuildsAFreshEqualGeometryPerInstance() {
        var benchmark = benchmark(5, 8, 32);
        ShapeInstance[] shared = benchmark.instancesByReference();
        ShapeInstance[] copied = benchmark.geometryCopyPerInstance();

        assertEquals(40, copied.length);
        assertEquals(40, distinctGeometryObjects(copied));
        assertTrue(Arrays.equals(shared, copied), "both arms describe the same instances");
    }

    @Test
    void theRasterArmRendersEveryInstanceAtTheRequestedSize() {
        BinaryMask[] masks = benchmark(5, 8, 32).rasterPerInstance();

        assertEquals(40, masks.length);
        for (BinaryMask mask : masks) {
            assertEquals(32, mask.width());
            assertTrue(mask.cardinality() > 0);
        }
    }

    @Test
    void theRenderArmReturnsOneCompleteMask() {
        Result<BinaryMask> result = benchmark(5, 8, 32).renderOneInstance();

        BinaryMask mask = switch (result) {
            case Result.Ok<BinaryMask>(BinaryMask rendered) -> rendered;
            case Result.Rejected<BinaryMask> rejected -> fail("the render arm was rejected: " + rejected);
        };
        assertEquals(32, mask.width());
        assertEquals(32, mask.height());
    }

    @Test
    void oneGeometryMeansTheScaleneCatalogueTriangle() {
        ShapeInstance[] instances = benchmark(1, 256, 64).instancesByReference();

        assertEquals(256, instances.length);
        assertEquals(1, distinctGeometryObjects(instances));
        assertInstanceOf(Triangle.class, instances[0].geometry().primitive());
    }
}
