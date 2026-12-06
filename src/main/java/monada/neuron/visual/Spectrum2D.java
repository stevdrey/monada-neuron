package monada.neuron.visual;

import java.util.Arrays;
import java.util.Objects;

/**
 * An immutable 2D spatial spectrum of one named image plane: the full complex DFT2D plane, with its basis, the color
 * space of the samples it was computed on and the channel they came from (contract {@code visual-geometry/1} Sections
 * 3.3 and 6.1, issue #148).
 *
 * <p><b>Layout.</b> Two contiguous {@code double[]} planes, real and imaginary parts, row major in frequency: bin
 * {@code (u, v)} is at index {@code v · width + u}, with {@code u} in {@code [0, width)} and {@code v} in
 * {@code [0, height)}. The DC bin {@code (0, 0)} is first. Every bin is stored, mirrors included, so the spectrum is
 * always invertible and nothing has to be reconstructed from a symmetry. Retained storage is {@code 2 · W · H}
 * doubles.
 *
 * <p><b>Units.</b> Bin {@code u} is {@code u} cycles per image width and bin {@code v} is {@code v} cycles per image
 * height, counted on the sample grid, never per pixel pitch in any physical unit and never a frequency of light.
 * {@link #horizontalCycles(int)} and {@link #verticalCycles(int)} give the signed frequency: bins above half the size
 * alias to negative frequencies ({@code u - W}). With an even width the bin {@code W / 2} is the Nyquist frequency,
 * whose positive and negative halves coincide; it is reported as {@code +W / 2}.
 *
 * <p><b>Real planes.</b> A spectrum of a real plane is conjugate symmetric:
 * {@code F[(W - u) mod W, (H - v) mod H]} is the conjugate of {@code F[u, v]}. The bins that are their own mirror,
 * {@link #isSelfConjugate(int, int)}, are real up to rounding: DC, and with an even size the Nyquist bins
 * {@code (W / 2, 0)}, {@code (0, H / 2)} and {@code (W / 2, H / 2)}. The type itself does not require the symmetry, so
 * an edited spectrum (a filter, a truncation, a phase change) is a valid value; its inverse reports the imaginary
 * residue instead (see {@link Dft2d#inverse(Spectrum2D)}).
 *
 * <p><b>Values.</b> Every part is finite and at most {@link #coefficientBound()} in magnitude, which is twice the
 * largest magnitude a plane of samples in {@code [0, 1]} can produce ({@code W · H}): headroom for rounding and for
 * edited spectra, small enough that no sum of the inverse can overflow. {@code -0.0} is stored as {@code +0.0}. The
 * arrays passed to {@link #of} are copied before they are checked and {@link #re()} and {@link #im()} return copies.
 */
public final class Spectrum2D {

    private final int width;
    private final int height;
    private final double[] re;
    private final double[] im;
    private final ColorSpace sourceColorSpace;
    private final ImageChannel sourceChannel;

    /** Takes ownership of the arrays without copying or checking; {@link Dft2d} hands over fresh, bounded arrays. */
    Spectrum2D(int width, int height, double[] re, double[] im, ColorSpace sourceColorSpace,
               ImageChannel sourceChannel) {
        this.width = width;
        this.height = height;
        this.re = re;
        this.im = im;
        this.sourceColorSpace = sourceColorSpace;
        this.sourceChannel = sourceChannel;
    }

