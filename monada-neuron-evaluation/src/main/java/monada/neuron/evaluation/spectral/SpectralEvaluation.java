package monada.neuron.evaluation.spectral;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import monada.neuron.evaluation.visual.FixtureKind;
import monada.neuron.evaluation.visual.FixtureSplit;
import monada.neuron.evaluation.visual.LoadedFixture;
import monada.neuron.visual.Dft2d;
import monada.neuron.visual.ImageChannel;
import monada.neuron.visual.ImagePlane;
import monada.neuron.visual.Inverse;
import monada.neuron.visual.RgbaImage;
import monada.neuron.visual.RgbaSpectrum;
import monada.neuron.visual.Result;
import monada.neuron.visual.Spectrum2D;
import monada.neuron.visual.SrgbCodec;

/**
 * The 2D spatial spectrum evaluation of issue #148 on the RGB fixtures of {@code visual-fixtures/1}: hypothesis H-S1
 * of contract {@code visual-geometry/1} (DFT2D inverts exactly and matches the exact bin gold), and, as diagnostics,
 * phase preserving and phase destroyed reconstructions and the informational {@code K} real truncation of H-S3.
 *
 * <p><b>Splits.</b> The H-S1 checks are lossless: round trip, Parseval, exact bins and the reference DFT select
 * nothing and score no fitted parameter, so Section 8.10 runs them on every split. The lossy reconstructions are not
 * lossless checks; {@link #lossy} refuses a test split image, so the single use test split stays unscored until
 * #151 (Section 11.2). A caller passes the fixtures; this class never loads the corpus.
 *
 * <p><b>Independence.</b> The reference DFT, the exact bin gold of Section 8.9 and the metrics below are written from
 * the contract text and share no code with {@link Dft2d}: the reference is the direct double sum of Section 9.2, with
 * {@code θ = 2π (u x / W + v y / H)} computed per term by {@code StrictMath}, no residue table and no separable pass.
 */
public final class SpectralEvaluation {

    /** Contract Section 9.2, exact bins: {@code 1e-12 · W · H · max(1, max |f|)}, magnitude and phase. */
    static final double EXACT_FACTOR = 1e-12;

    /** Contract Section 9.2, round trip and imaginary residue: {@code 1e-9 · max(1, max |f|)}. */
    static final double ROUND_TRIP_FACTOR = 1e-9;

    /** Contract Section 9.2, Parseval: relative, or absolute when the plane's energy is {@code 0}. */
    static final double PARSEVAL_TOLERANCE = 1e-9;

    /** Contract Section 9.1: the PSNR reported for a zero MSE. */
    static final double LOSSLESS_PSNR = 100;

    /** Contract Section 9.2: the lossy spectral bar of H-S3 (informational at V4). */
    static final double PSNR_BAR = 40;

    private static final ImageChannel[] CHANNELS = ImageChannel.values();

    private static final Set<String> REFERENCE_IDS = Set.of("c-tone-01", "c-tone-02", "c-tone-03", "c-tone-04",
            "c-tone-05", "c-tone-06", "c-tone-07", "c-tone-08", "c-step-01", "c-step-02", "c-step-03", "c-step-04");

    private final Dft2d dft = new Dft2d();

    /** The reference DFT of each distinct plane, computed once: tones and steps fill R, G and B alike. */
    private final Map<ImagePlane, double[][]> references = new HashMap<>();

    /**
     * An RGB fixture and the split it came from.
     *
     * @param split must equal the fixture's manifest split, so no relabelled case can reach the single use test split
     * @throws IllegalArgumentException for a null argument or a split other than {@code fixture.row().split()}
     */
    public record ImageCase(LoadedFixture fixture, FixtureSplit split) {

        public ImageCase {
            if (fixture == null || split == null) {
                throw new IllegalArgumentException("fixture and split must not be null");
            }
            if (split != fixture.row().split()) {
                throw new IllegalArgumentException("the split " + split + " is not the manifest split "
                        + fixture.row().split() + " of " + fixture.row().id());
            }
        }

        public String label() {
            return fixture.row().id() + "@" + fixture.row().size();
        }

        String id() {
            return fixture.row().id();
        }

        int size() {
            return fixture.row().size();
        }
    }

