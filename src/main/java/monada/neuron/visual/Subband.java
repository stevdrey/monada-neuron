package monada.neuron.visual;

/**
 * The orientation of a 2D Haar wavelet subband (contract {@code visual-geometry/1} Section 6.2, issue #149).
 *
 * <p>The first letter is the filter applied along rows (horizontally, along {@code x}), the second the filter applied
 * along columns (vertically, along {@code y}): {@code L} is the pair sum {@code (x0 + x1) / √2}, {@code H} the pair
 * difference {@code (x0 - x1) / √2}. An orientation names which way samples change inside a block, not what the
 * block shows: a large coefficient is a local intensity difference, never an edge class, an object part or a label.
 */
public enum Subband {

    /** Low pass both ways: the block average scaled by the block side; stored only at the coarsest level. */
    LL,

    /**
     * Low pass horizontally, high pass vertically: the top half of a block minus its bottom half, so it responds to
     * horizontal edges.
     */
    LH,

    /**
     * High pass horizontally, low pass vertically: the left half of a block minus its right half, so it responds to
     * vertical edges.
     */
    HL,

    /** High pass both ways: the difference of the two diagonals of a block, so it responds to diagonal structure. */
    HH
}
