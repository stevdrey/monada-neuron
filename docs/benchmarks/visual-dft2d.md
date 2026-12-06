# Bounded 2D Fourier Decomposition and Inverse Reconstruction (Issue #148, H-S1)

## Question

Can a bounded, deterministic, scalar CPU reference transform one named image plane into a 2D spatial spectrum and back,
with the conventions, exact bins, Parseval and round trip of contract [`visual-geometry/1`](../specs/visual-geometry-v1.md)
Sections 6.1, 8.9 and 9.2, while keeping the spectrum's provenance (basis, source color space, channel) explicit and
never reading a spatial frequency as a frequency of light? And what does a spectrum cost against keeping the raw plane?

**Answer: yes on every plane.** All 96 RGB fixtures (48 ids at 32 and 64, every split, `R`, `G`, `B` and `A`) meet
H-S1: every plane inverts within `6.0e-6` of its round trip tolerance (`1e-9 · max(1, max |f|)`), the imaginary residue
stays below `2.2e-6` of it, Parseval holds to `1.3e-13` relative, the 144 planes with exact bin gold match it within
`1.6e-3` of the `1e-12 · W · H` tolerance, the 96 tone and step planes match the independent direct sum within `7.7e-3`
of it, the tone ids put their dominant pair on the gold bins, the four inverse planes re encode to the fixture's exact
bytes, and two runs give the same digest. H-S3 (`W · H / 8` reals, 40 dB mean PSNR) is informational at V4 and
meets its validation threshold: the mean is `73.37 dB` and the median `100 dB`, although 8 of 26 validation images
fall below 40 dB on their own. Destroying the phase is far worse than
truncating: the median validation PSNR drops from `100 dB` to `33.7 dB` at equal `K`.

## What was built

| Area | Type | Role |
| :--- | :--- | :--- |
| `monada.neuron.visual` (opt in, experimental) | `ImageChannel` | `R`, `G`, `B` or `A`: the named plane a spectrum describes, provenance only |
| | `SpatialBasis` | `DFT2D`: cycles per image width and height, never a light frequency |
| | `Spectrum2D` | the full complex plane of one channel, row major in frequency, DC first, with basis, source color space and channel; bounded and immutable |
| | `Dft2d` | the separable scalar reference: `forward(plane, channel)`, `forward(image)`, `inverse(spectrum)` |
| | `RgbaSpectrum` | the four per channel spectra of one `RgbaImage`, no cross channel mixing |
| | `Inverse` | the clamped reconstruction with its largest overshoot outside `[0, 1]` and its largest imaginary residue |
| `monada-neuron-evaluation`, `monada.neuron.evaluation.spectral` | `SpectralEvaluation`, `SpectralRunner` | H-S1 on every split with an independent direct sum reference and the Section 8.9 gold; phase kept, phase destroyed and `K` truncated reconstructions on train and validation |
| `monada.neuron.evaluation.jmh` | `Dft2dBenchmark` | JMH latency and allocation from 8x8 to 64x64 and one rectangular size, with a no transform baseline |

No stage, no `Signal`, no `FrequencyState`, no `ScalarResonanceMetric`, no default composition and no persistence
changed. `VisualPackageBoundaryTest` still finds no core class outside `monada.neuron.visual` that refers to it and no
visual class that refers to another Neuron package, so the 2D types take no dependency on the 1D
`monada.neuron.spectral` types (ADR 0053 decision 6). No FFT, vendor library, GPU, native code or preview API is used.

## Conventions (Section 6.1, made concrete)

- **Sign and scaling.** Forward `F[u, v] = Σ_x Σ_y f[x, y] · exp(-2πi (u x / W + v y / H))`, unnormalized; inverse
  with the conjugate kernel and one division by `W · H` per output at the end. So `F[0, 0]` is the sum of the samples
  and Parseval reads `Σ |f|² = (1 / (W H)) Σ |F|²`.
- **Origin and order.** Sample `(0, 0)` is the top left pixel; bin `(u, v)` is at index `v · W + u`, DC first, with no
  centering shift. The full plane is stored, mirrors included, so a spectrum is always invertible.
