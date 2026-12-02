package monada.neuron.visual;

/**
 * A bounded, deterministic pattern search that maximizes an objective over a small parameter vector.
 *
 * <p>Each round tries {@code +λ · d} and {@code -λ · d} for every search direction {@code d}, in index order, and
 * moves to the best strictly better point (ties keep the earlier move). Directions may depend on the current point,
 * so a caller can offer compound moves (scale a shape about one of its vertices, which changes scale and translation
 * together) that a coordinate search cannot make one parameter at a time. When no move improves, {@code λ} halves;
 * the search ends when {@code λ} falls below its minimum or the evaluation budget is spent. A piecewise constant
 * objective such as an IoU is handled by the halving: plateaus end the search instead of looping. No randomness, no
 * parallelism.
 */
final class PatternSearch {

    /** Evaluates a point; the search owns the array and never keeps a reference across calls. */
    interface Objective {

        double value(double[] point);
    }

    /** Moves a point back into the valid domain in place (clamping or wrapping parameters). */
    interface Domain {

        void normalize(double[] point);
    }

    /** The search directions at a point, at {@code λ = 1}. */
    interface Directions {

        int count();

        /** Writes direction {@code index} at {@code point} into {@code out}. */
        void direction(double[] point, int index, double[] out);
    }

    /**
     * @param point the best point found
     * @param value its objective value
     * @param evaluations objective calls made, the start point included
     */
    record Outcome(double[] point, double value, int evaluations) {
    }

    Outcome maximize(double[] start, Directions directions, double minLambda, int maxEvaluations,
                     Objective objective, Domain domain) {
        double[] best = start.clone();
        domain.normalize(best);
        double bestValue = objective.value(best);
        int evaluations = 1;
        double lambda = 1;
        int dimensions = best.length;
        double[] direction = new double[dimensions];
        double[] trial = new double[dimensions];
        double[] candidate = new double[dimensions];
        while (evaluations < maxEvaluations && lambda >= minLambda) {
            double candidateValue = bestValue;
            boolean moved = false;
            for (int d = 0; d < directions.count() && evaluations < maxEvaluations; d++) {
                directions.direction(best, d, direction);
                for (int sign = 1; sign >= -1 && evaluations < maxEvaluations; sign -= 2) {
                    for (int i = 0; i < dimensions; i++) {
                        trial[i] = best[i] + sign * lambda * direction[i];
                    }
                    domain.normalize(trial);
                    double value = objective.value(trial);
                    evaluations++;
                    if (value > candidateValue) {
                        candidateValue = value;
                        System.arraycopy(trial, 0, candidate, 0, dimensions);
                        moved = true;
                    }
                }
            }
            if (moved) {
                System.arraycopy(candidate, 0, best, 0, dimensions);
                bestValue = candidateValue;
            } else {
                lambda /= 2;
            }
        }
        return new Outcome(best, bestValue, evaluations);
    }

    /**
     * Moves a local maximum to the middle of its plateau. For each direction in order, the largest steps
     * {@code t+} and {@code t-} (down to {@code minLambda}, by halving) that keep the value are found, and the point
     * moves by {@code (t+ - t-) / 2} along the direction when that keeps the value too. An IoU is flat between two
     * pixel centers, so a search can stop a hair inside one; centering leaves margin on both sides, which keeps a
     * later snap to the grid from moving an edge across a center. At most {@code 2 · log2(1 / minLambda) + 1}
     * evaluations per direction.
     */
    Outcome center(Outcome found, Directions directions, double minLambda, Objective objective, Domain domain) {
        double[] point = found.point().clone();
        double value = found.value();
        int evaluations = found.evaluations();
        int dimensions = point.length;
        double[] direction = new double[dimensions];
        double[] trial = new double[dimensions];
        for (int d = 0; d < directions.count(); d++) {
            directions.direction(point, d, direction);
            double[] reach = new double[2];
            for (int side = 0; side < 2; side++) {
                double sign = side == 0 ? 1 : -1;
                double t = 0;
                for (double step = 0.5; step >= minLambda; step /= 2) {
                    for (int i = 0; i < dimensions; i++) {
                        trial[i] = point[i] + sign * (t + step) * direction[i];
                    }
                    domain.normalize(trial);
                    evaluations++;
                    if (objective.value(trial) >= value) {
                        t += step;
                    }
                }
                reach[side] = t;
            }
            double shift = (reach[0] - reach[1]) / 2;
            if (shift != 0) {
                for (int i = 0; i < dimensions; i++) {
                    trial[i] = point[i] + shift * direction[i];
                }
                domain.normalize(trial);
                evaluations++;
                double moved = objective.value(trial);
                if (moved >= value) {
                    System.arraycopy(trial, 0, point, 0, dimensions);
                    value = moved;
                }
            }
        }
        return new Outcome(point, value, evaluations);
    }
}
