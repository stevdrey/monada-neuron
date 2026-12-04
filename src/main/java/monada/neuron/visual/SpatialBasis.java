package monada.neuron.visual;

/**
 * The basis a 2D spatial spectrum is expressed in (contract {@code visual-geometry/1} Sections 2.1, 3.3 and 6,
 * issue #148).
 *
 * <p>A spatial basis indexes frequencies of a sample grid in cycles per image width and height. It is never a
 * frequency of light: the {@code R}, {@code G} and {@code B} planes are display primaries, and the spectrum of one of
 * them says how its samples vary across the raster, not what color they are (contract Section 2.3).
 */
public enum SpatialBasis {

    /**
     * The 2D discrete Fourier transform {@code F[u, v] = Σ_x Σ_y f[x, y] · exp(-2πi (u x / W + v y / H))}: bin
     * {@code (u, v)} is {@code u} cycles per image width and {@code v} cycles per image height, unnormalized forward,
     * {@code 1 / (W · H)} on the inverse.
     */
    DFT2D
}