- **Units.** Bin `u` is `u` cycles per image width and `v` is `v` cycles per image height of the sample grid.
  `horizontalCycles(u)` and `verticalCycles(v)` give the signed frequency (`u - W` above `W / 2`). With an even size,
  `W / 2` is the Nyquist bin, reported as `+W / 2`. A spatial frequency is never a light frequency: the `R`, `G`, `B`
  planes are display primaries, each transformed on its own (contract Section 2.3).
- **Real planes.** A real plane's spectrum is conjugate symmetric, `F[-u, -v] = conj(F[u, v])` with indices mod the
  size; the self conjugate bins (DC and, with even sizes, `(W / 2, 0)`, `(0, H / 2)`, `(W / 2, H / 2)`) are real up to
  rounding. `isSelfConjugate(u, v)` names them. The type does not require the symmetry, so an edited spectrum is valid
  and its inverse reports the imaginary residue.
- **Phase.** `atan2(im, re)` by `StrictMath`, wrapped to `(-π, π]` (`-π` becomes `π`, `-0.0` becomes `0.0`); compared
  circularly and only where the magnitude is at least `1e-12` of the plane's largest.
- **Arithmetic.** Rows first, then columns, in `double`. Trigonometric values come from a per call table of
  `StrictMath.cos` and `StrictMath.sin` of `2π · m / W` (or `H`), indexed by the residue `m = (u · x) mod W` advanced in
  exact integer arithmetic; sums run in ascending `x`, then ascending `y`. `-0.0` is stored as `+0.0`. Same input, bit
  identical output.
- **Window.** None (rectangular): the plane is one period of a periodic image, so an edge that does not wrap (the
  steps, the gradients) leaks into neighbouring bins, and that leakage is part of the spectrum.
- **Sizes.** Any `W`, `H` in `[1, 64]`: rectangular and non power of two sizes take the same path (tested at 1x1, 2x3,
  5x7, 13x16, 31x17, 64x3, 1x64, 64x1 and 9x9 against the direct sum).
- **Channel basis and color space.** The transform reads the plane's stored values and never linearizes or encodes:
  the spectrum of an sRGB plane describes sRGB encoded values (fixtures: decoded `v / 255`), and records `SRGB` as its
  source; the inverse returns a plane in that color space. Alpha is transformed like any plane and is always `LINEAR`.

## Failure model

| Input | Outcome |
| :--- | :--- |
| `Spectrum2D.of` with a width or height outside `[1, 64]` (zero, negative, `Integer.MAX_VALUE`) | `Rejected(SIZE_UNSUPPORTED)`, checked before the arrays |
| an `A` plane or `A` spectrum whose color space is not `LINEAR` | `Rejected(COLOR_SPACE_MISMATCH)` |
| a real or imaginary part that is NaN, infinite or above `2 · W · H` in magnitude | `IllegalArgumentException`: no plane in `[0, 1]` produces more than `W · H`, and the bound keeps every inverse sum below about `2.4e7`, far from overflow |
| wrong array length, null argument | `IllegalArgumentException` |
| an edited spectrum whose inverse leaves `[0, 1]` or is not real | a complete `Inverse`: the plane is clamped, and `maxOvershoot` and `maxImaginary` say by how much; the caller judges them |

Every operation returns a complete value or a typed rejection; there is no partial spectrum and no partial plane.
Arrays are copied in before they are checked and copied out on every read, so no caller can alias a stored spectrum.

## Results (H-S1 on every split, lossless)

`./gradlew :monada-neuron-evaluation:runSpectralEvaluation`, digest
`3a6e53c5e5dca30ec993147734bcbd9d859374452311f8587c1cd0fb1d62a54e`, identical across the cold and the warm run,
across fresh JVM runs, and with the `log10` intrinsic disabled (`-XX:DisableIntrinsic=_dlog10`): PSNR uses
`StrictMath.log10`. Ratios are the worst error over its Section 9.2 tolerance; at most `1` holds.

| Split | Images | Holding | Bytes identical | Round trip ratio | Imaginary ratio | Parseval (relative) | Gold planes, ratio | Reference planes, ratio | Tone pairs |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | :--- | :--- | :--- |
| train | 44 | 44 | 44 | 6.00e-06 | 2.17e-06 | 2.55e-14 | 64, 1.39e-04 | 48, 7.69e-03 | gold |
| validation | 26 | 26 | 26 | 4.34e-06 | 9.07e-07 | 6.68e-14 | 40, 1.55e-03 | 24, 3.80e-03 | gold |
| test | 26 | 26 | 26 | 5.26e-06 | 1.24e-06 | 1.31e-13 | 40, 1.55e-03 | 24, 4.07e-03 | gold |

