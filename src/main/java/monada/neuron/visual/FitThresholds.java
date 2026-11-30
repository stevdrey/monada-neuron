package monada.neuron.visual;

/**
 * The two decision thresholds of the primitive fitter (contract {@code visual-geometry/1} Section 4.9).
 *
 * <p>{@code fit} ({@code τ_fit}) is the lowest score a candidate needs to stay in the list. {@code margin}
 * ({@code τ_margin}) is the smallest gap allowed between the top two candidates that stay; a smaller gap is
 * {@link AbstainReason#AMBIGUOUS}. {@code new FitThresholds(0, 0)} drops nothing and never abstains as ambiguous, so
 * it returns every scored candidate; {@link PrimitiveFitter#applyThresholds} then decides any other pair from that
 * one scoring.
 *
 * @param fit {@code τ_fit}, in {@code [0, 1]}
 * @param margin {@code τ_margin}, in {@code [0, 1]}
 */
public record FitThresholds(double fit, double margin) {

    /**
     * The pair selected on the validation split by issue #144 before any test split result existed, recorded with
     * its selection rule in {@code docs/benchmarks/visual-primitive-fitter.md}.
     */
    public static final FitThresholds SELECTED = new FitThresholds(0.80, 0.02);

    /** Drops nothing and never abstains as ambiguous: every scored candidate comes back. */
    public static final FitThresholds PERMISSIVE = new FitThresholds(0, 0);

    public FitThresholds {
        if (!(fit >= 0 && fit <= 1)) {
            throw new IllegalArgumentException("fit must be in [0, 1], was " + fit);
        }
        if (!(margin >= 0 && margin <= 1)) {
            throw new IllegalArgumentException("margin must be in [0, 1], was " + margin);
        }
        fit += 0.0;
        margin += 0.0;
    }
}
