// ABOUTME: Tests the composition evaluation of issue #150: H-C1 on validation, its counts and its negative controls.
// ABOUTME: Pins what the compositor must satisfy and shows each check method can fail; reads validation only.
package monada.neuron.evaluation.composition;

import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.GoldShape;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.Layer;
import monada.neuron.visual.ShapeInstance;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.VisualGeometry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fitter results on validation are evidence, not a contract of this class, so the tests do not pin which fitted
 * id passes its geometry row. They pin what the compositor owes (identity, bytes, budget), the counts of the approved
 * protocol, and that the verdict is exactly the conjunction of its parts.
 */
class CompositionEvaluationTest {

    private static VisualFixtureCorpus corpus;
    private static CompositionEvaluation evaluation;
    private static CompositionEvaluation.Outcome outcome;

    private final CompositionWorkloads workloads = new CompositionWorkloads();

    @BeforeAll
    static void runOnce() {
        corpus = VisualFixtureCorpus.open();
        evaluation = new CompositionEvaluation(corpus);
        outcome = evaluation.run();
    }

    private GoldShape twoSquaresGold() {
        LoadedFixture fixture = corpus.load(FixtureSplit.VALIDATION).stream()
                .filter(f -> f.row().id().equals("m-cmp-23") && f.row().size() == 64).findFirst().orElseThrow();
        return corpus.goldShape(fixture);
    }

    @Test
    void theReuseOracleCoversTheFiveValidationCompositeIds() {
        assertEquals(List.of("m-cmp-02", "m-cmp-12", "m-cmp-21", "m-cmp-23", "m-cmp-24"),
                outcome.reuse().stream().map(CompositionEvaluation.ReuseId::id).toList());
    }

    @Test
    void everyIdAttemptsEightPosesAtTwoSizesAndNeverGatesPoseFourAt32() {
        for (CompositionEvaluation.ReuseId id : outcome.reuse()) {
            assertEquals("composite", id.fit(), id.id());
            assertEquals(16, id.attempted(), id.id());
            assertEquals(id.accepted(), id.poses().stream().filter(CompositionEvaluation.PoseScore::accepted).count());
            assertTrue(id.gated() <= 15, id.id() + " gated " + id.gated());
            for (CompositionEvaluation.PoseScore pose : id.poses()) {
                if (pose.pose() == 4 && pose.size() == 32) {
                    assertFalse(pose.gated(), id.id() + ": an extent of 6 px is reported, never gated");
                }
                assertTrue(!pose.gated() || pose.accepted(), id.id() + ": only an accepted render is gated");
            }
        }
    }

    @Test
    void theEightInstancesOfEveryIdHoldOneGeometryObject() {
        for (CompositionEvaluation.ReuseId id : outcome.reuse()) {
            assertTrue(id.oneGeometry(), id.id());
        }
    }

    @Test
    void oneCompositorCallEqualsDirectMaskFillingForEveryIdAndSize() {
        for (CompositionEvaluation.ReuseId id : outcome.reuse()) {
            assertEquals(2, id.calls().size(), id.id());
            for (CompositionEvaluation.OneCall call : id.calls()) {
                assertTrue(call.sameBytes(), id.id() + "@" + call.size());
                assertEquals(id.poses().stream().filter(p -> p.size() == call.size() && p.accepted()).count(),
                        call.layers(), id.id() + "@" + call.size());
            }
        }
    }

    @Test
    void noMeasuredRenderIsOverTheAllocationBudget() {
        // Ten one call rows (five ids at two sizes) and the two 256 layer workloads.
        assertEquals(12, outcome.allocations().size());
        for (CompositionEvaluation.Allocation allocation : outcome.allocations()) {
            assertNotEquals(Optional.of(false), allocation.withinBudget(),
                    allocation.workload() + "@" + allocation.size());
        }
        assertTrue(outcome.allocationHolds());
    }

    @Test
    void theIdsWhoseFittedGeometryIsTheGoldOneMeetTheReuseOracle() {
        // Two squares and two circles at pose 1: unclipped, and the fit recovers the gold shape within the grid.
        for (CompositionEvaluation.ReuseId id : outcome.reuse()) {
            if (List.of("m-cmp-12", "m-cmp-23", "m-cmp-24").contains(id.id())) {
                assertTrue(id.pass(), id.id());
            }
        }
    }

    @Test
    void theColorRowCoversBothValidationShapeRendersAtBothSizes() {
        assertEquals(List.of("c-shp-01@32", "c-shp-01@64", "c-shp-04@32", "c-shp-04@64"),
                outcome.color().stream().map(row -> row.id() + "@" + row.size()).toList());
        for (CompositionEvaluation.ColorRow row : outcome.color()) {
            assertEquals(0, row.tolerance(), row.id() + ": both ids are flat");
            assertTrue(row.colorGated(), row.id());
            assertEquals(0, row.maxAgreeingError(), row.id() + "@" + row.size()
                    + ": on the agreeing pixels the composed bytes are the stored bytes");
        }
    }

    @Test
    void theBeakOfTheDuckIsReportedAndNotGatedAt32() {
        CompositionEvaluation.ColorRow duck32 = outcome.color().getFirst();
        CompositionEvaluation.FittedLayer beak = duck32.layers().get(2);

        assertFalse(beak.gated(), "about 6 px of rendered extent");
        assertTrue(beak.pass(), "an ungated layer never fails its id");
    }

    @Test
    void theSingleTriangleIdIsRecoveredExactly() {
        for (CompositionEvaluation.ColorRow row : outcome.color()) {
            if (row.id().equals("c-shp-04")) {
                assertTrue(row.pass(), "c-shp-04@" + row.size());
                assertEquals(row.pixels(), row.agreeing());
                assertEquals(100.0, row.psnr());
            }
        }
    }

