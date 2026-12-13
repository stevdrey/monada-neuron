// ABOUTME: How one layer is painted (issue #150): a fill and a straight alpha, attached at render time.
// ABOUTME: Kept apart from geometry and pose, so one shape can be drawn many times in different colors.
package monada.neuron.visual;

/**
 * The color and opacity of one layer (contract {@code visual-geometry/1} Sections 2.1, 3.3 and 5). An appearance is
 * attached to a {@link ShapeInstance} by a {@link Layer} at render time; no geometry and no instance stores one, and
 * it carries no label.
 *
 * @param fill the color source; never null
 * @param alpha straight opacity in {@code [0, 1]}; {@code 0} draws nothing
 */
public record Appearance(Fill fill, double alpha) {

    public Appearance {
        if (fill == null) {
            throw new IllegalArgumentException("fill must not be null");
        }
        // The negated form also rejects NaN, which fails every comparison.
        if (!(alpha >= 0 && alpha <= 1)) {
            throw new IllegalArgumentException("alpha must be finite and in [0, 1], was " + alpha);
        }
        alpha += 0.0;
    }
}