- **Exact bins** (Section 8.9): 18 ids (flat, impulse, Nyquist tone, checkerboards, channel probes), four planes each,
  at both sizes: 144 planes. Every listed bin matches its magnitude and phase and every other bin is zero within
  `1e-12 · W · H`. The checkerboards exercise `c² + 1` bins up to 65 (`c-chk-04`); the impulses exercise every bin.
- **Reference** (Section 9.2): the tone and step ids against a direct double sum with `θ` computed per term, written
  in the evaluation module and in `Dft2dTest` and sharing no code with `Dft2d`. The worst part difference is below one
  hundredth of the tolerance.
- **Round trip.** The ratio is computed from `max |clamped - f| + maxOvershoot`, an upper bound of the error before the
  clamp. Every re encoded image equals the fixture bytes.
- **Determinism.** The digest covers every spectrum bit, every measurement and every reconstruction.

## Reconstructions: phase kept against phase destroyed (train and validation only)

The test split is single use and scored once by #151, so these lossy measurements read train and validation only
(Section 8.10); `SpectralEvaluation.lossy` throws for a test image. PSNR over `R`, `G`, `B` re encoded to 8 bit sRGB
against the fixture bytes, peak `255`, `100 dB` for a zero MSE (Section 9.1); alpha kept by identity.

| Split | Reconstruction | Images | Mean PSNR dB | Median PSNR dB | Below 40 dB | Mean RMSE (bytes) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: |
| train | full spectrum, phase kept | 44 | 100.00 | 100.00 | 0 | 0.000 |
| train | `K = W · H / 8` reals, phase kept (H-S3) | 44 | 79.33 | 100.00 | 12 | 5.693 |
| train | `K` reals, phase destroyed | 44 | 41.69 | 10.70 | 26 | 71.413 |
| train | full magnitude, phase destroyed | 44 | 41.59 | 10.88 | 26 | 71.335 |
| validation | full spectrum, phase kept | 26 | 100.00 | 100.00 | 0 | 0.000 |
| validation | `K = W · H / 8` reals, phase kept (H-S3) | 26 | 73.37 | 100.00 | 8 | 6.520 |
| validation | `K` reals, phase destroyed | 26 | 45.39 | 33.74 | 14 | 49.637 |
| validation | full magnitude, phase destroyed | 26 | 50.52 | 53.63 | 12 | 48.868 |

"Phase destroyed" sets every phase to `0` and keeps the magnitude: the magnitude spectrum is symmetric for a real
plane, so the inverse is real, and its error isolates what the phase carries. The truncation keeps bins by magnitude
until `K` reals (a conjugate pair costs `2`, a self conjugate bin `1`, ties by index; a bin that would pass `K` is
skipped and the scan continues).

## Footprint and allocation

Fixed by the layout (bytes of array payload per plane, headers excluded):

| Size | 8 bit plane (raw) | `ImagePlane` | `Spectrum2D` retained | `forward` working | `inverse` working, plus output |
| ---: | ---: | ---: | ---: | ---: | :--- |
| 8 | 64 | 512 | 1 024 | 256 | 1 280, plus 512 |
| 16 | 256 | 2 048 | 4 096 | 512 | 4 608, plus 2 048 |
| 32 | 1 024 | 8 192 | 16 384 | 1 024 | 17 408, plus 8 192 |
| 64 | 4 096 | 32 768 | 65 536 | 2 048 | 67 584, plus 32 768 |

Retained storage is `O(W · H)`: the spectrum is twice its plane (real and imaginary `double`s), 16 times the 8 bit
plane. `forward` writes the row pass straight into the output arrays and runs the column pass in place through one
column buffer, so its only working memory is the trigonometric tables (shared between rows and columns on a square
plane) and the column buffers. `inverse` cannot write into the immutable spectrum, so it adds one intermediate
complex plane. Cost is `W · H · (W + H)` complex multiply adds per plane: 524 288 at 64x64.