    @Test
    void allThreeControlsAreDetected() {
        assertEquals(List.of("reuse", "geometry row", "byte comparison"),
                outcome.controls().stream().map(CompositionEvaluation.Control::check).toList());
        for (CompositionEvaluation.Control control : outcome.controls()) {
            assertTrue(control.detected(), control.name() + " " + control.note());
        }
        assertTrue(outcome.controlsDetected());
    }

    @Test
    void theVerdictIsTheConjunctionOfItsParts() {
        assertTrue(outcome.replayHolds());
        boolean hypothesis = outcome.reuse().stream().allMatch(CompositionEvaluation.ReuseId::pass)
                && outcome.color().stream().allMatch(CompositionEvaluation.ColorRow::pass)
                && outcome.allocationHolds();
        assertEquals(hypothesis, outcome.hypothesisHolds());
        assertEquals(outcome.replayHolds() && hypothesis && outcome.controlsDetected(), outcome.holds());
    }

    @Test
    void aFailingPartOrAnUnmeasuredAllocationKeepsTheVerdictFromHolding() {
        var over = new CompositionEvaluation.Allocation("over", 64, Optional.of(false));
        var unmeasured = new CompositionEvaluation.Allocation("unmeasured", 64, Optional.empty());
        var missed = new CompositionEvaluation.Control("missed", "reuse", false, "");

        assertFalse(new CompositionEvaluation.Outcome(outcome.replays(), outcome.reuse(), outcome.color(),
                outcome.controls(), List.of(over)).allocationHolds());
        var notMeasured = new CompositionEvaluation.Outcome(outcome.replays(), outcome.reuse(), outcome.color(),
                outcome.controls(), List.of(unmeasured));
        assertEquals(Optional.empty(), notMeasured.allocationVerdict());
        assertFalse(notMeasured.allocationHolds());
        assertFalse(notMeasured.hypothesisHolds());
        assertEquals(Optional.of(false), new CompositionEvaluation.Outcome(outcome.replays(), outcome.reuse(),
                outcome.color(), outcome.controls(), List.of(unmeasured, over)).allocationVerdict());
        assertFalse(new CompositionEvaluation.Outcome(outcome.replays(), outcome.reuse(), outcome.color(),
                List.of(missed), outcome.allocations()).holds());
        assertFalse(new CompositionEvaluation.Outcome(outcome.replays(), List.of(), outcome.color(),
                outcome.controls(), outcome.allocations()).hypothesisHolds(), "no id scored is not a pass");
    }

    @Test
    void theReuseCheckSeesTwoEqualGeometriesThatAreTwoObjects() {
        VisualGeometry one = workloads.canonical(workloads.twoSquares());
        VisualGeometry two = workloads.canonical(workloads.twoSquares());
        assertEquals(one, two);
        assertNotSame(one, two);

        List<ShapeInstance> shared = evaluation.instances(one);
        List<ShapeInstance> mixed = new ArrayList<>(shared);
        mixed.set(3, new ShapeInstance(two, shared.get(3).transform(), 3));

        assertEquals(8, shared.size());
        for (ShapeInstance instance : shared) {
            assertSame(one, instance.geometry());
        }
        assertTrue(evaluation.oneGeometry(shared));
        assertFalse(evaluation.oneGeometry(mixed));
    }

    @Test
    void theGeometryCheckPassesTheGoldShapeAtItsPoseAndFailsAMovedOne() {
        VisualGeometry squares = workloads.canonical(workloads.twoSquares());
        GoldShape gold = twoSquaresGold();
        ShapeInstance atPoseOne = evaluation.instances(squares).getFirst();
        Transform2D pose = atPoseOne.transform();
        ShapeInstance moved = new ShapeInstance(squares,
                new Transform2D(pose.tx() + 4 / 64.0, pose.ty(), pose.scale(), pose.rotation()), 0);

        CompositionEvaluation.PoseScore exact = evaluation.score(atPoseOne, gold,
                CompositionEvaluation.POSES.getFirst(), 1, 64);
        CompositionEvaluation.PoseScore shifted = evaluation.score(moved, gold,
                CompositionEvaluation.POSES.getFirst(), 1, 64);

        assertTrue(exact.accepted() && exact.gated() && exact.pass());
        assertEquals(1.0, exact.iou());
        assertTrue(shifted.accepted());
        assertFalse(shifted.pass());
        assertTrue(shifted.hausdorff() > 1.5, "the left edge is about 4 px off, was " + shifted.hausdorff());
    }

    @Test
    void anInstanceUnderTwoPixelsIsNotAcceptedAndNeverPasses() {
        VisualGeometry squares = workloads.canonical(workloads.twoSquares());
        var tiny = new ShapeInstance(squares, new Transform2D(0, 0, 0.01, 0), 0);

        CompositionEvaluation.PoseScore score = evaluation.score(tiny, twoSquaresGold(),
                CompositionEvaluation.POSES.getFirst(), 1, 32);

        assertFalse(score.accepted());
        assertFalse(score.gated());
        assertFalse(score.pass());
    }

    @Test
    void theByteCheckFailsWhenTheCompositorDrawsInAnotherOrderThanTheReference() {
        List<Layer> layers = workloads.eightPoses(workloads.canonical(workloads.twoSquares()));
        List<Layer> reversed = new ArrayList<>();
        for (int p = 1; p <= 8; p++) {
            ShapeInstance instance = layers.get(p - 1).instance();
            reversed.add(layers.get(p - 1).withInstance(
                    new ShapeInstance(instance.geometry(), instance.transform(), 8 - p)));
        }

        assertTrue(evaluation.sameBytes(layers, layers, 64));
        assertFalse(evaluation.sameBytes(List.copyOf(reversed), layers, 64));
    }
}
