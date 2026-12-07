// ABOUTME: Smoke test of the mask read share benchmark: runs its setup and every arm once as plain methods.
// ABOUTME: Shows that each arm does the work it is timed for before any JMH number is read (issue #216).
package monada.neuron.evaluation.jmh;

import monada.neuron.visual.AbstainReason;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.Result;
import monada.neuron.visual.SignedDistanceField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MaskReadShareBenchmarkTest {

    private MaskReadShareBenchmark benchmark(String workload, int size) {
        var benchmark = new MaskReadShareBenchmark();
        benchmark.workload = workload;
        benchmark.size = size;
        benchmark.setup();
        return benchmark;
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> fail("an arm was rejected: " + rejected);
        };
    }

    private int lit(boolean[] plane) {
        int lit = 0;
        for (boolean pixel : plane) {
            if (pixel) {
                lit++;
            }
        }
        return lit;
    }

    @ParameterizedTest
    @CsvSource({"circle,32", "circle,64", "triangle,32", "triangle,64", "noise,32", "noise,64", "empty,32",
            "empty,64"})
    void everyUnpackArmReturnsThePixelsOfTheMask(String workload, int size) {
        var benchmark = benchmark(workload, size);
        BinaryMask mask = benchmark.mask;
        boolean[] expected = new boolean[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                expected[y * size + x] = mask.get(x, y);
            }
        }

        assertEquals(size, mask.width());
        assertEquals(size, mask.height());
        assertArrayEquals(expected, benchmark.unpackPacked());
        assertArrayEquals(expected, benchmark.unpackBoolean());
        assertArrayEquals(expected, benchmark.unpackByte());
        assertArrayEquals(expected, benchmark.unpackWords());
        assertArrayEquals(expected, benchmark.unpackWordLoop());
        assertEquals(mask.cardinality(), lit(benchmark.unpackPacked()));
    }

    @ParameterizedTest
    @CsvSource({"circle,32,812", "circle,64,3228"})
    void theCircleIsTheDiscOfTheLayoutBenchmark(String workload, int size, int lit) {
        assertEquals(lit, benchmark(workload, size).mask.cardinality());
    }

    @ParameterizedTest
    @CsvSource({"triangle,32,115", "triangle,64,457"})
    void theTriangleIsTheTurnedScaleneOfTheFitterBenchmark(String workload, int size, int lit) {
        assertEquals(lit, benchmark(workload, size).mask.cardinality());
    }

    @ParameterizedTest
    @CsvSource({"32", "64"})
    void theNoiseMaskIsAboutHalfLit(int size) {
        int lit = benchmark("noise", size).mask.cardinality();

        assertTrue(lit > size * size * 2 / 5 && lit < size * size * 3 / 5, "lit=" + lit);
    }

    @ParameterizedTest
    @CsvSource({"circle,32", "circle,64", "triangle,32", "triangle,64"})
    void theFitArmRanksHypothesesForAShape(String workload, int size) {
        FitResult result = ok(benchmark(workload, size).fit());

        FitResult.Hypotheses hypotheses = assertInstanceOf(FitResult.Hypotheses.class, result);
        assertTrue(hypotheses.top().score() >= 0.80, "top score " + hypotheses.top().score());
    }

    @ParameterizedTest
    @CsvSource({"32", "64"})
    void theFitArmStopsAfterTheStatisticsOnAnEmptyMask(int size) {
        FitResult result = ok(benchmark("empty", size).fit());

        assertEquals(new FitResult.Abstain(AbstainReason.EMPTY), result);
    }

    @ParameterizedTest
    @CsvSource({"32", "64"})
    void theFitArmRunsEveryCandidateOnNoise(int size) {
        FitResult result = ok(benchmark("noise", size).fit());

        assertEquals(new FitResult.Abstain(AbstainReason.NO_PRIMITIVE_ABOVE_MARGIN), result);
    }

    @ParameterizedTest
    @CsvSource({"circle,32,1", "circle,64,1", "triangle,32,1", "triangle,64,1", "empty,32,0", "empty,64,0"})
    void theTraceArmReturnsTheContourOfTheMask(String workload, int size, int rings) {
        var benchmark = benchmark(workload, size);
        Contour contour = ok(benchmark.trace());

        assertEquals(rings, contour.rings().size());
        assertEquals(rings, contour.outerCount());
        if (rings > 0) {
            assertEquals(benchmark.mask, ok(contour.rasterize(size)));
        }
    }

    @ParameterizedTest
    @CsvSource({"32", "64"})
    void theTraceArmFindsManyRingsInNoise(int size) {
        var benchmark = benchmark("noise", size);
        Contour contour = ok(benchmark.trace());

        assertTrue(contour.rings().size() > 10, "rings=" + contour.rings().size());
        assertEquals(benchmark.mask, ok(contour.rasterize(size)));
    }

    @ParameterizedTest
    @CsvSource({"circle,32", "circle,64", "triangle,32", "triangle,64", "noise,32", "noise,64"})
    void theFieldArmSamplesTheMaskItWasTracedFrom(String workload, int size) {
        var benchmark = benchmark(workload, size);
        SignedDistanceField field = ok(benchmark.field());

        assertEquals(size, field.width());
        assertEquals(benchmark.mask, field.mask());
    }

    @Test
    void anUnknownWorkloadFailsTheSetup() {
        var benchmark = new MaskReadShareBenchmark();
        benchmark.workload = "duck";
        benchmark.size = 32;

        assertThrows(IllegalArgumentException.class, benchmark::setup);
    }
}
