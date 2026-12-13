// ABOUTME: The color source of an appearance (issue #150): a flat sRGB color or an image texture, nothing else.
// ABOUTME: Sealed with no method, so a renderer switches on the two cases and no third kind can appear.
package monada.neuron.visual;

/**
 * What an {@link Appearance} paints with (contract {@code visual-geometry/1} Sections 3.3 and 5): a {@link Flat}
 * color or a {@link Texture}. A fill belongs to an appearance and never to a geometry, and it carries no label.
 */
public sealed interface Fill permits Flat, Texture {
}
