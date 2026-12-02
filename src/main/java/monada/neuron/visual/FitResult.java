package monada.neuron.visual;

import java.util.Comparator;
import java.util.List;

/**
 * What the primitive fitter concluded about a mask (contract {@code visual-geometry/1} Sections 3.3 and 4.9): a
 * ranked list of hypotheses or a typed abstention, never both.
 */
public sealed interface FitResult permits FitResult.Hypotheses, FitResult.Abstain {

    /**
     * Ranked hypotheses: score descending, then ordinal ascending. The list is copied and stored unmodifiable. The
     * constructor throws {@link IllegalArgumentException} for a null or empty list, a null element or a list out of
     * that order. The cap of 8 hypotheses is not checked here; the fitter never returns more (Section 7).
     *
     * @param ranked the hypotheses, best first
     */
    record Hypotheses(List<ShapeHypothesis> ranked) implements FitResult {

        /** Score descending, then ordinal ascending (Section 3.3). */
        static final Comparator<ShapeHypothesis> RANKING = Comparator
                .comparingDouble(ShapeHypothesis::score).reversed()
                .thenComparingInt(ShapeHypothesis::ordinal);

        public Hypotheses {
            if (ranked == null) {
                throw new IllegalArgumentException("ranked must not be null");
            }
            for (ShapeHypothesis hypothesis : ranked) {
                if (hypothesis == null) {
                    throw new IllegalArgumentException("ranked must not contain null");
                }
            }
            ranked = List.copyOf(ranked);
            if (ranked.isEmpty()) {
                throw new IllegalArgumentException("ranked must hold at least one hypothesis; abstain instead");
            }
            for (int i = 1; i < ranked.size(); i++) {
                if (RANKING.compare(ranked.get(i - 1), ranked.get(i)) > 0) {
                    throw new IllegalArgumentException("ranked must be ordered by score descending, then ordinal");
                }
            }
        }

        /** The best hypothesis. */
        public ShapeHypothesis top() {
            return ranked.getFirst();
        }
    }

    /**
     * No hypothesis, and why.
     *
     * @param reason why the fitter abstained; never null
     */
    record Abstain(AbstainReason reason) implements FitResult {

        public Abstain {
            if (reason == null) {
                throw new IllegalArgumentException("reason must not be null");
            }
        }
    }
}
