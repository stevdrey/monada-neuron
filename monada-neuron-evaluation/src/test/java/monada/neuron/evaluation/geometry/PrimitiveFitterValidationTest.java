package monada.neuron.evaluation.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import monada.neuron.evaluation.visual.FixtureGroup;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.ManifestRow;
import monada.neuron.evaluation.visual.VisualFixtureCorpus;
import monada.neuron.visual.AbstainReason;
import monada.neuron.visual.Annotation;
import monada.neuron.visual.FitResult;
import monada.neuron.visual.FitThresholds;
import monada.neuron.visual.PrimitiveKind;
import monada.neuron.visual.Result;
import monada.neuron.visual.ShapeHypothesis;
import monada.neuron.visual.Square;
import monada.neuron.visual.Transform2D;
import monada.neuron.visual.VisualGeometry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Gate V2 of contract {@code visual-geometry/1} (issue #144): H-G1 on the validation split with the selected
 * thresholds, the selection reproduced from the validation scores, and exact determinism. Reads the validation split
 * only.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PrimitiveFitterValidationTest {

    private final PrimitiveFitterEvaluation evaluation = new PrimitiveFitterEvaluation();
    private List<PrimitiveFitterEvaluation.FitCase> cases;
    private List<PrimitiveFitterEvaluation.Scored> scored;

    @BeforeAll
    void scoreValidation() {
        cases = evaluation.cases(VisualFixtureCorpus.open().load(FixtureSplit.VALIDATION));
        scored = evaluation.score(cases);
    }

    @Test
    void everyGatedValidationCasePassesWithTheSelectedThresholds() {
        List<PrimitiveFitterEvaluation.Judged> judged = evaluation.judge(scored, FitThresholds.SELECTED);
        List<String> failures = judged.stream().filter(j -> j.gated() && !j.pass())
                .map(j -> j.scored().fitCase().label() + " -> " + j.outcome()).toList();

        // 15 validation mask ids at two sizes; one positive render at 32 is below the 8 px gating floor.
        assertEquals(30, judged.size());
        assertEquals(29, judged.stream().filter(PrimitiveFitterEvaluation.Judged::gated).count());
        assertEquals(List.of(), failures);
        assertEquals(List.of(), evaluation.falseMerges(judged));
    }

    @Test
    void theSelectionRuleReproducesTheRecordedThresholds() {
        assertEquals(FitThresholds.SELECTED, evaluation.select(scored));
    }

    @Test
    void scoringIsDeterministic() {
        List<PrimitiveFitterEvaluation.Scored> again = evaluation.score(cases);
        for (int i = 0; i < scored.size(); i++) {
            assertEquals(scored.get(i).permissive(), again.get(i).permissive(), scored.get(i).fitCase().label());
        }
    }

    @Test
    void positivesAtTwentyFourPixelsOrMoreFitTheirGoldCanonicalGeometryExactly() {
        List<PrimitiveFitterEvaluation.Judged> judged = evaluation.judge(scored, FitThresholds.SELECTED);
        long applicable = judged.stream().filter(j -> j.invariant().isPresent()).count();

        assertTrue(applicable > 0);
        assertTrue(judged.stream().allMatch(j -> j.invariant().orElse(true)));
    }

    @Test
    void theGeometryRowsBoundIouMeanBoundaryAndHausdorffInclusively() {
        GeometryMetrics.BoundaryDistances exact = new GeometryMetrics.BoundaryDistances(0.5, 1.5);

        assertTrue(evaluation.meetsGeometryRow(0.98, exact, false));
        assertTrue(evaluation.meetsGeometryRow(0.95, exact, true));
        assertFalse(evaluation.meetsGeometryRow(0.97, exact, false));
        assertFalse(evaluation.meetsGeometryRow(0.99, new GeometryMetrics.BoundaryDistances(0.3, 2.0), false));
        assertFalse(evaluation.meetsGeometryRow(0.99, new GeometryMetrics.BoundaryDistances(0.6, 1.0), false));
        assertFalse(evaluation.meetsGeometryRow(0.94, exact, true));
    }

    @Test
    void aTopKindOutsideGoldAcceptFailsAndAWrongAbstainReasonFails() {
        // Synthetic results on real validation cases: the pass rules judge them, the fitter is not involved.
        VisualGeometry square = ok(VisualGeometry.canonicalize(new Square(0.5, 0.5, 1, 0))).geometry();
        FitResult squareTop = new FitResult.Hypotheses(List.of(
                new ShapeHypothesis(square, new Transform2D(0, 0, 0.75, 0), 0.99, 1)));
        for (PrimitiveFitterEvaluation.Scored s : scored) {
            ManifestRow row = s.fitCase().fixture().row();
            if (s.fitCase().annotation().isPresent()) {
                continue;
            }
            if (row.group() == FixtureGroup.AMBIGUOUS && !row.goldAccept().contains("square")) {
                assertFalse(judgedAs(s, squareTop).pass(), s.fitCase().label());
            }
            if (row.group() == FixtureGroup.NEGATIVE) {
                FitResult wrongReason = new FitResult.Abstain(row.goldAbstain().contains("FULL")
                        ? AbstainReason.EMPTY : AbstainReason.FULL);
                assertFalse(judgedAs(s, wrongReason).pass(), s.fitCase().label());
                assertFalse(judgedAs(s, squareTop).pass(), s.fitCase().label());
            }
        }
    }

    private PrimitiveFitterEvaluation.Judged judgedAs(PrimitiveFitterEvaluation.Scored s, FitResult result) {
        return evaluation.judge(List.of(new PrimitiveFitterEvaluation.Scored(s.fitCase(), result, 0)),
                FitThresholds.PERMISSIVE).getFirst();
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected -> throw new AssertionError(rejected.toString());
        };
    }

    @Test
    void anAnnotationCarriesOnlyTheKindsOfTheGoldDecomposition() {
        Annotation annotation = evaluation.annotation(
                "composite(parts=[circle(2731,1130,894);triangle(3351,1005,4096,1750,3351,1750);"
                        + "circle(1489,2371,1489)],holes=[])");
        Annotation withHole = evaluation.annotation(
                "composite(parts=[square(2048,2048,4096,0)],holes=[square(2048,205,410,0)])");

        assertEquals(new Annotation(List.of(PrimitiveKind.CIRCLE, PrimitiveKind.TRIANGLE, PrimitiveKind.CIRCLE),
                List.of()), annotation);
        assertEquals(new Annotation(List.of(PrimitiveKind.SQUARE), List.of(PrimitiveKind.SQUARE)), withHole);
    }
}
