package monada.neuron.evaluation.spectral;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.visual.Dft2d;
import monada.neuron.visual.Haar2d;
import monada.neuron.visual.ImageChannel;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.Inverse;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.RgbaSpectrum;
import monada.neuron.visual.RgbaWaveletPyramid;
import monada.neuron.visual.Result;
import monada.neuron.visual.Spectrum2D;
import monada.neuron.visual.SrgbCodec;
import monada.neuron.visual.Subband;
import monada.neuron.visual.WaveletPyramid2D;

/**
 * The multiscale 2D Haar wavelet evaluation of issue #149 on the RGB fixtures of {@code visual-fixtures/1}: hypothesis
 * H-S2 of contract {@code visual-geometry/1} (Haar2D inverts exactly, preserves energy and matches the subband gold),
 * and, as diagnostics, a comparison with the DFT2D baseline of issue #148 and the raw plane under identical
 * dimensions: lossy reconstruction at the {@code K} real budget of Section 9.2, error locality, sparsity and channel
 * independence.
 *
 * <p><b>Splits.</b> The H-S2 checks are lossless: round trip, energy and subband gold select nothing and score no
 * fitted parameter, so Section 8.10 runs them on every split. The lossy comparison is not lossless; {@link #lossy}
 * refuses a test split image, so the single use test split stays unscored until #151 (Section 11.2). A caller passes
 * the fixtures; this class never loads the corpus.
 *
 * <p><b>Independence.</b> The subband gold is written from the contract text (Section 8.9) and shares no code with
 * {@link Haar2d}: impulse coefficients come from the pair rule {@code d = (x0 - x1) / √2} read as a sign per level
 * from the bits of the impulse position, and flat planes from the block sum. The coefficients are read through the
 * public {@link WaveletPyramid2D#coefficient} and {@link WaveletPyramid2D#subband} accessors, never the layout.
 *
 * <p><b>Depth.</b> Every fixture is square with {@code N} a power of two and uses the full depth {@code log2 N}
 * ({@code 5} at 32, {@code 6} at 64), so the final {@code LL} is one coefficient, the plane's sum over {@code N}.
 */
public final class WaveletEvaluation {

    /** Contract Section 9.2, Haar2D exact values (impulse, step, checkerboard): absolute {@code 1e-12}. */
    static final double EXACT = 1e-12;

    /** Contract Section 9.2, round trip: {@code 1e-9 · max(1, max |f|)} before clamping. */
    static final double ROUND_TRIP_FACTOR = 1e-9;

    /** Contract Section 9.2, Haar2D energy: relative, or absolute when the plane's energy is {@code 0}. */
    static final double ENERGY_TOLERANCE = 1e-9;

    /** The share of a plane's energy the sparsity measure asks for. A diagnostic of this issue, not a contract row. */
    static final double ENERGY_SHARE = 0.999;

    private static final ImageChannel[] CHANNELS = ImageChannel.values();

    private final Dft2d dft = new Dft2d();
    private final SpectralEvaluation spectral = new SpectralEvaluation();

    /**
     * The H-S2 measurements of one image, over its four planes.
     *
     * @param worstEnergy largest energy error, relative to the plane's energy, absolute when it is {@code 0}
     * @param worstRoundTrip largest round trip error before clamping over the tolerance, bounded from above by
     *                       {@code (max |clamped - f| + overshoot) / (1e-9 · max(1, max |f|))}; at most {@code 1} holds
     * @param bytesIdentical the four inverse planes, re encoded to 8 bit, give the fixture bytes
     * @param goldPlanes planes with subband gold (Section 8.9 and the flat planes it implies); {@code 0} for none
     * @param worstGold largest absolute error of a gold coefficient over {@code 1e-12}; at most {@code 1} holds
     * @param firstDetailHolds every "first non zero" clause of the gold holds (a coefficient above {@code 1e-12} in
     *                         the named subband and level); {@code true} for an id without one
     * @param channelsIndependent the per image decomposition equals the four per plane decompositions bit for bit
     */
    public record Lossless(double worstEnergy, double worstRoundTrip, boolean bytesIdentical, int goldPlanes,
                           double worstGold, boolean firstDetailHolds, boolean channelsIndependent) {

        /** H-S2 holds for this image. */
        public boolean holds() {
            return worstEnergy <= ENERGY_TOLERANCE
                    && worstRoundTrip <= 1
                    && bytesIdentical
                    && worstGold <= 1
                    && firstDetailHolds
                    && channelsIndependent;
        }
    }

