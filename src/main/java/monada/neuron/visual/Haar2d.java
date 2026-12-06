package monada.neuron.visual;

/**
 * The scalar reference multiscale 2D Haar wavelet transform of contract {@code visual-geometry/1} Section 6.2 (issue
 * #149): forward and inverse, separable, orthonormal, deterministic, single threaded and bounded to 64x64 and six
 * levels.
 *
 * <p><b>Convention.</b> Square (Mallat) decomposition. One level applies the orthonormal pair
 * {@code a = (x0 + x1) / √2}, {@code d = (x0 - x1) / √2}, with {@code √2 = StrictMath.sqrt(2.0)} and {@code x0} at the
 * even index, to every row of the current approximation (sums to the left half, differences to the right half), then
 * to every column of both halves (sums to the top, differences to the bottom), giving {@code LL}, {@code HL},
 * {@code LH} and {@code HH} (see {@link Subband}); the next level recurses on {@code LL} only. The inverse undoes the
 * levels from the coarsest to the finest, columns before rows, with {@code x0 = (a + d) / √2} and
 * {@code x1 = (a - d) / √2}. Pairs are {@code (2m, 2m + 1)} and never cross a block, so no sample outside the raster is
 * ever read: there is no padding, no wrap around, no mirroring and no boundary extension.
 *
 * <p><b>Bounds.</b> Width and height must each be a power of two, otherwise {@code NOT_POWER_OF_TWO}: an odd or other
 * non power of two side is rejected, never padded or truncated, because any extension would invent samples and put
 * their detail into the pyramid. The depth must satisfy {@code 1 <= levels <= 6} and {@code 2^levels <= min(W, H)},
 * otherwise {@code LEVELS_UNSUPPORTED}; the fixtures use the full depth {@code log2 N}. Rectangular power of two planes
 * are allowed, up to the depth of their smaller side. A depth is held as given and judged per call, so a
 * {@code Haar2d} built with an unsupported depth rejects every plane instead of throwing.
 *
 * <p><b>Arithmetic.</b> In {@code double}, in a fixed order: rows top to bottom, each left to right, then columns left
 * to right, each top to bottom; one division by {@code √2} per output of every pair. {@code -0.0} is stored as
 * {@code +0.0}. Same input, bit identical output, on every platform.
 *
 * <p><b>Cost.</b> Each level does one pair per two samples of its region along rows and again along columns, and a
 * region is a quarter of the previous one, so a pyramid costs fewer than {@code (4 / 3) · W · H} pairs of two outputs
 * each, about 5.5 K pairs at 64x64: {@code O(W · H)} work, against {@code W · H · (W + H)} for the DFT2D reference. Retained storage is the output, {@code W · H} doubles; the only working memory
 * is one buffer of {@code max(W, H)} doubles. Nothing is cached between calls.
 *
 * <p><b>Input.</b> The plane's stored values, in whatever color space they are: the transform never linearizes or
 * encodes, and the pyramid records the color space and channel it was computed on. A pyramid describes local intensity
 * differences at dyadic scales of the sample grid; it is never a frequency of light, never an object label and never a
 * {@code Signal}, and a large detail coefficient identifies no semantics.
 *
 * <p>The class is immutable, so one instance may be shared between threads; each call is single threaded and allocates
 * its own buffers.
 */
public final class Haar2d {

    private static final double ROOT_TWO = StrictMath.sqrt(2.0);

    private final int levels;

    /**
     * @param levels the depth of every forward decomposition; checked against each plane, never here
     */
    public Haar2d(int levels) {
        this.levels = levels;
    }

    /** The depth this transform decomposes to. */
    public int levels() {
        return levels;
    }

    /**
     * Decomposes one named plane.
     *
     * <p>Checks run in this order and the first match wins: {@code NOT_POWER_OF_TWO}, {@code LEVELS_UNSUPPORTED},
     * {@code COLOR_SPACE_MISMATCH}. A plane's size is already within {@code [1, 64]}.
     *
     * @param plane the samples, in any color space
     * @param channel the named plane they are, recorded in the pyramid
     * @return {@link Result.Ok} with the pyramid; {@link VisualRejectionReason#NOT_POWER_OF_TWO} when the width or height
     *         is not a power of two; {@link VisualRejectionReason#LEVELS_UNSUPPORTED} when the depth does not fit the
     *         plane; {@link VisualRejectionReason#COLOR_SPACE_MISMATCH} for an {@link ImageChannel#A} plane that is not
     *         {@link ColorSpace#LINEAR}
     * @throws IllegalArgumentException for a null argument
     */
    public Result<WaveletPyramid2D> forward(ImagePlane plane, ImageChannel channel) {
        if (plane == null || channel == null) {
            throw new IllegalArgumentException("plane and channel must not be null");
        }
        VisualRejectionReason rejection = WaveletPyramid2D.shapeRejection(plane.width(), plane.height(), levels,
                plane.colorSpace(), channel);
        if (rejection != null) {
            return new Result.Rejected<>(new VisualRejection(rejection));
        }
        return new Result.Ok<>(transform(plane, channel));
    }

