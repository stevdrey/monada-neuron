// ABOUTME: A texture fill of issue #150: an RGBA image sampled in the canonical space of the shape it paints.
// ABOUTME: Holds the image by reference; either color space and any size the image type allows.
package monada.neuron.visual;

/**
 * An image used as a fill (contract {@code visual-geometry/1} Sections 3.3 and 5). The {@link Compositor} reads it
 * with nearest neighbour sampling at the texture's own size: the canonical point {@code (u, v)} of a covered pixel
 * reads texel {@code (min(floor(u · W), W − 1), min(floor(v · H), H − 1))}, and the texel alpha multiplies the
 * appearance alpha. An {@link ColorSpace#SRGB} texture is converted to linear light texel by texel as it is read, so
 * passing a {@link ColorSpace#LINEAR} image saves that work. The image may be rectangular.
 *
 * @param image the texels, shared by reference; never null
 */
public record Texture(RgbaImage image) implements Fill {

    public Texture {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }
    }
}