    /**
     * The H-S1 measurements of one image, over its four planes.
     *
     * @param worstParseval largest Parseval error, relative to the plane's energy, absolute when it is {@code 0}
     * @param worstRoundTrip largest round trip error before clamping over the tolerance, bounded from above by
     *                       {@code (max |clamped - f| + overshoot) / (1e-9 · max(1, max |f|))}; at most {@code 1}
     *                       holds
     * @param worstImaginary largest imaginary residue over the same tolerance; at most {@code 1} holds
     * @param bytesIdentical the four inverse planes, re encoded to 8 bit, give the fixture bytes
     * @param goldPlanes planes with exact bin gold (Section 8.9); {@code 0} for an id without gold
     * @param worstGold largest exact bin error (magnitude or phase) over its tolerance; at most {@code 1} holds
     * @param referencePlanes planes checked against the reference DFT (tone and step ids)
     * @param worstReference largest part difference from the reference over the exact bin tolerance
     * @param dominantPairHolds for a tone id other than {@code c-tone-06}, the largest non DC bin pair of every color
     *                          plane is the gold pair; {@code true} for every other id
     */
    public record Lossless(double worstParseval, double worstRoundTrip, double worstImaginary, boolean bytesIdentical,
                           int goldPlanes, double worstGold, int referencePlanes, double worstReference,
                           boolean dominantPairHolds) {

        /** H-S1 holds for this image. */
        public boolean holds() {
            return worstParseval <= PARSEVAL_TOLERANCE
                    && worstRoundTrip <= 1
                    && worstImaginary <= 1
                    && bytesIdentical
                    && worstGold <= 1
                    && worstReference <= 1
                    && dominantPairHolds;
        }
    }

    /**
     * Reconstructions of the {@code R}, {@code G} and {@code B} planes, scored as PSNR and RMSE of the re encoded
     * 8 bit sRGB bytes against the fixture (Section 9.1, peak {@code 255}, a zero MSE reported as {@code 100 dB}).
     * Alpha is kept by identity, as in the spectral arm.
     *
     * @param fullPsnr every bin, phase kept: the lossless reconstruction
     * @param truncatedPsnr {@code K = W · H / 8} reals kept per plane by magnitude, phase kept (H-S3)
     * @param truncatedMagnitudePsnr the same bins with every phase set to {@code 0}
     * @param magnitudeOnlyPsnr every bin, every phase set to {@code 0}: the magnitude spectrum alone
     * @param keptReals the reals kept by the truncation over the three planes, at most {@code 3 · K}
     */
    public record Lossy(double fullPsnr, double fullRmse, double truncatedPsnr, double truncatedRmse,
                        double truncatedMagnitudePsnr, double truncatedMagnitudeRmse, double magnitudeOnlyPsnr,
                        double magnitudeOnlyRmse, int keptReals) {
    }

    /**
     * One evaluated image, with the wall clock of the no transform baseline (copying the four planes out) and of
     * the forward and inverse transforms of the four planes.
     *
     * @param spectrumDigest SHA-256 over the bits of the four spectra, in channel order
     */
    public record Evaluated(ImageCase imageCase, Lossless lossless, String spectrumDigest, long copyNanos,
                            long forwardNanos, long inverseNanos) {
    }

    /** The RGB fixtures among {@code fixtures}, in the given order. */
    public List<ImageCase> cases(List<LoadedFixture> fixtures) {
        List<ImageCase> cases = new ArrayList<>();
        for (LoadedFixture fixture : fixtures) {
            if (fixture.row().kind() == FixtureKind.RGB) {
                cases.add(new ImageCase(fixture, fixture.row().split()));
            }
        }
        return cases;
    }

    /** Evaluates H-S1 on every case, in order, on this thread. */
    public List<Evaluated> evaluate(List<ImageCase> cases) {
        List<Evaluated> evaluated = new ArrayList<>(cases.size());
        for (ImageCase imageCase : cases) {
            evaluated.add(evaluate(imageCase));
        }
        return evaluated;
    }

