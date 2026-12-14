package monada.neuron.evaluation.jmh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WorkerCyclesProfilerTest {

    @Test
    void aCounterThatRanForPartOfTheTimeIsRejected() {
        assertEquals(1_000, WorkerCyclesProfiler.complete(1_000, 500, 500));
        assertThrows(IllegalStateException.class, () -> WorkerCyclesProfiler.complete(1_000, 500, 499));
        assertThrows(IllegalStateException.class, () -> WorkerCyclesProfiler.complete(0, 500, 0));
    }
}
