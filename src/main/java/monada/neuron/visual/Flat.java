// ABOUTME: A flat fill of issue #150: one sRGB color for every covered pixel of a layer.
// ABOUTME: Validates each channel into [0, 1] and stores negative zero as positive zero.
package monada.neuron.visual;

/**
 * One color for a whole layer, in sRGB with straight alpha left to the {@link Appearance} (contract
 * {@code visual-geometry/1} Sections 3.3 and 5). The {@link Compositor} converts it to linear light once per layer.
 *
 * @param r red, sRGB encoded, in {@code [0, 1]}
 * @param g green, sRGB encoded, in {@code [0, 1]}
 * @param b blue, sRGB encoded, in {@code [0, 1]}
 */
public record Flat(double r, double g, double b) implements Fill {

    public Flat {
        r = requireUnit(r, "r");
        g = requireUnit(g, "g");
        b = requireUnit(b, "b");
    }

    private static double requireUnit(double value, String name) {
        // The negated form also rejects NaN, which fails every comparison.
        if (!(value >= 0 && value <= 1)) {
            throw new IllegalArgumentException(name + " must be finite and in [0, 1], was " + value);
        }
        return value + 0.0;
    }
}
