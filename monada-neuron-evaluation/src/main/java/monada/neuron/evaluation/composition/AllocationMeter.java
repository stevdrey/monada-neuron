// ABOUTME: Counts the bytes the current thread allocates during one action, with the thread counter of the JDK.
// ABOUTME: The in process allocation probe of the composition runner (issue #150, spec 0017 AC-15).
package monada.neuron.evaluation.composition;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.OptionalLong;

/**
 * A small allocation probe for main code. The runner cannot use the core test helper {@code AllocationProbe}, which is
 * test code and ends a test when the counter is missing; this one answers empty instead, so a JVM without the
 * counter gives "not measured" and never a wrong pass.
 *
 * <p>The count is every byte the thread allocates inside the action, JDK internals included. Nothing is subtracted.
 */
public final class AllocationMeter {

    private final ThreadMXBean threads;

    /** Holds the four arrays while their size is measured, so the JIT cannot remove their allocation. */
    private double[] heldR;
    private double[] heldG;
    private double[] heldB;
    private double[] heldA;

    public AllocationMeter() {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean() instanceof ThreadMXBean candidate ? candidate : null;
        if (bean != null && bean.isThreadAllocatedMemorySupported()) {
            bean.setThreadAllocatedMemoryEnabled(true);
            this.threads = bean;
        } else {
            this.threads = null;
        }
    }

    /** Whether this JVM offers the thread allocation counter. */
    public boolean supported() {
        return threads != null;
    }

    /**
     * Runs {@code action} {@code warmUps} times, then once more, and gives the bytes of that last run.
     *
     * @return the bytes, or empty when the counter is not available
     */
    public OptionalLong bytes(int warmUps, Runnable action) {
        for (int i = 0; i < warmUps; i++) {
            action.run();
        }
        if (threads == null) {
            return OptionalLong.empty();
        }
        long id = Thread.currentThread().threadId();
        long before = threads.getThreadAllocatedBytes(id);
        action.run();
        long after = threads.getThreadAllocatedBytes(id);
        return before < 0 || after < before ? OptionalLong.empty() : OptionalLong.of(after - before);
    }

    /**
     * The measured size of the four sample arrays of an {@code n x n} image in this JVM, array headers included. It
     * is measured, not computed, so compact object headers change the answer and not the check.
     */
    public OptionalLong planeBytes(int n) {
        return bytes(40, () -> {
            heldR = new double[n * n];
            heldG = new double[n * n];
            heldB = new double[n * n];
            heldA = new double[n * n];
        });
    }
}
