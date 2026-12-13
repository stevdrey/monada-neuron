// ABOUTME: One drawable layer of issue #150: a shape instance joined to an appearance, both by reference.
// ABOUTME: The unit the compositor draws; draw order comes from the instance ordinal, then list order.
package monada.neuron.visual;

/**
 * One placed shape with its paint (contract {@code visual-geometry/1} Sections 3.3 and 8.8). Many layers may share
 * one instance, one geometry or one appearance; a layer copies none of them.
 *
 * @param instance the placed shape; never null
 * @param appearance its fill and alpha; never null
 */
public record Layer(ShapeInstance instance, Appearance appearance) {

    public Layer {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        if (appearance == null) {
            throw new IllegalArgumentException("appearance must not be null");
        }
    }
}
