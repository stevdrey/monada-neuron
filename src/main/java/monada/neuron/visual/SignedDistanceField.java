package monada.neuron.visual;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A signed distance field sampled at the pixel centers of a square raster (contract {@code visual-geometry/1}
 * Section 4.6): the Euclidean distance in pixels from each center to the nearest {@link Contour} segment, negative
 * inside, positive outside, clamped to {@code [-BAND, BAND]}.
 *
 * <p><b>Sign and zero crossing.</b> The sign is the center rule fill of the contour, so {@code distance < 0}
 * reproduces the mask exactly ({@link #mask()}). Contour vertices are pixel corners, so no center lies on an edge and
 * no distance is {@code 0}: across every contour edge a {@code -0.5} sample faces a {@code +0.5} one, and the zero
 * level lies on the edge between them. A narrow feature is never smoothed away, because the sign is not derived from
 * the clamped magnitude.
 *
 * <p><b>Clipping.</b> Outside the raster is background, so a contour segment runs along the border under every
 * foreground border pixel: a full mask gives {@code -0.5} on its border pixels, {@code -1.5} one pixel in, and so on,
 * clamped at {@code -4}. An empty contour gives {@code +4} everywhere. Distances at or beyond the band are stored as
 * the band; the field does not say how far beyond.
 *
 * <p><b>Resolution.</b> The field can be sampled at any size {@code n} whose corners hold the contour's vertices: at
 * the traced size it is the mask's field, at a multiple of it the field of the upsampled mask, with distances in
 * pixels of {@code n}.
 *
 * <p><b>Algorithm.</b> Distances are exactly those of the contract's brute force reference (every center against
 * every segment, clamped), computed in {@code O(N² + Σ (len + 8) · 8)} instead of {@code O(N² · E)}: each segment
 * lowers the squared distance only of the centers within the band around it, because a center farther away is
 * clamped anyway. Squared distances are kept as exact integers in half pixel units, so the minimum is exact and one
 * {@code StrictMath.sqrt} per sample gives the reference value bit for bit. Storage is {@code 8 · N²} bytes, 32 KiB
 * at 64x64; working memory one {@code int} per sample.
 */
public final class SignedDistanceField {

    /** The clamping band in pixels, a constant of the contract. */
    public static final double BAND = 4.0;

    /** The band in half pixel units, squared. */
    private static final int BAND_SQUARED_HALVES = 64;

    private static final PixelContours CONTOURS = new PixelContours();

    private final int size;
    private final double[] distances;

    private SignedDistanceField(int size, double[] distances) {
        this.size = size;
        this.distances = distances;
    }

    /**
     * Samples the field of {@code contour} at the centers of an {@code n x n} raster.
     *
     * @return the field; {@link VisualRejectionReason#SIZE_UNSUPPORTED} for {@code n} outside {@code [1, 64]};
     *         {@link VisualRejectionReason#BELOW_GRID_RESOLUTION} when some vertex is not a pixel corner at size
     *         {@code n}, as for {@link Contour#rasterize(int)}
     * @throws IllegalArgumentException for a null contour
     */
    public static Result<SignedDistanceField> of(Contour contour, int n) {
        if (contour == null) {
            throw new IllegalArgumentException("contour must not be null");
        }
        if (n < 1 || n > BinaryMask.MAX_SIZE) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.SIZE_UNSUPPORTED));
        }
        List<int[]> corners = CONTOURS.corners(contour.rings(), n);
        if (corners == null) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.BELOW_GRID_RESOLUTION));
        }
        BinaryMask inside = CONTOURS.fill(corners, n);
        int[] squared = CONTOURS.squaredHalfDistances(corners, n, BAND_SQUARED_HALVES);
        double[] distances = new double[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                double distance = StrictMath.sqrt(squared[y * n + x]) / 2;
                distances[y * n + x] = inside.get(x, y) ? -distance : distance;
            }
        }
        return new Result.Ok<>(new SignedDistanceField(n, distances));
    }

    public int width() {
        return size;
    }

    public int height() {
        return size;
    }

    /**
     * The signed distance at pixel {@code (x, y)}, without allocating.
     *
     * @throws IndexOutOfBoundsException when {@code x} or {@code y} is outside the raster
     */
    public double distance(int x, int y) {
        return distances[Objects.checkIndex(y, size) * size + Objects.checkIndex(x, size)];
    }

    /** A copy of the samples, row major, index {@code y · width + x}. */
    public double[] distances() {
        return distances.clone();
    }

    /** The mask of the negative samples: exactly the contour's fill at this size. */
    public BinaryMask mask() {
        long[] words = new long[(size * size + 63) >>> 6];
        for (int i = 0; i < distances.length; i++) {
            if (distances[i] < 0) {
                words[i >>> 6] |= 1L << i;
            }
        }
        return new BinaryMask(size, size, words);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SignedDistanceField field && size == field.size
                && Arrays.equals(distances, field.distances);
    }

    @Override
    public int hashCode() {
        return 31 * size + Arrays.hashCode(distances);
    }

    @Override
    public String toString() {
        return "SignedDistanceField[" + size + "x" + size + "]";
    }
}