    /**
     * The Haar2D and DFT2D reconstructions of the {@code R}, {@code G} and {@code B} planes at one budget of
     * {@code K = W · H / 8} reals per plane (Section 9.2), scored on the re encoded 8 bit sRGB bytes against the
     * fixture (Section 9.1); alpha kept by identity. The raw plane is the lossless control: {@code 100 dB}, no pixel
     * changed, {@code 3 · W · H} reals.
     *
     * @param haarChangedPixels share of pixels whose re encoded {@code R}, {@code G} or {@code B} byte differs after the
     *                          Haar truncation: how far the error spreads
     * @param dftChangedPixels the same after the DFT truncation
     * @param haarKept coefficients kept by the Haar truncation over the three planes, at most {@code 3 · K}
     * @param dftKeptReals reals kept by the DFT truncation over the three planes, at most {@code 3 · K}
     * @param haarRealsForShare Haar coefficients needed for {@link #ENERGY_SHARE} of each plane's energy, summed
     * @param dftRealsForShare the fewest DFT reals needed for the same share, kept conjugate symmetric (a conjugate
     *                         pair costs {@code 2}, a self conjugate bin {@code 1}), summed
     */
    public record Lossy(double haarPsnr, double haarRmse, double haarChangedPixels, double dftPsnr, double dftRmse,
                        double dftChangedPixels, int haarKept, int dftKeptReals, int haarRealsForShare,
                        int dftRealsForShare) {
    }

    /**
     * One evaluated image, with the wall clock of the no transform baseline (copying the four planes out), of the
     * Haar2D forward and inverse of the four planes, and of the DFT2D forward and inverse of the same planes.
     *
     * @param pyramidDigest SHA-256 over the bits of the four pyramids, in channel order
     */
    public record Evaluated(SpectralEvaluation.ImageCase imageCase, Lossless lossless, String pyramidDigest,
                            long copyNanos, long haarForwardNanos, long haarInverseNanos, long dftForwardNanos,
                            long dftInverseNanos) {
    }

    /** The RGB fixtures among {@code fixtures}, in the given order. */
    public List<SpectralEvaluation.ImageCase> cases(List<LoadedFixture> fixtures) {
        return spectral.cases(fixtures);
    }

    /** Evaluates H-S2 on every case, in order, on this thread. */
    public List<Evaluated> evaluate(List<SpectralEvaluation.ImageCase> cases) {
        List<Evaluated> evaluated = new ArrayList<>(cases.size());
        for (SpectralEvaluation.ImageCase imageCase : cases) {
            evaluated.add(evaluate(imageCase));
        }
        return evaluated;
    }

    /**
     * Truncates and reconstructs one train or validation image with both transforms at the same budget.
     *
     * @throws IllegalArgumentException for a test split image: the test split is scored once, by #151
     */
    public Lossy lossy(SpectralEvaluation.ImageCase imageCase) {
        if (imageCase.split() == FixtureSplit.TEST) {
            throw new IllegalArgumentException("the test split is single use and scored by #151 only: "
                    + imageCase.label());
        }
        byte[] bytes = imageCase.fixture().pixels();
        int n = imageCase.size();
        int k = n * n / 8;
        RgbaImage image = ok(SrgbCodec.decode(bytes, n, n));
        Haar2d haar = new Haar2d(depth(n));
        RgbaWaveletPyramid pyramids = ok(haar.forward(image));
        RgbaSpectrum spectra = ok(dft.forward(image));
        WaveletPyramid2D[] pyramid = {pyramids.r(), pyramids.g(), pyramids.b()};
        Spectrum2D[] spectrum = {spectra.r(), spectra.g(), spectra.b()};

        ImagePlane[] haarPlanes = new ImagePlane[3];
        ImagePlane[] dftPlanes = new ImagePlane[3];
        int haarKept = 0;
        int dftKept = 0;
        int haarShare = 0;
        int dftShare = 0;
        for (int c = 0; c < 3; c++) {
            double[] kept = truncation(pyramid[c].coefficients(), k);
            haarKept += Math.min(k, kept.length);
            haarPlanes[c] = ok(haar.inverse(ok(WaveletPyramid2D.of(n, n, pyramid[c].levels(), kept,
                    pyramid[c].sourceColorSpace(), pyramid[c].sourceChannel())))).plane();
            boolean[] keep = spectral.truncation(spectrum[c], k);
            dftKept += keptReals(spectrum[c], keep);
            dftPlanes[c] = ok(dft.inverse(keepOnly(spectrum[c], keep))).plane();
            haarShare += realsForShare(pyramid[c].coefficients());
            dftShare += realsForShare(spectrum[c]);
        }
        double[] haarScore = score(bytes, haarPlanes, image.alpha());
        double[] dftScore = score(bytes, dftPlanes, image.alpha());
        return new Lossy(haarScore[0], haarScore[1], haarScore[2], dftScore[0], dftScore[1], dftScore[2], haarKept,
                dftKept, haarShare, dftShare);
    }