    /**
     * Reconstructs one train or validation image from its full, truncated and magnitude only spectra.
     *
     * @throws IllegalArgumentException for a test split image: the test split is scored once, by #151
     */
    public Lossy lossy(ImageCase imageCase) {
        if (imageCase.split() == FixtureSplit.TEST) {
            throw new IllegalArgumentException("the test split is single use and scored by #151 only: "
                    + imageCase.label());
        }
        byte[] bytes = imageCase.fixture().pixels();
        int n = imageCase.size();
        RgbaImage image = ok(SrgbCodec.decode(bytes, n, n));
        RgbaSpectrum spectrum = ok(dft.forward(image));
        Spectrum2D[] color = {spectrum.r(), spectrum.g(), spectrum.b()};
        int k = n * n / 8;

        ImagePlane[] full = new ImagePlane[3];
        ImagePlane[] truncated = new ImagePlane[3];
        ImagePlane[] truncatedMagnitude = new ImagePlane[3];
        ImagePlane[] magnitudeOnly = new ImagePlane[3];
        int kept = 0;
        for (int c = 0; c < 3; c++) {
            Spectrum2D s = color[c];
            boolean[] keep = truncation(s, k);
            for (int i = 0; i < keep.length; i++) {
                // keep[] marks a bin and its mirror; count each kept pair once, at its stored member.
                if (keep[i] && i <= mirror(i, n, n)) {
                    kept += s.isSelfConjugate(i % n, i / n) ? 1 : 2;
                }
            }
            full[c] = ok(dft.inverse(s)).plane();
            truncated[c] = ok(dft.inverse(edit(s, keep, true))).plane();
            truncatedMagnitude[c] = ok(dft.inverse(edit(s, keep, false))).plane();
            magnitudeOnly[c] = ok(dft.inverse(edit(s, null, false))).plane();
        }
        double[] fullScore = score(bytes, full, image.alpha());
        double[] truncatedScore = score(bytes, truncated, image.alpha());
        double[] truncatedMagnitudeScore = score(bytes, truncatedMagnitude, image.alpha());
        double[] magnitudeScore = score(bytes, magnitudeOnly, image.alpha());
        return new Lossy(fullScore[0], fullScore[1], truncatedScore[0], truncatedScore[1],
                truncatedMagnitudeScore[0], truncatedMagnitudeScore[1], magnitudeScore[0], magnitudeScore[1], kept);
    }

    private Evaluated evaluate(ImageCase imageCase) {
        byte[] bytes = imageCase.fixture().pixels();
        int n = imageCase.size();
        RgbaImage image = ok(SrgbCodec.decode(bytes, n, n));
        ImagePlane[] planes = {image.r(), image.g(), image.b(), image.alpha()};

        long start = System.nanoTime();
        long sink = 0;
        for (ImagePlane plane : planes) {
            sink += plane.samples().length;
        }
        long copyNanos = System.nanoTime() - start;
        start = System.nanoTime();
        RgbaSpectrum rgba = ok(dft.forward(image));
        long forwardNanos = System.nanoTime() - start;
        Spectrum2D[] spectra = {rgba.r(), rgba.g(), rgba.b(), rgba.alpha()};
        start = System.nanoTime();
        Inverse[] inverses = new Inverse[4];
        for (int c = 0; c < 4; c++) {
            inverses[c] = ok(dft.inverse(spectra[c]));
        }
        long inverseNanos = System.nanoTime() - start;
        if (sink != 4L * n * n) {
            throw new IllegalStateException("a plane lost samples");
        }

        double worstParseval = 0;
        double worstRoundTrip = 0;
        double worstImaginary = 0;
        int goldPlanes = 0;
        double worstGold = 0;
        int referencePlanes = 0;
        double worstReference = 0;
        for (int c = 0; c < 4; c++) {
            ImagePlane plane = planes[c];
            Spectrum2D spectrum = spectra[c];
            double maxAbs = maxAbs(plane);
            worstParseval = Math.max(worstParseval, parsevalError(plane, spectrum));
            double roundTripTolerance = ROUND_TRIP_FACTOR * Math.max(1, maxAbs);
            double clampedError = 0;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    clampedError = Math.max(clampedError,
                            Math.abs(inverses[c].plane().sample(x, y) - plane.sample(x, y)));
                }
            }
            worstRoundTrip = Math.max(worstRoundTrip, (clampedError + inverses[c].maxOvershoot()) / roundTripTolerance);
            worstImaginary = Math.max(worstImaginary, inverses[c].maxImaginary() / roundTripTolerance);

