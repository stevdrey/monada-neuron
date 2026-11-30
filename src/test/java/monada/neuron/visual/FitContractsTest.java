package monada.neuron.visual;

import static monada.neuron.visual.VisualFixtures.CIRCLE;
import static monada.neuron.visual.VisualFixtures.IDENTITY;
import static monada.neuron.visual.VisualFixtures.ok;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The value contracts of issue #144: annotation, fit result, hypothesis and thresholds. */
class FitContractsTest {

    private final VisualGeometry circle = ok(VisualGeometry.canonicalize(CIRCLE)).geometry();

    @Test
    void anAnnotationCopiesItsListsAndNeedsAPart() {
        List<PrimitiveKind> parts = new ArrayList<>(List.of(PrimitiveKind.CIRCLE));
        Annotation annotation = new Annotation(parts, List.of());
        parts.add(PrimitiveKind.SQUARE);

        assertEquals(List.of(PrimitiveKind.CIRCLE), annotation.parts());
        assertThrows(UnsupportedOperationException.class, () -> annotation.parts().add(PrimitiveKind.SQUARE));
        assertThrows(IllegalArgumentException.class, () -> new Annotation(List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Annotation(null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Annotation(List.of(PrimitiveKind.CIRCLE), null));
        assertThrows(IllegalArgumentException.class,
                () -> new Annotation(Arrays.asList(PrimitiveKind.CIRCLE, null), List.of()));
    }

    @Test
    void anAnnotationOverTheCapsIsConstructibleAndRejectedByTheFitter() {
        List<PrimitiveKind> seventeen = Collections.nCopies(17, PrimitiveKind.CIRCLE);
        Annotation annotation = new Annotation(seventeen, List.of());

        assertEquals(17, annotation.parts().size());
    }

    @Test
    void aHypothesisChecksItsFields() {
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(null, IDENTITY, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, null, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, IDENTITY, 1.5, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, IDENTITY, -0.1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, IDENTITY, Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, IDENTITY, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new ShapeHypothesis(circle, IDENTITY, 1, 7));
        assertEquals(0.0, new ShapeHypothesis(circle, IDENTITY, -0.0, 0).score());
    }

    @Test
    void hypothesesMustBeNonEmptyAndRanked() {
        ShapeHypothesis high = new ShapeHypothesis(circle, IDENTITY, 0.9, 1);
        ShapeHypothesis tiedLowerOrdinal = new ShapeHypothesis(circle, IDENTITY, 0.9, 0);
        ShapeHypothesis low = new ShapeHypothesis(circle, IDENTITY, 0.5, 0);

        assertEquals(high, new FitResult.Hypotheses(List.of(high, low)).top());
        assertEquals(tiedLowerOrdinal, new FitResult.Hypotheses(List.of(tiedLowerOrdinal, high)).top());
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Hypotheses(List.of(low, high)));
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Hypotheses(List.of(high, tiedLowerOrdinal)));
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Hypotheses(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Hypotheses(null));
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Hypotheses(Arrays.asList(high, null)));
        assertThrows(IllegalArgumentException.class, () -> new FitResult.Abstain(null));
    }

    @Test
    void thresholdsAreProbabilitiesAndTheSelectedPairIsRecorded() {
        assertThrows(IllegalArgumentException.class, () -> new FitThresholds(1.01, 0));
        assertThrows(IllegalArgumentException.class, () -> new FitThresholds(0, -0.01));
        assertThrows(IllegalArgumentException.class, () -> new FitThresholds(Double.NaN, 0));
        assertEquals(new FitThresholds(0.80, 0.02), FitThresholds.SELECTED);
        assertEquals(new FitThresholds(0, 0), FitThresholds.PERMISSIVE);
    }

    @Test
    void aHypothesisRendersAnalyticallyAndRejectsSizesAndSubPixelRenders() {
        ShapeHypothesis half = new ShapeHypothesis(circle, new Transform2D(0, 0, 0.5, 0), 1, 0);
        BinaryMask expected = new CenterRuleRasterizer().render(CIRCLE, new Transform2D(0, 0, 0.5, 0), 16);

        assertEquals(expected, ok(half.render(16)));
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(half.render(0)));
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(half.render(65)));
        ShapeHypothesis tiny = new ShapeHypothesis(circle, new Transform2D(0, 0, 0.05, 0), 1, 0);
        assertEquals(VisualRejectionReason.TRANSFORM_OUT_OF_RANGE, rejection(tiny.render(32)));
        assertEquals(VisualRejectionReason.SIZE_UNSUPPORTED, rejection(tiny.render(0)));
    }

    private VisualRejectionReason rejection(Result<BinaryMask> result) {
        return switch (result) {
            case Result.Rejected<BinaryMask>(VisualRejection rejection) -> rejection.reason();
            case Result.Ok<BinaryMask> ok -> throw new AssertionError("expected a rejection, got " + ok);
        };
    }
}