    private Evaluated evaluate(SpectralEvaluation.ImageCase imageCase) {
        byte[] bytes = imageCase.fixture().pixels();
        int n = imageCase.size();
        RgbaImage image = ok(SrgbCodec.decode(bytes, n, n));
        ImagePlane[] planes = {image.r(), image.g(), image.b(), image.alpha()};
        Haar2d haar = new Haar2d(depth(n));

        long start = System.nanoTime();
        long sink = 0;
        for (ImagePlane plane : planes) {
            sink += plane.samples().length;
        }
        long copyNanos = System.nanoTime() - start;
        start = System.nanoTime();
        RgbaWaveletPyramid rgba = ok(haar.forward(image));
        long haarForwardNanos = System.nanoTime() - start;
        WaveletPyramid2D[] pyramids = {rgba.r(), rgba.g(), rgba.b(), rgba.alpha()};
        start = System.nanoTime();
        Inverse[] inverses = new Inverse[4];
        for (int c = 0; c < 4; c++) {
            inverses[c] = ok(haar.inverse(pyramids[c]));
        }
        long haarInverseNanos = System.nanoTime() - start;
        start = System.nanoTime();
        RgbaSpectrum spectra = ok(dft.forward(image));
        long dftForwardNanos = System.nanoTime() - start;
        start = System.nanoTime();
        for (Spectrum2D spectrum : new Spectrum2D[] {spectra.r(), spectra.g(), spectra.b(), spectra.alpha()}) {
            sink += ok(dft.inverse(spectrum)).plane().width();
        }
        long dftInverseNanos = System.nanoTime() - start;
        if (sink != 4L * n * n + 4L * n) {
            throw new IllegalStateException("a plane lost samples");
        }

        double worstEnergy = 0;
        double worstRoundTrip = 0;
        int goldPlanes = 0;
        double worstGold = 0;
        boolean firstDetail = true;
        boolean independent = true;
        for (int c = 0; c < 4; c++) {
            ImagePlane plane = planes[c];
            WaveletPyramid2D pyramid = pyramids[c];
            independent &= pyramid.equals(ok(haar.forward(plane, CHANNELS[c])));
            worstEnergy = Math.max(worstEnergy, energyError(plane, pyramid));
            double roundTripTolerance = ROUND_TRIP_FACTOR * Math.max(1, maxAbs(plane));
            double clampedError = 0;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    clampedError = Math.max(clampedError,
                            Math.abs(inverses[c].plane().sample(x, y) - plane.sample(x, y)));
                }
            }
            worstRoundTrip = Math.max(worstRoundTrip, (clampedError + inverses[c].maxOvershoot()) / roundTripTolerance);

