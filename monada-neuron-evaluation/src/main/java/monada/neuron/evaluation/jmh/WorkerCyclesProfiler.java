package monada.neuron.evaluation.jmh;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.profile.InternalProfiler;
import org.openjdk.jmh.profile.ProfilerException;
import org.openjdk.jmh.results.AggregationPolicy;
import org.openjdk.jmh.results.IterationResult;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.ScalarResult;
import org.openjdk.jmh.runner.IterationType;

/**
 * User mode cycles and instructions per operation of the benchmark threads, for machines whose clock rate changes
 * during a run (issue #231). Linux on x86-64 or AArch64 only. It reads {@code perf_event_open} directly, so it needs no
 * {@code perf} tool, and {@code kernel.perf_event_paranoid} up to 2 is enough.
 *
 * <p>Only threads that exist when an iteration starts and are neither JVM service threads nor this thread are counted.
 * JIT compilation and garbage collection threads are therefore left out: read the time per operation for their cost.
 * Use with {@code -prof monada.neuron.evaluation.jmh.WorkerCyclesProfiler} and
 * {@code --enable-native-access=ALL-UNNAMED}.
 */
public final class WorkerCyclesProfiler implements InternalProfiler {

    private static final int ATTRIBUTE_SIZE = 64;
    private static final long CYCLES = 0;
    private static final long INSTRUCTIONS = 1;
    /** {@code exclude_kernel | exclude_hv} of {@code perf_event_attr}. */
    private static final long USER_MODE_ONLY = (1L << 5) | (1L << 6);
    /** {@code PERF_FORMAT_TOTAL_TIME_ENABLED | PERF_FORMAT_TOTAL_TIME_RUNNING}: a read gives count, enabled, running. */
    private static final long WITH_TIMES = 1 | 2;
    private static final long READ_SIZE = 3 * Long.BYTES;
    private static final VarHandle ERRNO =
            Linker.Option.captureStateLayout().varHandle(MemoryLayout.PathElement.groupElement("errno"));

    private final MethodHandle syscall;
    private final MethodHandle read;
    private final long openNumber;
    private final Map<Integer, int[]> countersByThread = new HashMap<>();
    private long cyclesBefore;
    private long instructionsBefore;
    private long enabledTime;
    private long runningTime;

    public WorkerCyclesProfiler() throws ProfilerException {
        openNumber = switch (System.getProperty("os.name") + "/" + System.getProperty("os.arch")) {
            case "Linux/amd64" -> 298;
            case "Linux/aarch64" -> 241;
            default -> throw new ProfilerException("needs Linux on x86-64 or AArch64");
        };
        Linker linker = Linker.nativeLinker();
        syscall = linker.downcallHandle(linker.defaultLookup().findOrThrow("syscall"),
                FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                Linker.Option.firstVariadicArg(1), Linker.Option.captureCallState("errno"));
        read = linker.downcallHandle(linker.defaultLookup().findOrThrow("read"), FunctionDescriptor.of(
                ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
    }

    @Override
    public String getDescription() {
        return "User mode cycles and instructions of the benchmark threads";
    }

    @Override
    public void beforeIteration(BenchmarkParams benchmarkParams, IterationParams iterationParams) {
        for (int thread : benchmarkThreads()) {
            countersByThread.computeIfAbsent(thread, id -> new int[] {open(id, CYCLES), open(id, INSTRUCTIONS)});
        }
        cyclesBefore = total(0);
        instructionsBefore = total(1);
    }

    @Override
    public Collection<? extends Result> afterIteration(BenchmarkParams benchmarkParams, IterationParams iterationParams,
                                                       IterationResult result) {
        double operations = result.getMetadata().getAllOps();
        double cycles = total(0) - cyclesBefore;
        double instructions = total(1) - instructionsBefore;
        if (operations == 0 || cycles == 0) {
            if (iterationParams.getType() == IterationType.MEASUREMENT) {
                throw new IllegalStateException("no benchmark thread was counted");
            }
            return List.of(); // The worker does not exist yet when its first warm up iteration starts.
        }
        return List.of(
                new ScalarResult("worker.cycles", cycles / operations, "cycles/op", AggregationPolicy.AVG),
                new ScalarResult("worker.instructions", instructions / operations, "insns/op", AggregationPolicy.AVG),
                new ScalarResult("worker.coverage", (double) runningTime / enabledTime, "ratio", AggregationPolicy.MIN),
                new ScalarResult("worker.threads", countersByThread.size(), "threads", AggregationPolicy.MAX));
    }

    /** JMH names its threads after the benchmark class; HotSpot shortens that to {@code monada...rker-1}. */
    private List<Integer> benchmarkThreads() {
        List<Integer> threads = new ArrayList<>();
        try (Stream<Path> tasks = Files.list(Path.of("/proc/self/task"))) {
            for (Path task : tasks.toList()) {
                if (name(task).startsWith("monada.")) {
                    threads.add(Integer.parseInt(task.getFileName().toString()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return threads;
    }

    private static String name(Path task) {
        try {
            return Files.readString(task.resolve("comm"));
        } catch (IOException e) {
            return ""; // The thread, usually a compiler thread, ended after the listing.
        }
    }

    private int open(int thread, long event) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment attribute = arena.allocate(ATTRIBUTE_SIZE, 8);
            attribute.set(ValueLayout.JAVA_INT, 4, ATTRIBUTE_SIZE);
            attribute.set(ValueLayout.JAVA_LONG, 8, event);
            attribute.set(ValueLayout.JAVA_LONG, 32, WITH_TIMES);
            attribute.set(ValueLayout.JAVA_LONG, 40, USER_MODE_ONLY);
            MemorySegment state = arena.allocate(Linker.Option.captureStateLayout());
            long descriptor = (long) syscall.invokeExact(state, openNumber, attribute, (long) thread, -1L, -1L, 0L);
            if (descriptor < 0) {
                throw new IllegalStateException(refusal((int) ERRNO.get(state, 0L)));
            }
            return (int) descriptor;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private String refusal(int errno) {
        return "perf_event_open failed with errno " + errno + switch (errno) {
            case 1, 13 -> ": no permission, check kernel.perf_event_paranoid";
            case 2, 19, 95 -> ": this machine exposes no such hardware counter";
            case 3 -> ": the thread ended before it could be counted";
            default -> "";
        };
    }

    /** The count, when its counter ran for all the time it was enabled. An estimate cannot compare variants. */
    static long complete(long count, long enabled, long running) {
        if (running != enabled) {
            throw new IllegalStateException("a counter ran for " + running + " of " + enabled
                    + " ns: another user of the hardware counters is active");
        }
        return count;
    }

    private long total(int counter) {
        long sum = 0;
        enabledTime = 0;
        runningTime = 0;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment value = arena.allocate(READ_SIZE, Long.BYTES);
            for (int[] counters : countersByThread.values()) {
                long bytes = (long) read.invokeExact(counters[counter], value, READ_SIZE);
                if (bytes != READ_SIZE) {
                    throw new IllegalStateException("short read of a counter");
                }
                long enabled = value.get(ValueLayout.JAVA_LONG, 8);
                long running = value.get(ValueLayout.JAVA_LONG, 16);
                sum += complete(value.get(ValueLayout.JAVA_LONG, 0), enabled, running);
                enabledTime += enabled;
                runningTime += running;
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
        return sum;
    }
}