JMH (`Dft2dBenchmark`, one plane of seeded noise, 2 forks, 5 warm up and 5 measurement iterations of 1 s, average
time, 1 thread, `-prof gc`). `copyPlane` is the no transform baseline: copying the raw `double` samples out of the plane.

| Size | Operation | Time µs/op (± 99.9%) | Allocation KiB/op (± 99.9%) |
| :--- | :--- | ---: | ---: |
| 8x8 | `copyPlane` | 0.09 ± 0.01 | 0.52 ± 0.00 |
| 16x16 | `copyPlane` | 0.31 ± 0.02 | 2.02 ± 0.00 |
| 32x32 | `copyPlane` | 1.21 ± 0.08 | 8.02 ± 0.00 |
| 64x64 | `copyPlane` | 4.99 ± 0.17 | 32.02 ± 0.00 |
| 60x36 | `copyPlane` | 2.58 ± 0.14 | 16.89 ± 0.00 |
| 8x8 | `forward` | 3.55 ± 0.93 | 1.89 ± 0.00 |
| 16x16 | `forward` | 22.51 ± 4.08 | 5.64 ± 0.00 |
| 32x32 | `forward` | 169.65 ± 44.49 | 19.14 ± 0.00 |
| 64x64 | `forward` | 1301.77 ± 449.69 | 70.15 ± 0.00 |
| 60x36 | `forward` | 439.69 ± 85.87 | 41.99 ± 0.00 |
| 8x8 | `inverse` | 4.09 ± 0.81 | 2.43 ± 0.00 |
| 16x16 | `inverse` | 26.39 ± 4.93 | 7.68 ± 0.00 |
| 32x32 | `inverse` | 187.05 ± 36.29 | 27.18 ± 0.00 |
| 64x64 | `inverse` | 1404.53 ± 341.58 | 102.19 ± 0.00 |
| 60x36 | `inverse` | 568.57 ± 100.14 | 58.90 ± 0.00 |
| 8x8 | `roundTrip` | 6.92 ± 1.44 | 4.30 ± 0.00 |
| 16x16 | `roundTrip` | 37.48 ± 13.98 | 13.30 ± 0.00 |
| 32x32 | `roundTrip` | 269.14 ± 153.88 | 46.31 ± 0.00 |
| 64x64 | `roundTrip` | 1930.10 ± 1044.65 | 172.33 ± 0.01 |
| 60x36 | `roundTrip` | 783.54 ± 513.30 | 100.87 ± 0.01 |

The run shared a laptop CPU with no frequency pinning, so read the times as orders of magnitude.

- **Within budget.** At 64x64, `forward` takes about 1.3 ms and `inverse` about 1.4 ms per plane, against the Section
  9.2 budget of `10 ms` each (a V5 sanity bound fails only at `100 ms`). Time grows as `W · H · (W + H)`: about 6 to 8
  times per doubling of the side, as expected for the separable direct transform.
- **Allocation is the layout.** `forward` allocates the retained spectrum plus its tables and column buffers (70.2 KiB
  at 64x64 for a 64 KiB spectrum); `inverse` allocates the output plane plus one intermediate complex plane (102.2 KiB
  for a 32 KiB plane). No per bin or per sample object exists on any path.
- **Against the raw plane.** Keeping the plane as it is costs 5 µs and 32 KiB at 64x64; a round trip through the
  spectrum costs about 1.9 ms and 172 KiB, roughly 400 times the time and 5 times the allocation. The rectangular
  60x36 plane takes the same path at about a third of the 64x64 cost.

Raw JSON: `monada-neuron-evaluation/build/reports/jmh/dft2d.json` (build output, not committed).

## Negative results and limits

- **H-S3 meets its threshold, but many images miss the bar individually (informational).** Section 10 refutes H-S3
  only when the validation mean PSNR is below 40 dB; at `K = W · H / 8` reals the mean is `73.37 dB` (train `79.33 dB`),
  so H-S3 holds on validation at V4. The mean is lifted by the ids that reconstruct exactly and enter at `100 dB`
  (Section 9.1), which is why the median and the count below 40 dB are reported beside it: 8 of 26 validation images
  and 12 of 44 train images fall below 40 dB. They are noise (`c-deg-04` and `c-deg-05`, 12.9 to 13.1 dB), impulses
  (30.7 dB at 32, 36.8 at 64) and every shape render (21.8 to 30.5 dB: hard silhouette edges spread energy over many
  bins). The radial gradient clears the bar (47.9 dB at 32, 55.2 at 64). Flat, tone, checkerboard and step ids reach
  `100 dB`, because their energy sits in a few bins. The per image misses feed the spectral arm of V6.