            Gold gold = gold(imageCase.id(), CHANNELS[c], n);
            if (gold != null) {
                goldPlanes++;
                worstGold = Math.max(worstGold, gold.error(pyramid) / EXACT);
                firstDetail &= gold.firstDetailHolds(pyramid);
            }
        }
        RgbaImage back = ok(RgbaImage.of(inverses[0].plane(), inverses[1].plane(), inverses[2].plane(),
                inverses[3].plane()));
        boolean bytesIdentical = Arrays.equals(bytes, SrgbCodec.encode(back));
        Lossless lossless = new Lossless(worstEnergy, worstRoundTrip, bytesIdentical, goldPlanes, worstGold,
                firstDetail, independent);
        return new Evaluated(imageCase, lossless, digest(pyramids), copyNanos, haarForwardNanos, haarInverseNanos,
                dftForwardNanos, dftInverseNanos);
    }

    /** The full depth of a fixture of side {@code n}: {@code log2 n}. */
    int depth(int n) {
        return Integer.numberOfTrailingZeros(n);
    }

    private double energyError(ImagePlane plane, WaveletPyramid2D pyramid) {
        double samples = 0;
        for (double f : plane.samples()) {
            samples += f * f;
        }
        double error = Math.abs(samples - pyramid.energy());
        return samples == 0 ? error : error / samples;
    }

    /**
     * Section 8.9's subband gold for one plane, or {@code null} when the plane has none.
     *
     * <p>Impulse ids carry every coefficient of their color planes. Flat planes (the flat, channel probe and constant
     * degenerate ids, and the opaque alpha of every formula id with {@code A = 1}) carry every coefficient by
     * linearity: zero detail and {@code LL = v · N}. Step and checkerboard ids carry their zero levels and their first
     * non zero subband.
     */
    Gold gold(String id, ImageChannel channel, int n) {
        int levels = depth(n);
        if (channel == ImageChannel.A) {
            Double alpha = alpha(id);
            return alpha == null ? null : flat(n, alpha);
        }
        Double value = flatColor(id, channel);
        if (value != null) {
            return flat(n, value);
        }
        return switch (id) {
            case "c-imp-01" -> impulses(n, new int[][] {{n / 2, n / 2}});
            case "c-imp-02" -> impulses(n, new int[][] {{0, 0}});
            case "c-imp-03" -> impulses(n, new int[][] {{n / 4, n / 4}, {3 * n / 4, 3 * n / 4}});
            case "c-step-01" -> structure(levels, levels - 1, null, 0, Double.NaN);
            // The boundary 20 (or 10) is a multiple of 4 (or 2) but not of 8 (or 4).
            case "c-step-02" -> structure(levels, n == 64 ? 2 : 1, Subband.HL, n == 64 ? 3 : 2, Double.NaN);
            case "c-step-03" -> structure(levels, levels - 2, Subband.LH, levels - 1, Double.NaN);
            case "c-chk-01" -> checkerboard(n, 1);
            case "c-chk-02" -> checkerboard(n, 2);
            case "c-chk-03" -> checkerboard(n, 4);
            case "c-chk-04" -> checkerboard(n, 8);
            default -> null;
        };
    }

    /** The alpha of an id whose alpha plane is constant by its Section 8.7 formula, or {@code null}. */
    private Double alpha(String id) {
        return switch (id) {
            case "c-chan-04", "c-deg-01", "c-deg-02" -> 0.0;
            case "c-chan-05", "c-chan-06" -> 128 / 255.0;
            case "c-deg-03" -> 1 / 255.0;
            case "c-flat-01", "c-flat-02", "c-flat-03", "c-flat-04", "c-grad-01", "c-grad-02", "c-grad-03",
                 "c-grad-04", "c-grad-05", "c-tone-01", "c-tone-02", "c-tone-03", "c-tone-04", "c-tone-05", "c-tone-06",
                 "c-tone-07", "c-tone-08", "c-imp-01", "c-imp-02", "c-imp-03", "c-chk-01", "c-chk-02", "c-chk-03",
                 "c-chk-04", "c-step-01", "c-step-02", "c-step-03", "c-step-04", "c-chan-01", "c-chan-02", "c-chan-03",
                 "c-deg-04" -> 1.0;
            // Ramp, noise, composited alpha and any id not listed: no gold, never a guessed constant.
            default -> null;
        };
    }

    /** The value of a color plane that is constant by its Section 8.7 formula, or {@code null}. */
    private Double flatColor(String id, ImageChannel channel) {
        boolean red = channel == ImageChannel.R;
        return switch (id) {
            case "c-flat-01", "c-deg-01" -> 0.0;
            case "c-flat-02", "c-deg-02", "c-deg-03" -> 1.0;
            case "c-flat-03", "c-chan-06" -> 128 / 255.0;
            case "c-flat-04", "c-chan-04", "c-chan-05", "c-grad-06" -> red ? 1.0 : 0.0;
            case "c-chan-01" -> red ? 10 / 255.0 : 0.0;
            case "c-chan-02" -> channel == ImageChannel.G ? 1.0 : 0.0;
            case "c-chan-03" -> channel == ImageChannel.B ? 1.0 : 0.0;
            default -> null;
        };
    }

    /** Expected coefficients and an optional first non zero clause. */
    interface Gold {

        /** The largest absolute difference from the gold. */
        double error(WaveletPyramid2D pyramid);

        /** The first non zero clause holds; {@code true} when there is none. */
        boolean firstDetailHolds(WaveletPyramid2D pyramid);
    }

    /**
     * Every coefficient given: {@code values[level][band]} is a row major subband ({@code band} in
     * {@link Subband#values()} order; {@code LL} only at the last level).
     */
    private record Exact(double[][][] values) implements Gold {

        @Override
        public double error(WaveletPyramid2D pyramid) {
            double worst = 0;
            for (int level = 1; level < values.length; level++) {
                for (Subband band : Subband.values()) {
                    double[] expected = values[level][band.ordinal()];
                    if (expected == null) {
                        continue;
                    }
                    double[] actual = pyramid.subband(band, level);
                    for (int i = 0; i < expected.length; i++) {
                        worst = Math.max(worst, Math.abs(actual[i] - expected[i]));
                    }
                }
            }
            return worst;
        }

        @Override
        public boolean firstDetailHolds(WaveletPyramid2D pyramid) {
            return true;
        }
    }

    /**
     * Zero detail at levels {@code 1} to {@code zeroThrough}; a coefficient above {@code 1e-12} in {@code first} at
     * {@code firstLevel} when {@code first} is not null; the final {@code LL} equal to {@code ll} unless it is NaN.
     * A checkerboard also lists its one active level in {@code skip}, which is excluded from the zero levels.
     */
    private record Structure(int levels, int zeroThrough, int skip, Subband first, int firstLevel, double ll)
            implements Gold {

        @Override
        public double error(WaveletPyramid2D pyramid) {
            double worst = 0;
            for (int level = 1; level <= zeroThrough; level++) {
                if (level == skip) {
                    continue;
                }
                for (Subband band : new Subband[] {Subband.LH, Subband.HL, Subband.HH}) {
                    for (double value : pyramid.subband(band, level)) {
                        worst = Math.max(worst, Math.abs(value));
                    }
                }
            }
            if (!Double.isNaN(ll)) {
                worst = Math.max(worst, Math.abs(pyramid.coefficient(Subband.LL, levels, 0, 0) - ll));
            }
            return worst;
        }

        @Override
        public boolean firstDetailHolds(WaveletPyramid2D pyramid) {
            if (first == null) {
                return true;
            }
            for (double value : pyramid.subband(first, firstLevel)) {
                if (Math.abs(value) > EXACT) {
                    return true;
                }
            }
            return false;
        }
    }

    private Gold structure(int levels, int zeroThrough, Subband first, int firstLevel, double ll) {
        return new Structure(levels, zeroThrough, 0, first, firstLevel, ll);
    }

    /** Detail energy only at level {@code log2 c + 1}, in {@code HH}; the final {@code LL} is {@code Σ f / N}. */
    private Gold checkerboard(int n, int cell) {
        int levels = depth(n);
        int active = depth(cell) + 1;
        return new Structure(levels, levels, active, Subband.HH, active, n / 2.0);
    }

    /** A constant plane {@code v}: zero detail, {@code LL = v · N} (the block sum {@code v · N²} over {@code N}). */
    private Gold flat(int n, double v) {
        int levels = depth(n);
        double[][][] values = zeros(n, levels);
        values[levels][Subband.LL.ordinal()][0] = v * n;
        return new Exact(values);
    }

    /**
     * Unit impulses at {@code positions}, summed by linearity. At level {@code j} each impulse at {@code (px, py)}
     * gives {@code ±2^-j} at {@code (px >> j, py >> j)} in {@code LH}, {@code HL} and {@code HH}: the sign along an
     * axis is {@code +} when the impulse lies in the even (left or top) half of its block, that is when bit
     * {@code j - 1} of its coordinate is {@code 0}, and {@code HH} takes the product. The final {@code LL} is
     * {@code 2^-levels}.
     */
    private Gold impulses(int n, int[][] positions) {
        int levels = depth(n);
        double[][][] values = zeros(n, levels);
        for (int[] position : positions) {
            int px = position[0];
            int py = position[1];
            for (int level = 1; level <= levels; level++) {
                int width = n >> level;
                int index = (py >> level) * width + (px >> level);
                double magnitude = Math.scalb(1.0, -level);
                double sx = ((px >> (level - 1)) & 1) == 0 ? 1 : -1;
                double sy = ((py >> (level - 1)) & 1) == 0 ? 1 : -1;
                values[level][Subband.HL.ordinal()][index] += sx * magnitude;
                values[level][Subband.LH.ordinal()][index] += sy * magnitude;
                values[level][Subband.HH.ordinal()][index] += sx * sy * magnitude;
                if (level == levels) {
                    values[level][Subband.LL.ordinal()][index] += magnitude;
                }
            }
        }
        return new Exact(values);
    }

    private double[][][] zeros(int n, int levels) {
        double[][][] values = new double[levels + 1][Subband.values().length][];
        for (int level = 1; level <= levels; level++) {
            int count = (n >> level) * (n >> level);
            for (Subband band : Subband.values()) {
                if (band != Subband.LL || level == levels) {
                    values[level][band.ordinal()] = new double[count];
                }
            }
        }
        return values;
    }

    /**
     * Section 9.2's lossy rule for Haar: keep the {@code k} coefficients of largest magnitude, ties by layout index
     * ascending, zero the rest. Returns the kept coefficients in the same layout.
     */
    double[] truncation(double[] coefficients, int k) {
        Integer[] order = new Integer[coefficients.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> {
            int byMagnitude = Double.compare(Math.abs(coefficients[b]), Math.abs(coefficients[a]));
            return byMagnitude != 0 ? byMagnitude : Integer.compare(a, b);
        });
        double[] kept = new double[coefficients.length];
        for (int i = 0; i < Math.min(k, order.length); i++) {
            kept[order[i]] = coefficients[order[i]];
        }
        return kept;
    }

    /** The reals a DFT truncation keeps: each kept stored bin counts {@code 2}, or {@code 1} when self conjugate. */
    private int keptReals(Spectrum2D spectrum, boolean[] keep) {
        int w = spectrum.width();
        int h = spectrum.height();
        int reals = 0;
        for (int i = 0; i < keep.length; i++) {
            if (keep[i] && i <= mirror(i, w, h)) {
                reals += spectrum.isSelfConjugate(i % w, i / w) ? 1 : 2;
            }
        }
        return reals;
    }

    private Spectrum2D keepOnly(Spectrum2D spectrum, boolean[] keep) {
        double[] re = spectrum.re();
        double[] im = spectrum.im();
        for (int i = 0; i < keep.length; i++) {
            if (!keep[i]) {
                re[i] = 0;
                im[i] = 0;
            }
        }
        return ok(Spectrum2D.of(spectrum.width(), spectrum.height(), re, im, spectrum.sourceColorSpace(),
                spectrum.sourceChannel()));
    }

    /** Haar coefficients, largest square first, needed to reach {@link #ENERGY_SHARE} of the energy. */
    int realsForShare(double[] coefficients) {
        double[] squares = new double[coefficients.length];
        double total = 0;
        for (int i = 0; i < squares.length; i++) {
            squares[i] = coefficients[i] * coefficients[i];
            total += squares[i];
        }
        Arrays.sort(squares);
        double sum = 0;
        int count = 0;
        for (int i = squares.length - 1; i >= 0 && sum < ENERGY_SHARE * total; i--) {
            sum += squares[i];
            count++;
        }
        return count;
    }

    /**
     * The fewest DFT reals whose bins hold {@link #ENERGY_SHARE} of the energy, kept conjugate symmetric: a conjugate
     * pair costs {@code 2} reals and holds {@code 2 |F|²}, a self conjugate bin costs {@code 1} and holds {@code |F|²}.
     *
     * <p>The two costs differ, so ranking every bin by energy is not minimal. For a fixed number {@code s} of self
     * conjugate bins (at most four), the most energy comes from the {@code s} largest of them, and the fewest pairs
     * that reach the target are the largest pairs taken in order; the result is the smallest {@code s + 2 · pairs}
     * over every {@code s}. Exact, not greedy.
     */
    int realsForShare(Spectrum2D spectrum) {
        int w = spectrum.width();
        int h = spectrum.height();
        List<Double> selfPowers = new ArrayList<>();
        List<Double> pairPowers = new ArrayList<>();
        double total = 0;
        for (int i = 0; i < w * h; i++) {
            double magnitude = spectrum.magnitude(i % w, i / w);
            double power = magnitude * magnitude;
            total += power;
            if (i <= mirror(i, w, h)) {
                if (spectrum.isSelfConjugate(i % w, i / w)) {
                    selfPowers.add(power);
                } else {
                    pairPowers.add(2 * power);
                }
            }
        }
        selfPowers.sort((a, b) -> Double.compare(b, a));
        pairPowers.sort((a, b) -> Double.compare(b, a));
        return fewestReals(selfPowers, pairPowers, ENERGY_SHARE * total);
    }

    /**
     * The smallest {@code s + 2 · p} such that the {@code s} first {@code selfPowers} and the {@code p} first
     * {@code pairPowers}, both sorted descending, sum to at least {@code target}; {@code 0} when the target is
     * {@code 0} or below.
     */
    int fewestReals(List<Double> selfPowers, List<Double> pairPowers, double target) {
        int best = Integer.MAX_VALUE;
        double selfSum = 0;
        for (int s = 0; s <= selfPowers.size(); s++) {
            if (s > 0) {
                selfSum += selfPowers.get(s - 1);
            }
            double sum = selfSum;
            int pairs = 0;
            while (sum < target && pairs < pairPowers.size()) {
                sum += pairPowers.get(pairs);
                pairs++;
            }
            if (sum >= target) {
                best = Math.min(best, s + 2 * pairs);
            }
        }
        // Rounding can leave the full sum a hair under the target; every real is then needed.
        return best == Integer.MAX_VALUE ? selfPowers.size() + 2 * pairPowers.size() : best;
    }

    private int mirror(int index, int w, int h) {
        int u = index % w;
        int v = index / w;
        return ((h - v) % h) * w + (w - u) % w;
    }

    /**
     * {PSNR, RMSE, changed pixel share} over R, G, B of the re encoded reconstruction against the fixture bytes
     * (Section 9.1).
     */
    private double[] score(byte[] bytes, ImagePlane[] color, ImagePlane alpha) {
        byte[] encoded = SrgbCodec.encode(ok(RgbaImage.of(color[0], color[1], color[2], alpha)));
        double sum = 0;
        int count = 0;
        int changed = 0;
        for (int i = 0; i < bytes.length; i += 4) {
            boolean differs = false;
            for (int c = 0; c < 3; c++) {
                double difference = (bytes[i + c] & 0xff) - (encoded[i + c] & 0xff);
                sum += difference * difference;
                count++;
                differs |= difference != 0;
            }
            changed += differs ? 1 : 0;
        }
        double mse = sum / count;
        double psnr = mse == 0 ? SpectralEvaluation.LOSSLESS_PSNR : 10 * StrictMath.log10(255.0 * 255.0 / mse);
        return new double[] {psnr, StrictMath.sqrt(mse), (double) changed / (bytes.length / 4)};
    }

    private String digest(WaveletPyramid2D[] pyramids) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (WaveletPyramid2D pyramid : pyramids) {
                sha.update(pyramid.sourceChannel().name().getBytes(StandardCharsets.UTF_8));
                sha.update((byte) pyramid.levels());
                for (double value : pyramid.coefficients()) {
                    long bits = Double.doubleToLongBits(value);
                    for (int shift = 56; shift >= 0; shift -= 8) {
                        sha.update((byte) (bits >>> shift));
                    }
                }
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }

    private double maxAbs(ImagePlane plane) {
        double max = 0;
        for (double sample : plane.samples()) {
            max = Math.max(max, Math.abs(sample));
        }
        return max;
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected ->
                    throw new IllegalStateException("a fixture of the corpus was rejected: " + rejected);
        };
    }
}