            double exactTolerance = EXACT_FACTOR * n * n * Math.max(1, maxAbs);
            Map<Integer, double[]> gold = gold(imageCase.id(), CHANNELS[c], n);
            if (gold != null) {
                goldPlanes++;
                worstGold = Math.max(worstGold, goldError(spectrum, gold) / exactTolerance);
            }
            if (REFERENCE_IDS.contains(imageCase.id())) {
                referencePlanes++;
                worstReference = Math.max(worstReference, referenceError(plane, spectrum) / exactTolerance);
            }
        }
        RgbaImage back = ok(RgbaImage.of(inverses[0].plane(), inverses[1].plane(), inverses[2].plane(),
                inverses[3].plane()));
        boolean bytesIdentical = Arrays.equals(bytes, SrgbCodec.encode(back));
        boolean dominant = dominantPairHolds(imageCase.id(), spectra, n);

        Lossless lossless = new Lossless(worstParseval, worstRoundTrip, worstImaginary, bytesIdentical, goldPlanes,
                worstGold, referencePlanes, worstReference, dominant);
        return new Evaluated(imageCase, lossless, digest(spectra), copyNanos, forwardNanos, inverseNanos);
    }

    private double parsevalError(ImagePlane plane, Spectrum2D spectrum) {
        int w = plane.width();
        int h = plane.height();
        double samples = 0;
        double bins = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double f = plane.sample(x, y);
                samples += f * f;
                double re = spectrum.re(x, y);
                double im = spectrum.im(x, y);
                bins += re * re + im * im;
            }
        }
        double error = Math.abs(samples - bins / ((double) w * h));
        return samples == 0 ? error : error / samples;
    }

    /** The largest magnitude or circular phase error against the gold; every bin not listed must be zero. */
    double goldError(Spectrum2D spectrum, Map<Integer, double[]> gold) {
        int w = spectrum.width();
        int h = spectrum.height();
        double largest = 0;
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                largest = Math.max(largest, spectrum.magnitude(u, v));
            }
        }
        double worst = 0;
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                double[] expected = gold.get(v * w + u);
                double magnitude = spectrum.magnitude(u, v);
                if (expected == null) {
                    worst = Math.max(worst, magnitude);
                    continue;
                }
                worst = Math.max(worst, Math.abs(magnitude - expected[0]));
                // Section 6.1: phases are compared only where the magnitude is at least 1e-12 of the largest.
                if (magnitude >= 1e-12 * largest) {
                    worst = Math.max(worst, circular(spectrum.phase(u, v), expected[1]));
                }
            }
        }
        return worst;
    }

    /** Section 9.2's reference: a direct double sum with {@code θ} computed per term by {@code StrictMath}. */
    double referenceError(ImagePlane plane, Spectrum2D spectrum) {
        double[][] reference = references.computeIfAbsent(plane, this::reference);
        int w = plane.width();
        double worst = 0;
        for (int i = 0; i < reference[0].length; i++) {
            worst = Math.max(worst, Math.abs(reference[0][i] - spectrum.re(i % w, i / w)));
            worst = Math.max(worst, Math.abs(reference[1][i] - spectrum.im(i % w, i / w)));
        }
        return worst;
    }

    private double[][] reference(ImagePlane plane) {
        int w = plane.width();
        int h = plane.height();
        double[] re = new double[w * h];
        double[] im = new double[w * h];
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                double sumRe = 0;
                double sumIm = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        double theta = 2 * Math.PI * ((double) u * x / w + (double) v * y / h);
                        double f = plane.sample(x, y);
                        sumRe += f * StrictMath.cos(theta);
                        sumIm -= f * StrictMath.sin(theta);
                    }
                }
                re[v * w + u] = sumRe;
                im[v * w + u] = sumIm;
            }
        }
        return new double[][] {re, im};
    }

    /** Section 8.9: the dominant non DC bin pair of each color plane of a tone id equals gold. */
    private boolean dominantPairHolds(String id, Spectrum2D[] spectra, int n) {
        int[] gold = switch (id) {
            case "c-tone-01", "c-tone-05", "c-tone-07", "c-tone-08" -> new int[] {1, 0};
            case "c-tone-02" -> new int[] {0, 1};
            case "c-tone-03" -> new int[] {3, 0};
            case "c-tone-04" -> new int[] {1, 1};
            default -> null;
        };
        if (gold == null) {
            return true;
        }
        Set<Integer> expected = Set.of(gold[1] * n + gold[0], ((n - gold[1]) % n) * n + (n - gold[0]) % n);
        for (int c = 0; c < 3; c++) {
            Spectrum2D s = spectra[c];
            int best = -1;
            double bestMagnitude = -1;
            for (int i = 1; i < n * n; i++) {
                double magnitude = s.magnitude(i % n, i / n);
                if (magnitude > bestMagnitude) {
                    best = i;
                    bestMagnitude = magnitude;
                }
            }
            int u = best % n;
            int v = best / n;
            int mirror = ((n - v) % n) * n + (n - u) % n;
            if (!expected.equals(Set.of(best, mirror))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Section 8.9's exact bins for one plane, as index to {magnitude, phase}, or {@code null} when the id has no
     * exact gold. An empty map means every bin is zero.
     */
    Map<Integer, double[]> gold(String id, ImageChannel channel, int n) {
        double area = (double) n * n;
        if (channel == ImageChannel.A) {
            return switch (id) {
                case "c-chan-04" -> Map.of();
                case "c-chan-05", "c-chan-06" -> dc(area * 128 / 255);
                case "c-flat-01", "c-flat-02", "c-flat-03", "c-flat-04", "c-imp-01", "c-imp-02", "c-imp-03",
                     "c-tone-06", "c-chk-01", "c-chk-02", "c-chk-03", "c-chk-04", "c-chan-01", "c-chan-02",
                     "c-chan-03" -> dc(area);
                default -> null;
            };
        }
        return switch (id) {
            case "c-flat-01" -> Map.of();
            case "c-flat-02" -> dc(area);
            case "c-flat-03", "c-chan-06" -> dc(area * 128 / 255);
            case "c-flat-04", "c-chan-04", "c-chan-05" -> channel == ImageChannel.R ? dc(area) : Map.of();
            case "c-chan-01" -> channel == ImageChannel.R ? dc(area * 10 / 255) : Map.of();
            case "c-chan-02" -> channel == ImageChannel.G ? dc(area) : Map.of();
            case "c-chan-03" -> channel == ImageChannel.B ? dc(area) : Map.of();
            case "c-imp-01" -> impulse(n, (u, v) -> (u + v) % 2 == 0 ? new double[] {1, 0} : new double[] {1, Math.PI});
            case "c-imp-02" -> impulse(n, (u, v) -> new double[] {1, 0});
            case "c-imp-03" -> impulse(n, (u, v) -> (u + v) % 4 == 0 ? new double[] {2, 0}
                    : (u + v) % 4 == 2 ? new double[] {2, Math.PI} : null);
            case "c-tone-06" -> Map.of(0, new double[] {area / 2, 0}, n / 2, new double[] {area / 2, 0});
            case "c-chk-01" -> checkerboard(n, 1);
            case "c-chk-02" -> checkerboard(n, 2);
            case "c-chk-03" -> checkerboard(n, 4);
            case "c-chk-04" -> checkerboard(n, 8);
            default -> null;
        };
    }

    private Map<Integer, double[]> dc(double value) {
        return Map.of(0, new double[] {value, 0});
    }

    private interface BinRule {
        double[] at(int u, int v);
    }

    private Map<Integer, double[]> impulse(int n, BinRule rule) {
        Map<Integer, double[]> bins = new HashMap<>();
        for (int v = 0; v < n; v++) {
            for (int u = 0; u < n; u++) {
                double[] bin = rule.at(u, v);
                if (bin != null) {
                    bins.put(v * n + u, bin);
                }
            }
        }
        return bins;
    }

    private Map<Integer, double[]> checkerboard(int n, int cell) {
        Map<Integer, double[]> bins = new HashMap<>();
        bins.put(0, new double[] {(double) n * n / 2, 0});
        int step = n / (2 * cell);
        for (int m = 1; m < 2 * cell; m += 2) {
            for (int p = 1; p < 2 * cell; p += 2) {
                double magnitude = 2.0 * step * step
                        / (StrictMath.sin(Math.PI * m / (2 * cell)) * StrictMath.sin(Math.PI * p / (2 * cell)));
                bins.put(p * step * n + m * step, new double[] {magnitude, wrap(Math.PI * (m + p) / (2 * cell))});
            }
        }
        return bins;
    }

    /**
     * Section 9.2's lossy rule: keep bins by magnitude, descending, ties by index, until {@code k} reals; a conjugate
     * pair costs {@code 2} (one stored member, its mirror implied) and a self conjugate bin {@code 1}. A bin that
     * would push the count past {@code k} is dropped and the scan goes on, so a later self conjugate bin may still
     * fill the last real. The result marks each kept bin and its mirror.
     */
    boolean[] truncation(Spectrum2D spectrum, int k) {
        int w = spectrum.width();
        int h = spectrum.height();
        List<Integer> stored = new ArrayList<>();
        for (int i = 0; i < w * h; i++) {
            if (i <= mirror(i, w, h)) {
                stored.add(i);
            }
        }
        stored.sort((a, b) -> {
            int order = Double.compare(spectrum.magnitude(b % w, b / w), spectrum.magnitude(a % w, a / w));
            return order != 0 ? order : Integer.compare(a, b);
        });
        boolean[] keep = new boolean[w * h];
        int reals = 0;
        for (int i : stored) {
            int cost = spectrum.isSelfConjugate(i % w, i / w) ? 1 : 2;
            if (reals + cost <= k) {
                reals += cost;
                keep[i] = true;
                keep[mirror(i, w, h)] = true;
            }
        }
        return keep;
    }

    private int mirror(int index, int w, int h) {
        int u = index % w;
        int v = index / w;
        return ((h - v) % h) * w + (w - u) % w;
    }

    /** The spectrum with only the {@code keep} bins (every bin when null), each with its phase or with phase 0. */
    private Spectrum2D edit(Spectrum2D spectrum, boolean[] keep, boolean keepPhase) {
        int w = spectrum.width();
        int h = spectrum.height();
        double[] re = new double[w * h];
        double[] im = new double[w * h];
        for (int i = 0; i < w * h; i++) {
            if (keep != null && !keep[i]) {
                continue;
            }
            if (keepPhase) {
                re[i] = spectrum.re(i % w, i / w);
                im[i] = spectrum.im(i % w, i / w);
            } else {
                re[i] = spectrum.magnitude(i % w, i / w);
            }
        }
        return ok(Spectrum2D.of(w, h, re, im, spectrum.sourceColorSpace(), spectrum.sourceChannel()));
    }

    /** {PSNR, RMSE} over R, G, B of the re encoded reconstruction against the fixture bytes (Section 9.1). */
    private double[] score(byte[] bytes, ImagePlane[] color, ImagePlane alpha) {
        byte[] encoded = SrgbCodec.encode(ok(RgbaImage.of(color[0], color[1], color[2], alpha)));
        double sum = 0;
        int count = 0;
        for (int i = 0; i < bytes.length; i += 4) {
            for (int c = 0; c < 3; c++) {
                double difference = (bytes[i + c] & 0xff) - (encoded[i + c] & 0xff);
                sum += difference * difference;
                count++;
            }
        }
        double mse = sum / count;
        double psnr = mse == 0 ? LOSSLESS_PSNR : 10 * StrictMath.log10(255.0 * 255.0 / mse);
        return new double[] {psnr, Math.sqrt(mse)};
    }

    private String digest(Spectrum2D[] spectra) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Spectrum2D spectrum : spectra) {
                sha.update(spectrum.sourceChannel().name().getBytes(StandardCharsets.UTF_8));
                for (double[] part : new double[][] {spectrum.re(), spectrum.im()}) {
                    for (double value : part) {
                        long bits = Double.doubleToLongBits(value);
                        for (int shift = 56; shift >= 0; shift -= 8) {
                            sha.update((byte) (bits >>> shift));
                        }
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

    private double wrap(double angle) {
        double wrapped = Math.IEEEremainder(angle, 2 * Math.PI);
        return wrapped <= -Math.PI ? Math.PI : wrapped;
    }

    private double circular(double a, double b) {
        return Math.abs(wrap(a - b));
    }

    private <T> T ok(Result<T> result) {
        return switch (result) {
            case Result.Ok<T>(T value) -> value;
            case Result.Rejected<T> rejected ->
                    throw new IllegalStateException("a fixture of the corpus was rejected: " + rejected);
        };
    }
}
