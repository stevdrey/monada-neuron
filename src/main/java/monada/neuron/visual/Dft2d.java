package monada.neuron.visual;

/**
 * The scalar reference 2D discrete Fourier transform of contract {@code visual-geometry/1} Section 6.1 (issue #148):
 * forward and inverse, separable, deterministic, single threaded and bounded to 64x64.
 *
 * <p><b>Convention.</b> Forward {@code F[u, v] = Σ_x Σ_y f[x, y] · exp(-2πi (u x / W + v y / H))}, negative exponent,
 * no normalization; inverse {@code f[x, y] = (1 / (W · H)) Σ_u Σ_v F[u, v] · exp(+2πi (u x / W + v y / H))}. So
 * {@code F[0, 0]} is the sum of the samples, Parseval reads {@code Σ |f|² = (1 / (W H)) Σ |F|²}, and a whole pixel
 * cyclic shift multiplies each bin by a unit phase and leaves every magnitude unchanged. The spatial origin is sample
 * {@code (0, 0)}, top left, with no centering shift; bin {@code (0, 0)} (DC) is first and nothing is reordered. No
 * window is applied (rectangular): the transform treats the plane as one period of a periodic image, so an edge that
 * does not wrap leaks into neighbouring bins, and that leakage is part of the result, not corrected.
 *
 * <p><b>Arithmetic.</b> Rows first, then columns. Trigonometric values are {@code StrictMath.cos} and
 * {@code StrictMath.sin} of {@code 2π · m / W} (or {@code H}), read from a table of {@code W} (or {@code H}) entries
 * built per call; the residue {@code m = (u · x) mod W} is advanced in exact integer arithmetic, so every term uses the
 * value the formula names. Sums run in {@code double} in ascending {@code x}, then ascending {@code y}; the inverse
 * runs in the same order with the conjugate kernel and divides once by {@code W · H} per output at the end.
 * {@code -0.0} results are stored as {@code +0.0}. Same input, bit identical output, on every platform.
 *
 * <p><b>Cost.</b> {@code W · H · (W + H)} complex multiply adds per plane (about 0.5 M at 64x64), against
 * {@code W² · H²} for a direct double sum. Retained storage is the output, {@code 2 · W · H} doubles forward and
 * {@code W · H} inverse; working memory is the trigonometric tables (one cosine and one sine table per axis, shared
 * when {@code W = H}) and two column buffers in both directions, plus one {@code 2 · W · H} intermediate complex plane
 * inverse. Nothing is cached between calls, no FFT is used, and rectangular and non power of two sizes take the same
 * path.
 *
 * <p><b>Input.</b> The plane's stored values, in whatever color space they are: the transform never linearizes or
 * encodes, and the spectrum records the color space and channel it was computed on. A spectrum is a description of how
 * samples vary across the raster in cycles per image width and height; it is never a frequency of light, never an
 * object label and never a {@code Signal}.
 *
 * <p>The class is stateless and immutable, so one instance may be shared between threads; each call is single
 * threaded and allocates its own buffers.
 */
public final class Dft2d {

    private static final double TWO_PI = 2 * Math.PI;

    /**
     * Transforms one named plane.
     *
     * @param plane the samples, in any color space
     * @param channel the named plane they are, recorded in the spectrum
     * @return {@link Result.Ok} with the full spectrum, or {@link VisualRejectionReason#COLOR_SPACE_MISMATCH} for an
     *         {@link ImageChannel#A} plane that is not {@link ColorSpace#LINEAR} (alpha is linear by definition)
     * @throws IllegalArgumentException for a null argument
     */
    public Result<Spectrum2D> forward(ImagePlane plane, ImageChannel channel) {
        if (plane == null || channel == null) {
            throw new IllegalArgumentException("plane and channel must not be null");
        }
        if (channel == ImageChannel.A && plane.colorSpace() != ColorSpace.LINEAR) {
            return new Result.Rejected<>(new VisualRejection(VisualRejectionReason.COLOR_SPACE_MISMATCH));
        }
        return new Result.Ok<>(transform(plane, channel));
    }

