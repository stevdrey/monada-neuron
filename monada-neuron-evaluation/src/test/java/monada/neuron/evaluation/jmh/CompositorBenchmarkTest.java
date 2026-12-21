// ABOUTME: Smoke test of the compositor benchmark: runs every arm once as a plain method (issue #150, spec 0017).
// ABOUTME: Shows each arm does the work it is timed for before any JMH number is read (AC-13, AC-22).
package monada.neuron.evaluation.jmh;

import monada.neuron.visual.ColorSpace;
import monada.neuron.visual.Compositor;
import monada.neuron.visual.Layer;
import monada.neuron.visual.Result;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.SrgbCodec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompositorBenchmarkTest {

    private final CompositorBenchmark benchmark = new CompositorBenchmark();
    private final List<Object> rendered = new ArrayList<>();

    private CompositorBenchmark.RenderState render(int layers, String fill, String pose, String profile) {
        var state = new CompositorBenchmark.RenderState();
        state.layers = layers;
        state.fill = fill;
        state.pose = pose;
        state.profile = profile;
        state.setup();
        return state;
    }

    private CompositorBenchmark.SceneState scene(String scene) {
        var state = new CompositorBenchmark.SceneState();
        state.scene = scene;
        state.profile = "clean";
        state.setup();
        return state;
    }

    private CompositorBenchmark.BaselineState baseline(int layers, String fill) {
        var state = new CompositorBenchmark.BaselineState();
        state.layers = layers;
        state.fill = fill;
        state.setup();
        return state;
    }

    private CompositorBenchmark.LifecycleState lifecycle(int layers, String geometry, String phase) {
        var state = new CompositorBenchmark.LifecycleState();
        state.layers = layers;
        state.geometry = geometry;
        state.phase = phase;
        return state;
    }

    private byte[] bytes(Result<RgbaImage> result) {
        return switch (result) {
            case Result.Ok<RgbaImage>(RgbaImage image) -> SrgbCodec.encode(image);
            case Result.Rejected<RgbaImage> rejected -> throw new AssertionError(rejected.rejection().reason());
        };
    }

    private int covered(byte[] rgba) {
        int covered = 0;
        for (int i = 3; i < rgba.length; i += 4) {
            covered += rgba[i] != 0 ? 1 : 0;
        }
        return covered;
    }

    private int geometryObjects(List<Layer> layers) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        for (Layer layer : layers) {
            seen.put(layer.instance().geometry(), true);
        }
        return seen.size();
    }

    @Test
    void theRenderArmPaintsItsLayersForEveryFillAndPose() {
        for (String fill : List.of("flat", "alpha", "texture")) {
            for (String pose : List.of("unrotated", "rotated")) {
                var state = render(100, fill, pose, "clean");

                byte[] rgba = bytes(benchmark.render(state));

                assertEquals(100, state.list.size());
                assertEquals(1, geometryObjects(state.list), "one shared circle");
                assertEquals(pose.equals("rotated"), state.list.get(7).instance().transform().rotation() != 0);
                assertTrue(covered(rgba) > 1000, fill + " " + pose + " covered " + covered(rgba));
            }
        }
    }

    @Test
    void theFittedProfileRunsTheFitterBeforeTheLayersAndTheCleanOneDoesNot() {
        assertEquals(0, render(1, "flat", "unrotated", "clean").fits);
        assertEquals(80, render(1, "flat", "unrotated", "fitted").fits, "40 annotated and 40 plain fits succeed");
    }

    @Test
    void everySceneRendersAndHasTheShapeItIsNamedFor() {
        var eight = scene("eightPoses");
        var turned = scene("turnedSquares");
        var unsorted = scene("unsorted");
        var mixed = scene("mixedKinds");

        assertEquals(8, eight.list.size());
        assertEquals(256, turned.list.size());
        assertEquals(1, geometryObjects(turned.list));
        assertEquals(4, geometryObjects(mixed.list));
        assertEquals(255, unsorted.list.getFirst().instance().ordinal());
        assertEquals(0, unsorted.list.getLast().instance().ordinal());
        for (var state : List.of(eight, turned, unsorted, mixed)) {
            assertTrue(covered(bytes(benchmark.renderScene(state))) > 1000, state.scene);
        }
    }

    @Test
    void theDirectMaskFillArmGivesTheBytesOfTheRenderArm() {
        var state = baseline(100, "flat");
        byte[] expected = bytes(new Compositor().render(state.list, 64, 64, ColorSpace.SRGB));

        assertArrayEquals(expected, SrgbCodec.encode(benchmark.directMaskFill(state)));
    }

    @Test
    void theCopyArmBuildsOneGeometryPerLayerAndStillPaintsTheSameImage() {
        var state = baseline(100, "alpha");

        List<Layer> copied = benchmark.copiedLayers(state);

        assertEquals(100, geometryObjects(copied));
        assertEquals(state.list, copied, "the same layers by value");
        assertArrayEquals(bytes(new Compositor().render(state.list, 64, 64, ColorSpace.SRGB)),
                bytes(benchmark.geometryCopyPerLayer(state)));
    }

    @Test
    void theLifecycleHoldsOneGeometryWhenSharedAndOnePerLayerWhenRebuilt() {
        assertEquals(1, geometryObjects(benchmark.prepare(8, false)));
        assertEquals(8, geometryObjects(benchmark.prepare(8, true)));
        for (String phase : List.of("prepare", "once", "repeated", "movingWith", "movingNew", "turningWith",
                "turningNew")) {
            assertEquals(1, geometryObjects(benchmark.runLifecycle(lifecycle(8, "shared", phase), rendered::add)), phase);
            assertEquals(8, geometryObjects(benchmark.runLifecycle(lifecycle(8, "rebuilt", phase), rendered::add)), phase);
        }
    }

    @Test
    void movingAndTurningEndAtTheLastPoseWhicheverWayTheLayerIsBuilt() {
        List<Layer> start = benchmark.prepare(8, false);
        List<Layer> movedWith = benchmark.runLifecycle(lifecycle(8, "shared", "movingWith"), rendered::add);
        List<Layer> movedNew = benchmark.runLifecycle(lifecycle(8, "shared", "movingNew"), rendered::add);
        List<Layer> turnedWith = benchmark.runLifecycle(lifecycle(8, "shared", "turningWith"), rendered::add);
        List<Layer> turnedNew = benchmark.runLifecycle(lifecycle(8, "shared", "turningNew"), rendered::add);

        assertEquals(movedWith, movedNew);
        assertEquals(turnedWith, turnedNew);
        assertNotEquals(start, movedWith);
        assertEquals(start.get(3).instance().transform().tx() + 0.001 * 99,
                movedWith.get(3).instance().transform().tx(), 1e-12);
        assertEquals(start.get(3).instance().transform().rotation(),
                movedWith.get(3).instance().transform().rotation());
        assertEquals(start.get(3).instance().transform().rotation() + 0.01 * 99,
                turnedWith.get(3).instance().transform().rotation(), 1e-12);
        assertEquals(benchmark.runLifecycle(lifecycle(8, "shared", "repeated"), rendered::add), start);
    }

    @Test
    void aChangeKeepsTheGeometryWhenSharedAndReplacesItWhenRebuilt() {
        List<Layer> shared = benchmark.prepare(8, false);
        var before = shared.get(2).instance().geometry();
        benchmark.change(shared, 1, false, true, false);
        assertSame(before, shared.get(2).instance().geometry());

        List<Layer> rebuilt = benchmark.prepare(8, true);
        var old = rebuilt.get(2).instance().geometry();
        benchmark.change(rebuilt, 1, false, true, true);
        assertNotSame(old, rebuilt.get(2).instance().geometry());
        assertEquals(old, rebuilt.get(2).instance().geometry());
    }

    @Test
    void theIouArmComparesTwoDifferentFullSizeMasks() {
        var state = new CompositorBenchmark.IouState();
        state.setup();

        double iou = benchmark.maskIou(state);

        assertEquals(64, state.circle.width());
        assertEquals(64, state.squares.width());
        assertTrue(iou > 0 && iou < 1, "iou " + iou);
        assertFalse(state.circle.equals(state.squares));
    }

    @Test
    void theLifecycleRendersOnceOrAHundredTimes() {
        benchmark.runLifecycle(lifecycle(8, "shared", "prepare"), rendered::add);
        assertEquals(0, rendered.size());
        benchmark.runLifecycle(lifecycle(8, "shared", "once"), rendered::add);
        assertEquals(1, rendered.size());
        benchmark.runLifecycle(lifecycle(8, "shared", "movingWith"), rendered::add);
        assertEquals(1 + CompositorBenchmark.REPEATS, rendered.size());
    }
}
