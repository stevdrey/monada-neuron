package monada.neuron.visual;

import java.util.Arrays;
import java.util.Objects;

/**
 * An immutable multiscale 2D Haar wavelet decomposition of one named image plane: the approximation {@link Subband#LL}
 * of the coarsest level and the three detail subbands {@link Subband#LH}, {@link Subband#HL}, {@link Subband#HH} of
 * every level, with its basis, the color space of the samples it was computed on and the channel they came from
 * (contract {@code visual-geometry/1} Sections 3.3 and 6.2, issue #149).
 *
 * <p><b>Scales and orientations.</b> Level {@code j} runs from {@code 1}, the finest, to {@link #levels()}, the
 * coarsest. Every subband of level {@code j} is {@code (width / 2^j) x (height / 2^j)}; its coefficient {@code (m, n)}
 * describes the {@code 2^j x 2^j} pixel block with top left pixel {@code (m · 2^j, n · 2^j)}, and nothing outside it
 * ({@link #supportPixels(int)}). A level is a spatial scale of the sample grid in pixels; it is never a frequency in
 * Hz and never a frequency of light. The orientation is the {@link Subband}: {@code LH} responds to horizontal edges,
 * {@code HL} to vertical edges and {@code HH} to diagonal structure.
 *
 * <p><b>Signs.</b> Every pair is {@code a = (x0 + x1) / √2}, {@code d = (x0 - x1) / √2} with {@code x0} at the even
 * index, so a detail is positive where the left (or top) half of its block is brighter than the right (or bottom)
 * half, and negative for the opposite step. Normalization is orthonormal: a coefficient is the sum of its block's
 * samples weighted by {@code ±2^-j}, the {@code LL} coefficient is the block sum over {@code 2^levels}, and the energy
 * {@code Σ c²} equals the plane's {@code Σ x²}.
 *
 * <p><b>Layout.</b> One contiguous {@code double[]} of {@code width · height} coefficients with row stride
 * {@code width}, in the square (Mallat) arrangement the in place transform leaves behind: level {@code j} occupies
 * the top left {@code (width / 2^(j-1)) x (height / 2^(j-1))} region, with {@code HL} in its top right quarter,
 * {@code LH} in its bottom left quarter and {@code HH} in its bottom right quarter; the top left quarter of the
 * coarsest level is {@code LL}. So retained storage equals the plane's own, {@code W · H} doubles, half of a
 * {@link Spectrum2D}, with no per subband array and no per coefficient object. {@link #subband(Subband, int)} copies one
 * subband out in row major order.
 *
 * <p><b>Values.</b> Every coefficient is finite and at most {@link #coefficientBound()} in magnitude, which is twice
 * the largest a plane of samples in {@code [0, 1]} produces ({@code 2^levels}, the {@code LL} of a white plane):
 * headroom for rounding and for edited pyramids, with no overflow anywhere in the inverse. {@code -0.0} is stored as
 * {@code +0.0}. Arrays passed to {@link #of} are copied before they are checked, and every read returns a copy.
 */
public final class WaveletPyramid2D {

    /** The deepest decomposition the contract supports. */
    public static final int MAX_LEVELS = 6;

    private final int width;
    private final int height;
    private final int levels;
    private final double[] coefficients;
    private final ColorSpace sourceColorSpace;
    private final ImageChannel sourceChannel;

    /** Takes ownership of the array without copying or checking; {@link Haar2d} hands over a fresh, bounded array. */
    WaveletPyramid2D(int width, int height, int levels, double[] coefficients, ColorSpace sourceColorSpace,
                     ImageChannel sourceChannel) {
        this.width = width;
        this.height = height;
        this.levels = levels;
        this.coefficients = coefficients;
        this.sourceColorSpace = sourceColorSpace;
        this.sourceChannel = sourceChannel;
    }

