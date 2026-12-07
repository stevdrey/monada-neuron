// ABOUTME: JMH measurement of the share of BinaryMask.get in the primitive fitter and the contour tracer (issue #216).
// ABOUTME: Times each workload end to end and its mask unpack scan alone, from packed, boolean[] and byte[] sources.
package monada.neuron.evaluation.jmh;

import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import monada.neuron.visual.BinaryMask;
import monada.neuron.visual.Contour;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.PrimitiveFitter;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.SignedDistanceField;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.Triangle;
import monada.neuron.visual.VisualGeometry;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Where {@link BinaryMask#get} sits in the workloads that read a mask (issue #216): {@link PrimitiveFitter#fit},
 * {@link Contour#of} and {@link SignedDistanceField#of}, single thread, at 32x32 and 64x64.
 *
 * <p>Both the fitter and the tracer read the mask in one place: a full {@code get(x, y)} scan that unpacks it into a
 * private {@code boolean[]} ({@code MaskStatistics.of}, once per fit; {@code PixelContours.pixels}, twice per
 * {@code Contour.of}, where the second scan is of a 1x1 raster when the mask has no ring). The {@code unpack*} arms
 * time that loop alone, with the same shape and the same allocation, from four sources: the packed mask through
 * {@code get}, a bare {@code boolean[]} plane, a bare {@code byte[]} plane, and the packed words through
 * {@link BinaryMask#words()} (bit by bit, and word by word). Dividing an unpack time by an end to end time gives the
 * share of the mask read in that workload.
 *
 * <p>Masks, built in setup: {@code circle} (the disc of {@code BinaryMaskLayoutBenchmark}), {@code triangle} (the
 * scalene {@code T3} turned 100 degrees, as in {@code PrimitiveFitterBenchmark}), {@code noise} (half the pixels lit
 * at random, the most work per mask) and {@code empty} (the least work per mask, so the largest share a mask read can
 * have: the fitter abstains right after its statistics and the tracer finds no ring). Run with {@code -prof gc} for
 * {@code gc.alloc.rate.norm}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(2)
@Threads(1)
@State(Scope.Benchmark)
public class MaskReadShareBenchmark {

    @Param({"32", "64"})
    int size;

    @Param({"circle", "triangle", "noise", "empty"})
    String workload;

    BinaryMask mask;
    private boolean[] booleanPlane;
    private byte[] bytePlane;
    private PrimitiveFitter fitter;
    private Contour contour;

    @Setup(Level.Trial)
    public void setup() {
        long[] words = new long[(size * size + 63) >>> 6];
        switch (workload) {
            case "circle" -> {
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        double u = (x + 0.5) / size - 0.5;
                        double v = (y + 0.5) / size - 0.5;
                        if (u * u + v * v <= 0.25) {
                            int bit = y * size + x;
                            words[bit >>> 6] |= 1L << bit;
                        }
                    }
                }
            }
            case "triangle" -> words = turnedScaleneTriangle().words();
            case "noise" -> {
                SplittableRandom random = new SplittableRandom(216);
                for (int bit = 0; bit < size * size; bit++) {
                    if (random.nextLong() < 0) {
                        words[bit >>> 6] |= 1L << bit;
                    }
                }
            }
            case "empty" -> {
            }
            default -> throw new IllegalArgumentException(workload);
        }
        mask = ok(BinaryMask.of(size, size, words));
        booleanPlane = new boolean[size * size];
        bytePlane = new byte[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                booleanPlane[y * size + x] = mask.get(x, y);
                bytePlane[y * size + x] = (byte) (mask.get(x, y) ? 1 : 0);
            }
        }
        fitter = new PrimitiveFitter(FitThresholds.SELECTED);
        contour = ok(Contour.of(mask));
        requireSameWork();
    }

    /**
     * Fails the trial unless the five unpack arms return the same pixels, and prints what each end to end arm
     * produced, so a report can show that the timed regions did their work. Runs once per trial, outside the timed
     * region.
     */
    private void requireSameWork() {
        boolean[] reference = unpackPacked();
        if (!Arrays.equals(reference, unpackBoolean()) || !Arrays.equals(reference, unpackByte())
                || !Arrays.equals(reference, unpackWords()) || !Arrays.equals(reference, unpackWordLoop())) {
            throw new IllegalStateException("the unpack arms disagree");
        }
        int lit = 0;
        for (boolean pixel : reference) {
            if (pixel) {
                lit++;
            }
        }
        if (lit != mask.cardinality()) {
            throw new IllegalStateException("unpacked " + lit + " lit pixels, the mask has " + mask.cardinality());
        }
        String fit = switch (ok(fit())) {
            case FitResult.Hypotheses hypotheses -> "hypotheses:" + hypotheses.ranked().size();
            case FitResult.Abstain abstain -> "abstain:" + abstain.reason();
        };
        SignedDistanceField field = ok(field());
        if (!field.mask().equals(mask)) {
            throw new IllegalStateException("the field does not describe the mask");
        }
        System.out.println("MaskReadShareBenchmark size=" + size + " workload=" + workload + " lit=" + lit
                + " unpackArmsAgree=true fit=" + fit + " rings=" + ok(trace()).rings().size() + " fieldMatchesMask=true");
    }

    @Benchmark
    public Result<FitResult> fit() {
        return fitter.fit(mask);
    }

    @Benchmark
    public Result<Contour> trace() {
        return Contour.of(mask);
    }

    @Benchmark
    public Result<SignedDistanceField> field() {
        return SignedDistanceField.of(contour, size);
    }

    /** The loop of {@code MaskStatistics.of} and {@code PixelContours.pixels}, as shipped. */
    @Benchmark
    public boolean[] unpackPacked() {
        int n = mask.width();
        boolean[] out = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                out[y * n + x] = mask.get(x, y);
            }
        }
        return out;
    }

    /** The same loop if the mask were a bare {@code boolean[]} plane: no wrapper and no bounds check of its own. */
    @Benchmark
    public boolean[] unpackBoolean() {
        int n = size;
        boolean[] out = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                out[y * n + x] = booleanPlane[y * n + x];
            }
        }
        return out;
    }

    /** The same loop if the mask were a bare {@code byte[]} plane. */
    @Benchmark
    public boolean[] unpackByte() {
        int n = size;
        boolean[] out = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                out[y * n + x] = bytePlane[y * n + x] != 0;
            }
        }
        return out;
    }

    /** A word level read with the published API of {@code visual-geometry/1}: one copy of the words, then shifts. */
    @Benchmark
    public boolean[] unpackWords() {
        int n = mask.width();
        long[] words = mask.words();
        boolean[] out = new boolean[n * n];
        for (int bit = 0; bit < out.length; bit++) {
            out[bit] = (words[bit >>> 6] >>> bit & 1L) != 0;
        }
        return out;
    }

    /**
     * A word at a time read with the same published API: the inner loop shifts one local word, so it has no index
     * arithmetic and no array read per pixel. The shape a bulk read inside {@code monada.neuron.visual} could take.
     */
    @Benchmark
    public boolean[] unpackWordLoop() {
        int n = mask.width();
        long[] words = mask.words();
        boolean[] out = new boolean[n * n];
        for (int w = 0; w < words.length; w++) {
            long word = words[w];
            int base = w << 6;
            int end = Math.min(64, out.length - base);
            for (int b = 0; b < end; b++) {
                out[base + b] = (word >>> b & 1L) != 0;
            }
        }
        return out;
    }

    private BinaryMask turnedScaleneTriangle() {
        double unit = 1.0 / 4096;
        var canonicalized = ok(VisualGeometry.canonicalize(
                new Triangle(1475 * unit, 1065 * unit, 1.0, 3031 * unit, 0, 3031 * unit)));
        Transform2D canonicalPose = canonicalized.pose();
        Transform2D pose = new Transform2D(0.05, 0.02, 0.68, Math.toRadians(100));
        // The requested pose applied after the canonicalizing one, as in PrimitiveFitterBenchmark; the triangle is
        // unrotated in its canonical pose, so the sum of rotations needs no wrapping.
        double cos = StrictMath.cos(pose.rotation());
        double sin = StrictMath.sin(pose.rotation());
        Transform2D placed = new Transform2D(
                pose.tx() + pose.scale() * (cos * canonicalPose.tx() - sin * canonicalPose.ty()),
                pose.ty() + pose.scale() * (sin * canonicalPose.tx() + cos * canonicalPose.ty()),
                pose.scale() * canonicalPose.scale(), pose.rotation() + canonicalPose.rotation());
        return ok(new ShapeHypothesis(canonicalized.geometry(), placed, 1, 0).render(size));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new IllegalStateException(rejected.toString());
        };
    }
}