- **Phase carries the layout.** With magnitudes kept and phases set to `0`, the median validation PSNR is `53.6 dB`
  with every bin and `33.7 dB` at `K`; the train median falls to about `11 dB`. A cell one checkerboard turns into its
  negative (`0 dB`: its only non DC bin has phase `π`), steps and gradients collapse to 4 to 9 dB, and a phase shifted
  tone (`c-tone-05`) to 6 dB. Ids whose phases are already `0` (flat, the origin impulse, the Nyquist tone) are
  untouched. This is the measurable form of truth table 2's "same magnitude spectrum, not the same shape".
- **Rounding of a byte grid is visible in the spectrum.** The cosine tones reach only about `54 dB` with their phases
  zeroed, not `100 dB`: quantizing to bytes adds small out of phase components.
- **The reference is slow by design.** A direct DFT costs `W · H · (W + H)` operations, about 1.4 ms per 64x64 plane on
  one thread, against microseconds for copying the plane. An FFT would need `O(W · H · log(W · H))` operations, but the
  contract asks for the direct reference and no optimization is mixed into this issue; a faster path is later work
  that must be checked against this reference.
- **Sixteen times the bytes of the raw plane.** A spectrum holds the full complex plane in `double`, mirrors included,
  so it is 64 KiB per 64x64 plane against 4 KiB for the 8 bit plane. Storing half the plane would need a symmetry
  check and a reconstruction rule; it is not done, so every spectrum stays invertible as is.
- **Edits are not real by construction.** A spectrum that is not conjugate symmetric inverts to a complex plane; the
  inverse drops the imaginary part and reports how large it was. A caller that edits spectra must check
  `maxImaginary` and `maxOvershoot`.
- **The test split is not reconstructed.** The H-S3 figure on the test split belongs to #151 at V6.

## Reproduction

```bash
# H-S1 on every split and the reconstructions on train and validation, written under
# monada-neuron-evaluation/build/visual-spectral/ (exit status 0 when H-S1 holds and the run is deterministic)
./gradlew :monada-neuron-evaluation:runSpectralEvaluation

# The H-S1 test and the unit tests, also part of ./gradlew test
./gradlew :monada-neuron-evaluation:test --tests 'monada.neuron.evaluation.spectral.SpectralEvaluationTest'
./gradlew :test --tests 'monada.neuron.visual.Dft2dTest' --tests 'monada.neuron.visual.Spectrum2DTest' \
  --tests 'monada.neuron.visual.VisualPackageBoundaryTest'

# JMH latency and allocation (JMH writes the JSON relative to the module directory and does not create it)
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='Dft2dBenchmark -prof gc -rf json -rff build/reports/jmh/dft2d.json'
```

## Report fields (contract Section 13)

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`, Section 8.10; per id split in the runner's per fixture table |
| Seeds | none in the transform; JMH workload `SplittableRandom(148)` |
| Arms and selection | none: H-S1 is lossless; nothing was selected on any split |
| Thresholds | Section 9.2 rows for DFT2D exact bins, reference, Parseval and round trip; H-S3 `40 dB` (informational) |
| JDK | Eclipse Adoptium 27.0.1.1+4 |
| OS and architecture | Linux 7.3.6-300.fc45.x86_64, amd64 |
| CPU model | AMD Ryzen 7 7730U with Radeon Graphics |
| Available processors | 16 (every path single threaded) |
| Heap and GC | default G1, max heap 8 241 807 360 bytes |
| JMH settings | 2 forks, 5 warm up and 5 measurement iterations of 1 s, average time, 1 thread, `-prof gc` |
| `cwebp` version | not used by this issue |
| Determinism | exact: same digest across the cold and warm run, across fresh JVM runs and with the `log10` intrinsic disabled |
| Per fixture table | `monada-neuron-evaluation/build/visual-spectral/report.md` (build output, not committed) |