    /**
     * Builds a {@link SpatialBasis#HAAR2D} pyramid from coefficients in the layout described above, for example one
     * edited from the output of {@link Haar2d#forward(ImagePlane, ImageChannel)}.
     *
     * <p>Checks run in this order and the first match wins: {@code SIZE_UNSUPPORTED}, {@code NOT_POWER_OF_TWO},
     * {@code LEVELS_UNSUPPORTED}, {@code COLOR_SPACE_MISMATCH}, then the array checks, which throw.
     *
     * @param width the source plane's width
     * @param height the source plane's height
     * @param levels the depth of the decomposition
     * @param coefficients {@code width · height} coefficients, row stride {@code width}, Mallat arrangement; copied
     * @param sourceColorSpace the color space of the samples the pyramid describes; the inverse returns a plane in it
     * @param sourceChannel the named plane the samples came from
     * @return {@link Result.Ok} with the pyramid; {@link VisualRejectionReason#SIZE_UNSUPPORTED} when the width or
     *         height is outside {@code [1, 64]}; {@link VisualRejectionReason#NOT_POWER_OF_TWO} when either is not a
     *         power of two; {@link VisualRejectionReason#LEVELS_UNSUPPORTED} when {@code levels} is below {@code 1},
     *         above {@link #MAX_LEVELS} or {@code 2^levels} exceeds the smaller side;
     *         {@link VisualRejectionReason#COLOR_SPACE_MISMATCH} for an {@link ImageChannel#A} pyramid whose color
     *         space is not {@link ColorSpace#LINEAR}
     * @throws IllegalArgumentException for a null argument, and, after those checks, for an array length other than
     *                                  {@code width · height} or a coefficient that is NaN, infinite or larger than
     *                                  {@link #coefficientBound()} in magnitude
     */
    public static Result<WaveletPyramid2D> of(int width, int height, int levels, double[] coefficients,
                                              ColorSpace sourceColorSpace, ImageChannel sourceChannel) {
        if (coefficients == null) {
            throw new IllegalArgumentException("coefficients must not be null");
        }
        if (sourceColorSpace == null || sourceChannel == null) {
            throw new IllegalArgumentException("sourceColorSpace and sourceChannel must not be null");
        }
        if (width < 1 || width > ImagePlane.MAX_SIZE || height < 1 || height > ImagePlane.MAX_SIZE) {
            return rejected(VisualRejectionReason.SIZE_UNSUPPORTED);
        }
        VisualRejectionReason shape = shapeRejection(width, height, levels, sourceColorSpace, sourceChannel);
        if (shape != null) {
            return rejected(shape);
        }
        int count = width * height;
        if (coefficients.length != count) {
            throw new IllegalArgumentException("a " + width + "x" + height + " pyramid needs " + count
                    + " coefficients, got " + coefficients.length);
        }
        double bound = bound(levels);
        // Copy before checking: a caller that writes to its array during this call cannot store an unchecked value.
        double[] copy = coefficients.clone();
        for (int i = 0; i < count; i++) {
            double value = copy[i];
            // The negated form also rejects NaN, which fails every comparison.
            if (!(Math.abs(value) <= bound)) {
                throw new IllegalArgumentException("coefficient " + i + " (x " + i % width + ", y " + i / width
                        + ") must be finite and at most " + bound + " in magnitude, got " + value);
            }
            copy[i] = value + 0.0;
        }
        return new Result.Ok<>(new WaveletPyramid2D(width, height, levels, copy, sourceColorSpace, sourceChannel));
    }

    /**
     * The rejection a well formed plane of this size, depth, color space and channel gets, or {@code null}: power of
     * two first, then depth, then the alpha color space. Shared by {@link #of} and {@link Haar2d}.
     */
    static VisualRejectionReason shapeRejection(int width, int height, int levels, ColorSpace colorSpace,
                                                ImageChannel channel) {
        if (Integer.bitCount(width) != 1 || Integer.bitCount(height) != 1) {
            return VisualRejectionReason.NOT_POWER_OF_TWO;
        }
        if (levels < 1 || levels > MAX_LEVELS || (1 << levels) > Math.min(width, height)) {
            return VisualRejectionReason.LEVELS_UNSUPPORTED;
        }
        if (channel == ImageChannel.A && colorSpace != ColorSpace.LINEAR) {
            return VisualRejectionReason.COLOR_SPACE_MISMATCH;
        }
        return null;
    }

    /** {@code 2^(levels + 1)}: twice the largest coefficient magnitude of a plane in {@code [0, 1]}. */
    static double bound(int levels) {
        return 2.0 * (1 << levels);
    }