    /**
     * Builds a {@link SpatialBasis#DFT2D} spectrum from row major real and imaginary parts, for example one edited
     * from the output of {@link Dft2d#forward(ImagePlane, ImageChannel)}.
     *
     * @param width the number of horizontal frequency bins, equal to the source plane's width
     * @param height the number of vertical frequency bins, equal to the source plane's height
     * @param re the real parts, bin {@code (u, v)} at {@code v · width + u}; copied
     * @param im the imaginary parts, same layout; copied
     * @param sourceColorSpace the color space of the samples the spectrum describes; the inverse returns a plane in it
     * @param sourceChannel the named plane the samples came from
     * @return {@link Result.Ok} with the spectrum; {@link VisualRejectionReason#SIZE_UNSUPPORTED} when the width or
     *         height is outside {@code [1, 64]}; {@link VisualRejectionReason#COLOR_SPACE_MISMATCH} for an
     *         {@link ImageChannel#A} spectrum whose color space is not {@link ColorSpace#LINEAR}
     * @throws IllegalArgumentException for a null argument, and, after the size and color space checks, for an array
     *                                  length other than {@code width · height} or a part that is NaN, infinite or
     *                                  larger than {@link #coefficientBound()} in magnitude
     */
    public static Result<Spectrum2D> of(int width, int height, double[] re, double[] im, ColorSpace sourceColorSpace,
                                        ImageChannel sourceChannel) {
        if (re == null || im == null) {
            throw new IllegalArgumentException("re and im must not be null");
        }
        if (sourceColorSpace == null || sourceChannel == null) {
            throw new IllegalArgumentException("sourceColorSpace and sourceChannel must not be null");
        }
        if (width < 1 || width > ImagePlane.MAX_SIZE || height < 1 || height > ImagePlane.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        if (sourceChannel == ImageChannel.A && sourceColorSpace != ColorSpace.LINEAR) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.COLOR_SPACE_MISMATCH));
        }
        int count = width * height;
        if (re.length != count || im.length != count) {
            throw new IllegalArgumentException("a " + width + "x" + height + " spectrum needs " + count
                    + " real and imaginary parts, got " + re.length + " and " + im.length);
        }
        double bound = bound(width, height);
        // Copy before checking: a caller that writes to its arrays during this call cannot store an unchecked value.
        double[] reCopy = re.clone();
        double[] imCopy = im.clone();
        for (int i = 0; i < count; i++) {
            reCopy[i] = checked(reCopy[i], bound, "re", i, width);
            imCopy[i] = checked(imCopy[i], bound, "im", i, width);
        }
        return new Result.Ok<>(new Spectrum2D(width, height, reCopy, imCopy, sourceColorSpace, sourceChannel));
    }

    private static double checked(double value, double bound, String part, int index, int width) {
        // The negated form also rejects NaN, which fails every comparison.
        if (!(Math.abs(value) <= bound)) {
            throw new IllegalArgumentException(part + " of bin " + index + " (u " + index % width + ", v "
                    + index / width + ") must be finite and at most " + bound + " in magnitude, got " + value);
        }
        return value + 0.0;
    }

    /** {@code 2 · W · H}: twice the largest coefficient magnitude of a plane in {@code [0, 1]}. */
    static double bound(int width, int height) {
        return 2.0 * width * height;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Always {@link SpatialBasis#DFT2D}. */
    public SpatialBasis basis() {
        return SpatialBasis.DFT2D;
    }

    /** The color space of the samples this spectrum was computed on; the transform never converts it. */
    public ColorSpace sourceColorSpace() {
        return sourceColorSpace;
    }

    /** The named plane the samples came from. */
    public ImageChannel sourceChannel() {
        return sourceChannel;
    }

    /** The largest magnitude a real or imaginary part may have: {@code 2 · width · height}. */
    public double coefficientBound() {
        return bound(width, height);
    }

    /**
     * The real part of bin {@code (u, v)}, without allocating.
     *
     * @throws IndexOutOfBoundsException when {@code u} or {@code v} is outside the spectrum
     */
    public double re(int u, int v) {
        return re[index(u, v)];
    }

    /**
     * The imaginary part of bin {@code (u, v)}, without allocating.
     *
     * @throws IndexOutOfBoundsException when {@code u} or {@code v} is outside the spectrum
     */
    public double im(int u, int v) {
        return im[index(u, v)];
    }

    /**
     * The magnitude {@code |F[u, v]|}, by {@code StrictMath.hypot}.
     *
     * @throws IndexOutOfBoundsException when {@code u} or {@code v} is outside the spectrum
     */
    public double magnitude(int u, int v) {
        int i = index(u, v);
        return StrictMath.hypot(re[i], im[i]);
    }

    /**
     * The phase {@code atan2(im, re)} of bin {@code (u, v)} in {@code (-π, π]}: {@code -π} is reported as {@code π}
     * and {@code -0.0} as {@code 0.0} (contract Section 6.1). A bin of magnitude {@code 0} has phase {@code 0}. The
     * phase of a bin much smaller than the plane's largest one is rounding noise; the contract compares phases only
     * where the magnitude is at least {@code 1e-12} times the largest.
     *
     * @throws IndexOutOfBoundsException when {@code u} or {@code v} is outside the spectrum
     */
    public double phase(int u, int v) {
        int i = index(u, v);
        double phase = StrictMath.atan2(im[i], re[i]);
        // Unreachable today (-0.0 is never stored, so atan2 never returns -π); kept so (-π, π] survives a new path.
        return phase == -Math.PI ? Math.PI : phase + 0.0;
    }

    /**
     * The signed horizontal frequency of column {@code u} in cycles per image width: {@code u} up to
     * {@code floor(W / 2)}, {@code u - W} above it.
     *
     * @throws IndexOutOfBoundsException when {@code u} is outside {@code [0, width)}
     */
    public int horizontalCycles(int u) {
        Objects.checkIndex(u, width);
        return u <= width / 2 ? u : u - width;
    }

    /**
     * The signed vertical frequency of row {@code v} in cycles per image height: {@code v} up to
     * {@code floor(H / 2)}, {@code v - H} above it.
     *
     * @throws IndexOutOfBoundsException when {@code v} is outside {@code [0, height)}
     */
    public int verticalCycles(int v) {
        Objects.checkIndex(v, height);
        return v <= height / 2 ? v : v - height;
    }

    /**
     * Whether bin {@code (u, v)} is its own conjugate mirror: DC, and with an even size the Nyquist bins. For a real
     * plane its imaginary part is {@code 0} up to rounding, and the contract's lossy arm counts it as one real number.
     *
     * @throws IndexOutOfBoundsException when {@code u} or {@code v} is outside the spectrum
     */
    public boolean isSelfConjugate(int u, int v) {
        index(u, v);
        return (2 * u) % width == 0 && (2 * v) % height == 0;
    }

    /** A copy of the row major real parts. */
    public double[] re() {
        return re.clone();
    }

    /** A copy of the row major imaginary parts. */
    public double[] im() {
        return im.clone();
    }

    /** The stored real parts, read only; for the inverse in this package, which never writes to them. */
    double[] reStorage() {
        return re;
    }

    /** The stored imaginary parts, read only; for the inverse in this package, which never writes to them. */
    double[] imStorage() {
        return im;
    }

    private int index(int u, int v) {
        Objects.checkIndex(u, width);
        Objects.checkIndex(v, height);
        return v * width + u;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Spectrum2D spectrum
                && width == spectrum.width
                && height == spectrum.height
                && sourceColorSpace == spectrum.sourceColorSpace
                && sourceChannel == spectrum.sourceChannel
                && Arrays.equals(re, spectrum.re)
                && Arrays.equals(im, spectrum.im);
    }

    @Override
    public int hashCode() {
        // Names, not Enum.hashCode(): an identity hash would differ between runs.
        int hash = 31 * width + height;
        hash = 31 * hash + sourceColorSpace.name().hashCode();
        hash = 31 * hash + sourceChannel.name().hashCode();
        hash = 31 * hash + Arrays.hashCode(re);
        return 31 * hash + Arrays.hashCode(im);
    }

    @Override
    public String toString() {
        return "Spectrum2D[" + width + "x" + height + ", " + SpatialBasis.DFT2D + ", channel " + sourceChannel
                + ", source " + sourceColorSpace + "]";
    }
}