    /**
     * Transforms each named plane of an image on its own.
     *
     * @return {@link Result.Ok} with the four spectra; an image is valid by construction, so no rejection occurs
     * @throws IllegalArgumentException for a null image
     */
    public Result<RgbaSpectrum> forward(RgbaImage image) {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }
        return new Result.Ok<>(new RgbaSpectrum(transform(image.r(), ImageChannel.R),
                transform(image.g(), ImageChannel.G), transform(image.b(), ImageChannel.B),
                transform(image.alpha(), ImageChannel.A)));
    }

    /**
     * Reconstructs the plane a spectrum describes, in the spectrum's source color space.
     *
     * <p>The real part of each output is checked against {@code [0, 1]} and the imaginary part is recorded, then the
     * imaginary part is dropped and the value clamped (see {@link Inverse}). The coefficient bound of
     * {@link Spectrum2D} keeps every sum far from overflow, so the result is always complete.
     *
     * @return {@link Result.Ok} with the clamped plane and the two diagnostics; every valid spectrum is invertible, so
     *         no rejection occurs
     * @throws IllegalArgumentException for a null spectrum
     */
    public Result<Inverse> inverse(Spectrum2D spectrum) {
        if (spectrum == null) {
            throw new IllegalArgumentException("spectrum must not be null");
        }
        int w = spectrum.width();
        int h = spectrum.height();
        double[] cosW = cosines(w);
        double[] sinW = sines(w);
        double[] cosH = h == w ? cosW : cosines(h);
        double[] sinH = h == w ? sinW : sines(h);
        double[] inRe = spectrum.reStorage();
        double[] inIm = spectrum.imStorage();

        // Rows: along u for each row v, conjugate kernel (a + ib)(c + is).
        double[] re = new double[w * h];
        double[] im = new double[w * h];
        for (int v = 0; v < h; v++) {
            int row = v * w;
            for (int x = 0; x < w; x++) {
                double sumRe = 0;
                double sumIm = 0;
                int m = 0;
                for (int u = 0; u < w; u++) {
                    double a = inRe[row + u];
                    double b = inIm[row + u];
                    double c = cosW[m];
                    double s = sinW[m];
                    sumRe += a * c - b * s;
                    sumIm += a * s + b * c;
                    m += x;
                    if (m >= w) {
                        m -= w;
                    }
                }
                re[row + x] = sumRe;
                im[row + x] = sumIm;
            }
        }

        // Columns: along v for each column x, then one division by W · H per output.
        double scale = (double) w * h;
        double[] samples = new double[w * h];
        double[] columnRe = new double[h];
        double[] columnIm = new double[h];
        double overshoot = 0;
        double imaginary = 0;
        for (int x = 0; x < w; x++) {
            for (int v = 0; v < h; v++) {
                columnRe[v] = re[v * w + x];
                columnIm[v] = im[v * w + x];
            }
            for (int y = 0; y < h; y++) {
                double sumRe = 0;
                double sumIm = 0;
                int m = 0;
                for (int v = 0; v < h; v++) {
                    double a = columnRe[v];
                    double b = columnIm[v];
                    double c = cosH[m];
                    double s = sinH[m];
                    sumRe += a * c - b * s;
                    sumIm += a * s + b * c;
                    m += y;
                    if (m >= h) {
                        m -= h;
                    }
                }
                double value = sumRe / scale;
                imaginary = Math.max(imaginary, Math.abs(sumIm / scale));
                if (value < 0) {
                    overshoot = Math.max(overshoot, -value);
                    value = 0;
                } else if (value > 1) {
                    overshoot = Math.max(overshoot, value - 1);
                    value = 1;
                }
                samples[y * w + x] = value + 0.0;
            }
        }
        ImagePlane plane = new ImagePlane(w, h, samples, spectrum.sourceColorSpace());
        return new Result.Ok<>(new Inverse(plane, overshoot, imaginary));
    }

    private Spectrum2D transform(ImagePlane plane, ImageChannel channel) {
        int w = plane.width();
        int h = plane.height();
        double[] f = plane.storage();
        double[] cosW = cosines(w);
        double[] sinW = sines(w);
        double[] cosH = h == w ? cosW : cosines(h);
        double[] sinH = h == w ? sinW : sines(h);

        // Rows: along x for each row y. The input is real, so each term is f · (c - is).
        double[] re = new double[w * h];
        double[] im = new double[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int u = 0; u < w; u++) {
                double sumRe = 0;
                double sumIm = 0;
                int m = 0;
                for (int x = 0; x < w; x++) {
                    double sample = f[row + x];
                    sumRe += sample * cosW[m];
                    sumIm -= sample * sinW[m];
                    m += u;
                    if (m >= w) {
                        m -= w;
                    }
                }
                re[row + u] = sumRe;
                im[row + u] = sumIm;
            }
        }

        // Columns: along y for each column u, in place through one column buffer, kernel (a + ib)(c - is).
        double[] columnRe = new double[h];
        double[] columnIm = new double[h];
        for (int u = 0; u < w; u++) {
            for (int y = 0; y < h; y++) {
                columnRe[y] = re[y * w + u];
                columnIm[y] = im[y * w + u];
            }
            for (int v = 0; v < h; v++) {
                double sumRe = 0;
                double sumIm = 0;
                int m = 0;
                for (int y = 0; y < h; y++) {
                    double a = columnRe[y];
                    double b = columnIm[y];
                    double c = cosH[m];
                    double s = sinH[m];
                    sumRe += a * c + b * s;
                    sumIm += b * c - a * s;
                    m += v;
                    if (m >= h) {
                        m -= h;
                    }
                }
                re[v * w + u] = sumRe + 0.0;
                im[v * w + u] = sumIm + 0.0;
            }
        }
        return new Spectrum2D(w, h, re, im, plane.colorSpace(), channel);
    }

    /** {@code StrictMath.cos(2π · m / n)} for {@code m} in {@code [0, n)}. */
    private double[] cosines(int n) {
        double[] table = new double[n];
        for (int m = 0; m < n; m++) {
            table[m] = StrictMath.cos(TWO_PI * m / n);
        }
        return table;
    }

    /** {@code StrictMath.sin(2π · m / n)} for {@code m} in {@code [0, n)}. */
    private double[] sines(int n) {
        double[] table = new double[n];
        for (int m = 0; m < n; m++) {
            table[m] = StrictMath.sin(TWO_PI * m / n);
        }
        return table;
    }
}