    private static <T> Result<T> rejected(VisualRejectionReason reason) {
        return new Result.Rejected<>(new VisualRejection(reason));
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** The depth: the number of detail levels, level {@code 1} the finest. */
    public int levels() {
        return levels;
    }

    /** Always {@link SpatialBasis#HAAR2D}. */
    public SpatialBasis basis() {
        return SpatialBasis.HAAR2D;
    }

    /** The color space of the samples this pyramid was computed on; the transform never converts it. */
    public ColorSpace sourceColorSpace() {
        return sourceColorSpace;
    }

    /** The named plane the samples came from. */
    public ImageChannel sourceChannel() {
        return sourceChannel;
    }

    /** The largest magnitude a coefficient may have: {@code 2^(levels + 1)}. */
    public double coefficientBound() {
        return bound(levels);
    }

    /**
     * The side in pixels of the square block one coefficient of {@code level} describes: {@code 2^level}. A spatial
     * extent on the sample grid, not a frequency.
     *
     * @throws IndexOutOfBoundsException when {@code level} is outside {@code [1, levels]}
     */
    public int supportPixels(int level) {
        checkLevel(level);
        return 1 << level;
    }

    /**
     * The width of every subband of {@code level}: {@code width / 2^level}.
     *
     * @throws IndexOutOfBoundsException when {@code level} is outside {@code [1, levels]}
     */
    public int subbandWidth(int level) {
        checkLevel(level);
        return width >> level;
    }

    /**
     * The height of every subband of {@code level}: {@code height / 2^level}.
     *
     * @throws IndexOutOfBoundsException when {@code level} is outside {@code [1, levels]}
     */
    public int subbandHeight(int level) {
        checkLevel(level);
        return height >> level;
    }

    /**
     * Coefficient {@code (m, n)} of one subband, without allocating.
     *
     * @throws IndexOutOfBoundsException when {@code level}, {@code m} or {@code n} is outside the pyramid
     * @throws IllegalArgumentException for a null band, or {@link Subband#LL} at a level other than {@link #levels()}
     */
    public double coefficient(Subband band, int level, int m, int n) {
        return coefficients[index(band, level, m, n)];
    }

    /**
     * A row major copy of one subband: coefficient {@code (m, n)} at {@code n · subbandWidth(level) + m}.
     *
     * @throws IndexOutOfBoundsException when {@code level} is outside {@code [1, levels]}
     * @throws IllegalArgumentException for a null band, or {@link Subband#LL} at a level other than {@link #levels()}
     */
    public double[] subband(Subband band, int level) {
        int origin = index(band, level, 0, 0);
        int w = width >> level;
        int h = height >> level;
        double[] copy = new double[w * h];
        for (int n = 0; n < h; n++) {
            System.arraycopy(coefficients, origin + n * width, copy, n * w, w);
        }
        return copy;
    }

    /**
     * The energy {@code Σ c²} of one subband, summed in row major order.
     *
     * @throws IndexOutOfBoundsException when {@code level} is outside {@code [1, levels]}
     * @throws IllegalArgumentException for a null band, or {@link Subband#LL} at a level other than {@link #levels()}
     */
    public double energy(Subband band, int level) {
        int origin = index(band, level, 0, 0);
        int w = width >> level;
        int h = height >> level;
        double sum = 0;
        for (int n = 0; n < h; n++) {
            int row = origin + n * width;
            for (int m = 0; m < w; m++) {
                double c = coefficients[row + m];
                sum += c * c;
            }
        }
        return sum;
    }

    /**
     * The total energy {@code Σ c²} in the canonical subband order: {@code LL} of the coarsest level, then for each
     * level from the coarsest to the finest {@code LH}, {@code HL}, {@code HH}. Equal to the plane's {@code Σ x²} up to
     * rounding for an unedited pyramid.
     */
    public double energy() {
        double sum = energy(Subband.LL, levels);
        for (int level = levels; level >= 1; level--) {
            sum += energy(Subband.LH, level);
            sum += energy(Subband.HL, level);
            sum += energy(Subband.HH, level);
        }
        return sum;
    }

    /** A copy of every coefficient in the layout described above, row stride {@code width}. */
    public double[] coefficients() {
        return coefficients.clone();
    }

    /** The stored coefficients, read only; for the inverse in this package, which never writes to them. */
    double[] storage() {
        return coefficients;
    }

    private int index(Subband band, int level, int m, int n) {
        if (band == null) {
            throw new IllegalArgumentException("band must not be null");
        }
        checkLevel(level);
        if (band == Subband.LL && level != levels) {
            throw new IllegalArgumentException("LL is stored at the coarsest level " + levels + " only, not " + level);
        }
        int w = width >> level;
        int h = height >> level;
        Objects.checkIndex(m, w);
        Objects.checkIndex(n, h);
        int x = band == Subband.HL || band == Subband.HH ? w + m : m;
        int y = band == Subband.LH || band == Subband.HH ? h + n : n;
        return y * width + x;
    }

    private void checkLevel(int level) {
        if (level < 1 || level > levels) {
            throw new IndexOutOfBoundsException("level " + level + " is outside [1, " + levels + "]");
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WaveletPyramid2D pyramid
                && width == pyramid.width
                && height == pyramid.height
                && levels == pyramid.levels
                && sourceColorSpace == pyramid.sourceColorSpace
                && sourceChannel == pyramid.sourceChannel
                && Arrays.equals(coefficients, pyramid.coefficients);
    }

    @Override
    public int hashCode() {
        // Names, not Enum.hashCode(): an identity hash would differ between runs.
        int hash = 31 * width + height;
        hash = 31 * hash + levels;
        hash = 31 * hash + sourceColorSpace.name().hashCode();
        hash = 31 * hash + sourceChannel.name().hashCode();
        return 31 * hash + Arrays.hashCode(coefficients);
    }

    @Override
    public String toString() {
        return "WaveletPyramid2D[" + width + "x" + height + ", " + SpatialBasis.HAAR2D + ", levels " + levels
                + ", channel " + sourceChannel + ", source " + sourceColorSpace + "]";
    }
}
