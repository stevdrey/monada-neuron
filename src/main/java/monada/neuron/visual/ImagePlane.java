package monada.neuron.visual;

import java.util.Arrays;
import java.util.Objects;

/**
 * An immutable plane of samples in {@code [0, 1]}, at most 64x64, in one {@link ColorSpace} (contract
 * {@code visual-geometry/1} Sections 3.3 and 5).
 *
 * <p><b>Layout.</b> One contiguous {@code double[]} in row major order: sample {@code (x, y)} is at index
 * {@code y · width + x}, with no padding, so the stride of a row is {@code width}. Planes may be rectangular. A plane
 * is one named channel ({@code R}, {@code G}, {@code B} or {@code A} of an {@link RgbaImage}); it carries no channel
 * position, no geometry, no spectrum and no label.
 *
 * <p><b>Values.</b> Every sample is finite and in {@code [0, 1]}; {@code -0.0} is stored as {@code +0.0}, so two planes
 * with the same values are equal. The array passed to {@link #of} is copied before it is checked and
 * {@link #samples()} returns a copy, so no caller can reach or alias the stored samples.
 *
 * <p><b>Conversions.</b> {@link #toLinear()} and {@link #toSrgb()} apply the transfer functions of
 * {@link SrgbCodec#toLinear(double)} and {@link SrgbCodec#toSrgb(double)} sample by sample into one new array, in index
 * order, with no per sample object. A conversion to the plane's own color space returns the plane itself.
 */
public final class ImagePlane {

    static final int MAX_SIZE = 64;

    private final int width;
    private final int height;
    private final double[] samples;
    private final ColorSpace colorSpace;

    /** Takes ownership of {@code samples} without copying or checking; callers in this package hand over a fresh array. */
    ImagePlane(int width, int height, double[] samples, ColorSpace colorSpace) {
        this.width = width;
        this.height = height;
        this.samples = samples;
        this.colorSpace = colorSpace;
    }

    /**
     * Builds a plane from row major samples.
     *
     * @param width the number of columns
     * @param height the number of rows
     * @param samples {@code width · height} values in {@code [0, 1]}, sample {@code (x, y)} at {@code y · width + x};
     *                copied
     * @param colorSpace how the samples encode intensity
     * @return {@link Result.Ok} with the plane, or {@link VisualRejectionReason#SIZE_UNSUPPORTED} when the width or
     *         height is outside {@code [1, 64]}
     * @throws IllegalArgumentException for a null argument, and, after the size check, for a sample count other than
     *                                  {@code width · height} or a sample that is NaN, infinite or outside {@code [0, 1]}
     */
    public static Result<ImagePlane> of(int width, int height, double[] samples, ColorSpace colorSpace) {
        if (samples == null) {
            throw new IllegalArgumentException("samples must not be null");
        }
        if (colorSpace == null) {
            throw new IllegalArgumentException("colorSpace must not be null");
        }
        if (width < 1 || width > MAX_SIZE || height < 1 || height > MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        int count = width * height;
        if (samples.length != count) {
            throw new IllegalArgumentException(
                    "a " + width + "x" + height + " plane needs " + count + " samples, got " + samples.length);
        }
        // Copy before checking: a caller that writes to its array during this call cannot store an unchecked value.
        double[] copy = samples.clone();
        for (int i = 0; i < count; i++) {
            double value = copy[i];
            // The negated form also rejects NaN, which fails every comparison.
            if (!(value >= 0 && value <= 1)) {
                throw new IllegalArgumentException(
                        "sample " + i + " (x " + i % width + ", y " + i / width + ") must be finite and in [0, 1], got "
                                + value);
            }
            copy[i] = value + 0.0;
        }
        return new Result.Ok<>(new ImagePlane(width, height, copy, colorSpace));
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public ColorSpace colorSpace() {
        return colorSpace;
    }

    /**
     * Reads one sample without allocating.
     *
     * @throws IndexOutOfBoundsException when {@code x} or {@code y} is outside the plane
     */
    public double sample(int x, int y) {
        Objects.checkIndex(x, width);
        Objects.checkIndex(y, height);
        return samples[y * width + x];
    }

    /** A copy of the row major samples. */
    public double[] samples() {
        return samples.clone();
    }

    /** This plane in {@link ColorSpace#LINEAR}: the sRGB decoding function per sample, or this plane when already linear. */
    public ImagePlane toLinear() {
        if (colorSpace == ColorSpace.LINEAR) {
            return this;
        }
        double[] out = new double[samples.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = SrgbCodec.linear(samples[i]);
        }
        return new ImagePlane(width, height, out, ColorSpace.LINEAR);
    }

    /** This plane in {@link ColorSpace#SRGB}: the sRGB encoding function per sample, or this plane when already sRGB. */
    public ImagePlane toSrgb() {
        if (colorSpace == ColorSpace.SRGB) {
            return this;
        }
        double[] out = new double[samples.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = SrgbCodec.srgb(samples[i]);
        }
        return new ImagePlane(width, height, out, ColorSpace.SRGB);
    }

    /** The stored array, read only; for the codec and the image in this package, which never write to it. */
    double[] storage() {
        return samples;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ImagePlane plane
                && width == plane.width
                && height == plane.height
                && colorSpace == plane.colorSpace
                && Arrays.equals(samples, plane.samples);
    }

    @Override
    public int hashCode() {
        // The name, not Enum.hashCode(): an identity hash would differ between runs.
        return 31 * (31 * (31 * width + height) + colorSpace.name().hashCode()) + Arrays.hashCode(samples);
    }

    @Override
    public String toString() {
        return "ImagePlane[" + width + "x" + height + ", " + colorSpace + "]";
    }
}