    /**
     * Decomposes each named plane of an image on its own, at this transform's depth.
     *
     * @return {@link Result.Ok} with the four pyramids; {@link VisualRejectionReason#NOT_POWER_OF_TWO} or
     *         {@link VisualRejectionReason#LEVELS_UNSUPPORTED} when the image's size does not take this depth (the
     *         four planes share one size, so they share one outcome)
     * @throws IllegalArgumentException for a null image
     */
    public Result<RgbaWaveletPyramid> forward(RgbaImage image) {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }
        // The alpha plane is LINEAR by construction of RgbaImage, so the alpha check is the only one that can differ.
        VisualRejectionReason rejection = WaveletPyramid2D.shapeRejection(image.r().width(), image.r().height(), levels,
                image.alpha().colorSpace(), ImageChannel.A);
        if (rejection != null) {
            return new Result.Rejected<>(new VisualRejection(rejection));
        }
        return new Result.Ok<>(new RgbaWaveletPyramid(transform(image.r(), ImageChannel.R),
                transform(image.g(), ImageChannel.G), transform(image.b(), ImageChannel.B),
                transform(image.alpha(), ImageChannel.A)));
    }

    /**
     * Reconstructs the plane a pyramid describes, at the pyramid's own depth and in its source color space.
     *
     * <p>Each reconstructed sample is checked against {@code [0, 1]}, then clamped (see {@link Inverse}); the Haar
     * basis is real, so {@link Inverse#maxImaginary()} is always {@code 0}. The coefficient bound of
     * {@link WaveletPyramid2D} keeps every value finite, so the result is always complete.
     *
     * @return {@link Result.Ok} with the clamped plane and its overshoot; every valid pyramid is invertible, so no
     *         rejection occurs
     * @throws IllegalArgumentException for a null pyramid
     */
    public Result<Inverse> inverse(WaveletPyramid2D pyramid) {
        if (pyramid == null) {
            throw new IllegalArgumentException("pyramid must not be null");
        }
        int w = pyramid.width();
        int h = pyramid.height();
        double[] c = pyramid.storage().clone();
        double[] buffer = new double[Math.max(w, h)];
        for (int level = pyramid.levels(); level >= 1; level--) {
            int regionWidth = w >> (level - 1);
            int regionHeight = h >> (level - 1);
            int halfWidth = regionWidth / 2;
            int halfHeight = regionHeight / 2;
            // Columns first: undo the vertical pairs of both halves.
            for (int x = 0; x < regionWidth; x++) {
                for (int n = 0; n < halfHeight; n++) {
                    double a = c[n * w + x];
                    double d = c[(halfHeight + n) * w + x];
                    buffer[2 * n] = (a + d) / ROOT_TWO;
                    buffer[2 * n + 1] = (a - d) / ROOT_TWO;
                }
                for (int y = 0; y < regionHeight; y++) {
                    c[y * w + x] = buffer[y];
                }
            }
            // Then rows: undo the horizontal pairs.
            for (int y = 0; y < regionHeight; y++) {
                int row = y * w;
                for (int m = 0; m < halfWidth; m++) {
                    double a = c[row + m];
                    double d = c[row + halfWidth + m];
                    buffer[2 * m] = (a + d) / ROOT_TWO;
                    buffer[2 * m + 1] = (a - d) / ROOT_TWO;
                }
                System.arraycopy(buffer, 0, c, row, regionWidth);
            }
        }
        double overshoot = 0;
        for (int i = 0; i < c.length; i++) {
            double value = c[i];
            if (value < 0) {
                overshoot = Math.max(overshoot, -value);
                value = 0;
            } else if (value > 1) {
                overshoot = Math.max(overshoot, value - 1);
                value = 1;
            }
            c[i] = value + 0.0;
        }
        ImagePlane plane = new ImagePlane(w, h, c, pyramid.sourceColorSpace());
        return new Result.Ok<>(new Inverse(plane, overshoot, 0));
    }

    private WaveletPyramid2D transform(ImagePlane plane, ImageChannel channel) {
        int w = plane.width();
        int h = plane.height();
        double[] c = plane.storage().clone();
        double[] buffer = new double[Math.max(w, h)];
        for (int level = 1; level <= levels; level++) {
            int regionWidth = w >> (level - 1);
            int regionHeight = h >> (level - 1);
            int halfWidth = regionWidth / 2;
            int halfHeight = regionHeight / 2;
            // Rows: sums to the left half, differences to the right half.
            for (int y = 0; y < regionHeight; y++) {
                int row = y * w;
                for (int m = 0; m < halfWidth; m++) {
                    double x0 = c[row + 2 * m];
                    double x1 = c[row + 2 * m + 1];
                    buffer[m] = (x0 + x1) / ROOT_TWO;
                    buffer[halfWidth + m] = (x0 - x1) / ROOT_TWO;
                }
                System.arraycopy(buffer, 0, c, row, regionWidth);
            }
            // Columns of both halves: sums to the top, differences to the bottom.
            for (int x = 0; x < regionWidth; x++) {
                for (int n = 0; n < halfHeight; n++) {
                    double y0 = c[2 * n * w + x];
                    double y1 = c[(2 * n + 1) * w + x];
                    buffer[n] = (y0 + y1) / ROOT_TWO;
                    buffer[halfHeight + n] = (y0 - y1) / ROOT_TWO;
                }
                for (int y = 0; y < regionHeight; y++) {
                    c[y * w + x] = buffer[y];
                }
            }
        }
        for (int i = 0; i < c.length; i++) {
            c[i] += 0.0;
        }
        return new WaveletPyramid2D(w, h, levels, c, plane.colorSpace(), channel);
    }
}
