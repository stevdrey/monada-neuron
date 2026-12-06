# Bounded Multiscale Haar Wavelet Decomposition and Inverse (Issue #149, H-S2)

## Question

Can a bounded, deterministic, scalar CPU reference decompose one named image plane into a multiscale 2D Haar wavelet
pyramid and back, with the conventions, subband gold, energy and round trip of contract
[`visual-geometry/1`](../specs/visual-geometry-v1.md) Sections 6.2, 8.9 and 9.2, while keeping scale and orientation
explicit and apart from frequencies in Hz or of light? And how does a pyramid compare with the DFT2D baseline of
[issue #148](visual-dft2d.md) and with the raw plane under identical dimensions?

**Answer: yes on every plane.** All 96 RGB fixtures (48 ids at 32 and 64, every split, `R`, `G`, `B` and `A`) meet
H-S2: every plane inverts within `3.1e-6` of its round trip tolerance (`1e-9 · max(1, max |f|)`), energy is preserved
to `6.5e-14` relative, the 220 planes with subband gold match it within `5.7e-2` of the `1e-12` absolute tolerance and
satisfy every "first non zero" clause, the four inverse planes re encode to the fixture's exact bytes, the per image
decomposition equals the four per plane decompositions bit for bit, and two runs give the same digest. Against DFT2D
at the same `K = W · H / 8` real budget, neither transform dominates: Haar2D reconstructs the impulses, steps and five
of the six shape renders at 64 exactly where DFT2D falls to 25 to 37 dB, and DFT2D reconstructs every tone, the linear
gradients and the one pixel checkerboard exactly where Haar2D falls to 9 to 43 dB. A pyramid is half the bytes of a spectrum,
and in a JMH microbenchmark a round trip is about 27 times faster than DFT2D's at 64x64 (45 µs against 1.2 ms per
plane; 22 to 33 times across the 99.9 % intervals; see [claim evidence](#claim-evidence-haar2d-round-trip-against-dft2d)).

## What was built

| Area | Type | Role |
| :--- | :--- | :--- |
| `monada.neuron.visual` (opt in, experimental) | `SpatialBasis.HAAR2D` | the basis of a pyramid: dyadic scales of the sample grid, never Hz, never a light frequency |
| | `Subband` | `LL`, `LH`, `HL`, `HH`: the orientation of a coefficient, never an edge class or a label |
| | `WaveletPyramid2D` | every coefficient of one channel in one `W · H` array (Mallat arrangement), with basis, depth, source color space and channel; bounded and immutable |
| | `Haar2d` | the separable scalar reference: `new Haar2d(levels)`, `forward(plane, channel)`, `forward(image)`, `inverse(pyramid)` |
| | `RgbaWaveletPyramid` | the four per channel pyramids of one `RgbaImage`, no cross channel mixing |
| | `Inverse` (from #148) | the clamped reconstruction with its largest overshoot; the imaginary residue is always `0` |
| `monada-neuron-evaluation`, `monada.neuron.evaluation.spectral` | `WaveletEvaluation`, `WaveletRunner` | H-S2 on every split with the Section 8.9 gold written from the contract text; the `K` real comparison with DFT2D and the raw plane on train and validation |
| `monada.neuron.evaluation.jmh` | `Haar2dBenchmark` | JMH latency and allocation from 8x8 to 64x64 and one rectangular size, with a no transform baseline and the DFT2D round trip on the same plane |

No stage, no `Signal`, no `FrequencyState`, no `ScalarResonanceMetric`, no default composition and no persistence
changed. `VisualPackageBoundaryTest` still finds no core class outside `monada.neuron.visual` that refers to it and no
visual class that refers to another Neuron package, so the 2D pyramid takes no dependency on the 1D Haar of
`monada.neuron.spectral` (ADR 0040 is copied in rules, not in code; ADR 0053 decision 6). No vendor library, GPU,
native code or preview API is used.

## Conventions (Section 6.2, made concrete)

- **Pair and normalization.** `a = (x0 + x1) / √2`, `d = (x0 - x1) / √2`, `√2 = StrictMath.sqrt(2.0)`, `x0` at the
  even index: orthonormal, so `Σ c² = Σ x²` and the inverse `x0 = (a + d) / √2`, `x1 = (a - d) / √2` is exact up to
  rounding. A coefficient of level `j` is the sum of its `2^j x 2^j` block weighted by `±2^-j`; `LL` is the block sum
  over `2^levels`.
- **Order.** Each level transforms every row of the current approximation (sums left, differences right), then every
  column of both halves (sums top, differences bottom), and recurses on `LL` only (square, Mallat decomposition). The
  inverse runs from the coarsest level, columns before rows. Rows top to bottom, each left to right; columns left to
  right, each top to bottom. `-0.0` is stored as `+0.0`. Same input, bit identical output.
- **Orientation.** The first letter is the row filter, the second the column filter. `LH` (top half minus bottom half)
  responds to horizontal edges, `HL` (left minus right) to vertical edges, `HH` (diagonal minus anti diagonal) to
  diagonal structure. The fixtures confirm it: the vertical steps put their first detail in `HL`, the horizontal step
  in `LH`, the checkerboards only in `HH`.
- **Signs.** A detail is positive when the even (left or top) half of its block is brighter and negative for the
  opposite step; `c-step-01`, dark on the left, has a negative `HL`. Section 8.9 gives impulse magnitudes; the evaluation
  also checks these signs, which `c-imp-03`'s signed sum needs.
- **Scale, not frequency.** Level `1` is the finest; level `j` describes blocks of `2^j` pixels
  (`supportPixels(j)`) and its subbands are `(W / 2^j) x (H / 2^j)`. A level is a spatial scale on the sample grid. It
  is not cycles per image like a DFT bin, not Hz and not a light frequency, and a large detail is a local intensity
  difference, never an identified edge, part or object.
- **Layout.** One `double[]` of `W · H` coefficients, row stride `W`, as the in place transform leaves it: level `j`
  occupies the top left `(W / 2^(j-1)) x (H / 2^(j-1))` region with `HL` top right, `LH` bottom left, `HH` bottom
  right, and the coarsest `LL` top left. `subband(band, level)` copies one subband out row major;
  `coefficient(band, level, m, n)` reads one without allocating. `LL` exists at the coarsest level only.
- **Boundaries.** Pairs are `(2m, 2m + 1)` inside the raster and never cross a block, so no sample outside the plane
  is read: no padding, no wrap around, no mirroring. A side that is not a power of two (odd, 48, 63) is
  `NOT_POWER_OF_TWO`, never padded or truncated, because any extension would invent samples and put their detail
  into the pyramid. Rectangular power of two planes (64x16, 8x32) are allowed up to the depth of their smaller side.
- **Channel basis and color space.** The transform reads the plane's stored values and never linearizes or encodes:
  the pyramid of an sRGB plane describes sRGB encoded values (fixtures: decoded `v / 255`) and records `SRGB`; the
  inverse returns a plane in that color space. Alpha is transformed like any plane and is always `LINEAR`.

## Failure model

| Input | Outcome |
| :--- | :--- |
| a plane or pyramid whose width or height is not a power of two (`3x4`, `5x7`, `48x64`, `1x3`, `63x63`) | `Rejected(NOT_POWER_OF_TWO)`, checked first |
| a depth below `1`, above `6`, or with `2^levels` above the smaller side (`levels 7` at 64, `levels 4` at 64x8, any depth at 1x1 or 64x1, `Integer.MAX_VALUE`) | `Rejected(LEVELS_UNSUPPORTED)`; `new Haar2d(levels)` never throws |
| an `A` plane or `A` pyramid whose color space is not `LINEAR` | `Rejected(COLOR_SPACE_MISMATCH)`, checked after the depth |
| `WaveletPyramid2D.of` with a width or height outside `[1, 64]` | `Rejected(SIZE_UNSUPPORTED)`, checked before everything else |
| a coefficient that is NaN, infinite or above `2^(levels + 1)` in magnitude, a wrong array length, a null argument | `IllegalArgumentException` |
| `LL` asked at a level other than the coarsest; a level, `m` or `n` outside the pyramid | `IllegalArgumentException`; `IndexOutOfBoundsException` |
| silence (an all zero plane) | an all zero pyramid of energy `0`, inverting to an all zero plane |
| an edited pyramid whose inverse leaves `[0, 1]` | a complete `Inverse`: the plane is clamped and `maxOvershoot` says by how much |

Every operation returns a complete value or a typed rejection; there is no partial pyramid and no partial plane.
Arrays are copied in before they are checked and copied out on every read. Invalid samples cannot reach the transform:
`ImagePlane` already throws for a NaN, infinite or out of range sample.

## Results (H-S2 on every split, lossless)

`./gradlew :monada-neuron-evaluation:runWaveletEvaluation`, digest
`512d397143f70d97ee68f4dbee5d68009bf7dab71c1ef2f038d1dd81d6c709dc`, identical across the cold and the warm run and
across fresh JVM runs. Ratios are the worst error over its Section 9.2 tolerance; at most `1` holds.

| Split | Images | Holding | Bytes identical | Round trip ratio | Energy (relative) | Gold planes, ratio | First detail clauses | Channels independent |
| :--- | ---: | ---: | ---: | ---: | ---: | :--- | :--- | ---: |
| train | 44 | 44 | 44 | 2.80e-06 | 2.50e-14 | 100, 5.68e-02 | gold | 44 |
| validation | 26 | 26 | 26 | 3.03e-06 | 6.51e-14 | 62, 5.68e-02 | gold | 26 |
| test | 26 | 26 | 26 | 2.69e-06 | 2.12e-14 | 58, 5.68e-02 | gold | 26 |

- **Subband gold** (Section 8.9, full depth `log2 N`). Impulses (`c-imp-01` to `03`): every coefficient, three
  details of magnitude `2^-j` at the impulse's block per level with the pair rule's signs, `LL = 2^-levels`, zero
  elsewhere; `c-imp-03` as the signed sum of two impulse pyramids. Steps: zero detail below `log2 N` (`c-step-01`),
  zero at levels `1` and `2` at 64 and `1` at 32 with the first non zero `HL` at `3` and `2` (`c-step-02`), zero at
  levels `1` to `log2 N - 2` with the first non zero `LH` at `log2 N - 1` (`c-step-03`); `c-step-04` has lossless
  checks only. Checkerboards of cell `c`: detail only at level `log2 c + 1`, non zero `HH` there, final `LL = N / 2`.
- **Gold by linearity** (beyond the Section 8.9 table, from the same rule): every plane that is constant by its
  Section 8.7 formula has zero detail and `LL = v · N`: the flat, channel probe and constant degenerate ids, the flat
  red color of `c-grad-06`, and every alpha plane that is constant by formula: 38 ids, of which 32 are opaque
  (`A = 1`) and 6 are not (`0` on `c-chan-04`, `c-deg-01` and `c-deg-02`, `128 / 255` on `c-chan-05` and `c-chan-06`,
  `1 / 255` on `c-deg-03`). That covers the mixed color ids. On `c-flat-04` and `c-chan-01` to `05` only the lit
  color plane has a non zero `LL` and the other color planes are all zero. `c-chan-06` is `128 / 255` on all four
  channels, so each of its planes has the same non zero `LL = N · 128 / 255`. 220 planes carry gold in all.
- **Round trip.** The ratio is computed from `max |clamped - f| + maxOvershoot`, an upper bound of the error before the
  clamp; the Haar basis is real, so there is no imaginary residue. Every re encoded image equals the fixture bytes.
- **Determinism.** The digest covers every coefficient bit, every measurement and every reconstruction.

## Haar2D against DFT2D and the raw plane (train and validation only)

The test split is single use and scored once by #151, so the lossy comparison reads train and validation only (Section
8.10); `WaveletEvaluation.lossy` throws for a test image. Both transforms run on the same decoded planes at the same
size and the same budget, `K = W · H / 8` reals per color plane (Section 9.2): Haar keeps the `K` largest magnitude
coefficients (ties by layout index); DFT keeps bins by magnitude until `K` reals, a conjugate pair counting `2`, with
#148's rule (the DFT figures equal #148's H-S3 figures, checked by `WaveletEvaluationTest`). The exact inverse of both
was established above before any truncation. PSNR over `R`, `G`, `B` re encoded to 8 bit sRGB against the fixture
bytes, peak `255`, `100 dB` for a zero MSE (Section 9.1); alpha kept by identity. **Changed pixels** is the share of
pixels whose `R`, `G` or `B` byte differs after truncation: how far the error spreads. **Reals for 99.9 %** is the
fewest kept reals that hold 99.9 % of each plane's energy, summed over the three planes: a sparsity measure. For
DFT2D the selection stays conjugate symmetric and is minimized exactly over the mixed costs (a pair `2` reals, a self
conjugate bin `1`), not by ranking bins by energy, which can overcount. The raw
plane is the lossless control.

| Split | Transform | Images | Mean PSNR dB | Median PSNR dB | Below 40 dB | Mean RMSE (bytes) | Mean changed pixels | Mean reals for 99.9 % (of 7 680) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| train | Haar2D | 44 | 66.98 | 100.00 | 17 | 13.232 | 30.4 % | 676.1 |
| train | DFT2D | 44 | 79.33 | 100.00 | 12 | 5.693 | 16.5 % | 1 180.2 |
| train | raw plane (control) | 44 | 100.00 | 100.00 | 0 | 0.000 | 0.0 % | 7 680 |
| validation | Haar2D | 26 | 74.64 | 100.00 | 8 | 6.594 | 29.9 % | 977.9 |
| validation | DFT2D | 26 | 73.37 | 100.00 | 8 | 6.520 | 20.8 % | 1 613.3 |
| validation | raw plane (control) | 26 | 100.00 | 100.00 | 0 | 0.000 | 0.0 % | 7 680 |

Haar2D PSNR is higher on 10 train and 8 validation images, equal on 18 and 12 (both exact, mostly), and lower on 16
and 6. (7 680 reals is the mean of `3 · W · H` over the 32 and 64 images.) By fixture group (dB at 32 and 64):

| Group | Haar2D `K` | DFT2D `K` | Reading |
| :--- | :--- | :--- | :--- |
| impulses (`c-imp-01`, `02`) | 100, 100 | 30.7, 36.8 | one pixel is 3 details per level in Haar, every bin in DFT |
| steps (`c-step-01` to `03`) | 100, 100 | 100, 100 | both exact; Haar needs 6 to 48 reals for 99.9 % against 51 to 141 |
| shape renders (`c-shp-01`, `02`, `04` to `06`) | 36.5 to 100, 100 | 22.3 to 26.0, 25.4 to 30.5 | hard silhouettes are local; Haar is exact at 64 on all five |
| textured shape (`c-shp-07`, checkerboard texture) | 16.1, 18.8 | 21.8, 29.4 | fine texture detail is many coefficients in both |
| tones (`c-tone-02` to `07`) | 9.0 to 36.9, 9.0 to 43.1 | 100, 100 | a cosine is 2 bins but spreads over every block in Haar |
| gradients (`c-grad-02`, `04`, `05`) | 30.4 to 36.7, 36.7 to 42.9 | 47.9 to 100, 55.2 to 100 | a ramp has the same detail in every block |
| checkerboards (`c-chk-03`, `04`) | 100, 100 | 100, 100 | both exact |
| one pixel checkerboard (`c-chk-01`) | 9.0, 9.0 | 100, 100 | `N² / 4` equal `HH` coefficients, twice `K`: half are dropped |
| noise (`c-deg-04`, `05`) | 13.6 to 13.9 | 12.9 to 13.1 | no basis compresses noise |

- **Edge locality.** A Haar coefficient of level `j` touches only its `2^j x 2^j` block; a DFT bin touches every pixel.
  Dropping one level 1 coefficient changes exactly 4 pixels, dropping one DFT conjugate pair changes more than half
  the plane (`Haar2dTest`). On edge dominated content this shows in the truncation: on the five silhouette renders at 64 Haar
  changes `0 %` of the pixels against 47.8 % to 77.5 % for DFT, whose ringing spreads from every silhouette.
- **Error spread is not always smaller.** Averaged over all images Haar changes more pixels (30 % against 17 % to
  21 %), because on smooth content (tones, gradients) its truncation drops the same small detail in every block and
  the error is everywhere, as blocky steps. Locality is a property of the basis, not a guarantee of a smaller error.
- **Sparsity.** Haar needs fewer reals for 99.9 % of the energy on average (676 against 1 180 on train, 978 against
  1 613 on validation), driven by impulses (45 against 3 069 to 12 276) and shapes; DFT needs 6 to 9 for a tone or the
  Nyquist pattern, where Haar needs 291 to 3 393.
- **Channel independence.** Every per image decomposition equals the per plane decompositions bit for bit, and a unit
  test shows that changing the `R` plane leaves the `G`, `B` and `A` pyramids identical. DFT2D has the same property
  (#148); neither transform mixes channels.

## Footprint and allocation

Fixed by the layout (bytes of array payload per plane, headers excluded):

| Size | 8 bit plane (raw) | `ImagePlane` | `WaveletPyramid2D` retained | `Spectrum2D` retained | Haar working buffer | Haar pairs, full depth | DFT complex multiply adds |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 8 | 64 | 512 | 512 | 1 024 | 64 | 84 | 1 024 |
| 16 | 256 | 2 048 | 2 048 | 4 096 | 128 | 340 | 8 192 |
| 32 | 1 024 | 8 192 | 8 192 | 16 384 | 256 | 1 364 | 65 536 |
| 64 | 4 096 | 32 768 | 32 768 | 65 536 | 512 | 5 460 | 524 288 |

A pyramid is the size of its plane, half of a spectrum (which stores real and imaginary parts), and 8 times the 8 bit
plane. `forward` and `inverse` each copy the coefficients once and work in place with one buffer of `max(W, H)`
doubles; the work is fewer than `(4 / 3) · W · H` pairs, `O(W · H)`, against `W · H · (W + H)` for the direct DFT2D.

JMH (`Haar2dBenchmark`, one plane of seeded noise at full depth, 2 forks, 5 warm up and 5 measurement iterations of
1 s, average time, 1 thread, `-prof gc`). `copyPlane` is the no transform baseline (copying the raw `double` samples
out of the plane); `dftRoundTrip` is the DFT2D forward then inverse of #148 on the same plane.

| Size | Operation | Time µs/op (± 99.9%) | Allocation KiB/op (± 99.9%) |
| :--- | :--- | ---: | ---: |
| 8x8 | `copyPlane` | 0.06 ± 0.01 | 0.52 ± 0.00 |
| 16x16 | `copyPlane` | 0.25 ± 0.05 | 2.02 ± 0.00 |
| 32x32 | `copyPlane` | 1.00 ± 0.09 | 8.02 ± 0.00 |
| 64x64 | `copyPlane` | 3.84 ± 0.17 | 32.02 ± 0.00 |
| 64x16 | `copyPlane` | 0.97 ± 0.07 | 8.02 ± 0.00 |
| 8x8 | `forward` | 0.33 ± 0.01 | 0.64 ± 0.00 |
| 16x16 | `forward` | 1.17 ± 0.08 | 2.20 ± 0.00 |
| 32x32 | `forward` | 4.67 ± 0.04 | 8.33 ± 0.00 |
| 64x64 | `forward` | 19.38 ± 0.77 | 32.58 ± 0.00 |
| 64x16 | `forward` | 4.64 ± 0.16 | 8.58 ± 0.00 |
| 8x8 | `inverse` | 0.63 ± 0.25 | 0.66 ± 0.00 |
| 16x16 | `inverse` | 2.14 ± 0.25 | 2.23 ± 0.00 |
| 32x32 | `inverse` | 9.56 ± 2.60 | 8.35 ± 0.00 |
| 64x64 | `inverse` | 35.41 ± 7.11 | 32.60 ± 0.00 |
| 64x16 | `inverse` | 11.20 ± 4.96 | 8.60 ± 0.00 |
| 8x8 | `roundTrip` | 0.83 ± 0.16 | 1.29 ± 0.00 |
| 16x16 | `roundTrip` | 2.83 ± 0.27 | 4.41 ± 0.00 |
| 32x32 | `roundTrip` | 10.73 ± 0.52 | 16.66 ± 0.00 |
| 64x64 | `roundTrip` | 44.65 ± 3.91 | 65.16 ± 0.00 |
| 64x16 | `roundTrip` | 10.80 ± 0.19 | 17.16 ± 0.00 |
| 8x8 | `dftRoundTrip` | 3.39 ± 0.45 | 4.30 ± 0.00 |
| 16x16 | `dftRoundTrip` | 24.02 ± 6.72 | 13.30 ± 0.00 |
| 32x32 | `dftRoundTrip` | 158.12 ± 23.37 | 46.31 ± 0.00 |
| 64x64 | `dftRoundTrip` | 1191.93 ± 140.98 | 172.32 ± 0.01 |
| 64x16 | `dftRoundTrip` | 189.94 ± 22.98 | 53.37 ± 0.00 |

The run shared a laptop CPU with no frequency pinning, so read the times as orders of magnitude.

- **Within budget.** At 64x64 at depth 6, `forward` takes about 19 µs and `inverse` about 35 µs per plane, against the
  Section 9.2 budget of `2 ms` (a V5 sanity bound fails only at `20 ms`). Time grows about 4 times per doubling of the
  side, as expected for `O(W · H)` work.
- **Allocation is the layout.** `forward` allocates the retained pyramid plus one buffer (32.6 KiB at 64x64 for a
  32 KiB pyramid); `inverse` works in the array that becomes the output plane, plus one buffer (32.6 KiB). No per coefficient object
  exists on any path.
- **Against DFT2D under identical dimensions.** A Haar round trip costs 44.7 µs and 65 KiB at 64x64; a DFT2D round
  trip 1 192 µs and 172 KiB: about 27 times the time (22 to 33 across the 99.9 % intervals) and 2.6 times the
  allocation. At 64x16 the gap is about 18 times (15 to 20). The [claim evidence](#claim-evidence-haar2d-round-trip-against-dft2d)
  below states what this comparison does and does not show. Against the raw plane (3.8 µs, 32 KiB), a Haar round trip is about 12 times the time and twice the
  allocation.

Raw JSON: `monada-neuron-evaluation/build/reports/jmh/haar2d.json` (build output, not committed).

## Claim evidence: Haar2D round trip against DFT2D

Standard: `.agents/skills/monada-neuron-evaluation-benchmarking/SKILL.md`, "Claim Evidence Report".

| Field | Value |
| :--- | :--- |
| Claim | "At 64x64 one plane, a Haar2D round trip at full depth takes about 27 times less time than a DFT2D round trip." Written after the run, from the JMH table above; the run was designed to report both transforms under identical dimensions (issue #149 asks for the comparison), not to test a stated threshold |
| Source | This document, section "Footprint and allocation"; issue #149 "Performance and Resource Expectations" |
| Target metric and decision | JMH average time, µs per operation, lower is better. Decision: none in the cognitive core. The figure is reported for #151, which weighs the two spectral arms; neither transform replaces the other, since they compute different representations |
| Baseline | `Haar2dBenchmark.dftRoundTrip`: `Dft2d.inverse(Dft2d.forward(plane, R))`, the #148 reference as it ships (direct separable sum, `StrictMath` tables) |
| Variant | `Haar2dBenchmark.roundTrip`: `Haar2d.inverse(Haar2d.forward(plane, R))` with `new Haar2d(log2 min(W, H))`, as it ships |
| Tuning of each side | Same benchmark class, same `@State` plane, same fork, same JVM flags, same thread. Neither side has a flag the other lacks |
| Workload | One `ImagePlane` of `SplittableRandom(149)` uniform noise in `[0, 1]`, `SRGB`, sizes 8x8, 16x16, 32x32, 64x64 and 64x16 (the claim uses 64x64; 64x16 is reported beside it). Neither transform has a data dependent branch. Not reached: non power of two sizes (Haar rejects them), depths below full, RGBA images (four planes), the evaluation runner |
| Neuron revision | `d13162d5c4df02d0378299047232e362e6247d53` plus the uncommitted #149 change (`+dirty`; the run finished at 2026-12-06 07:01 UTC, before the first commit). The measured files are byte identical at `39e5262` and at this PR's head: SHA-256 prefixes `Haar2d.java` `f649d67d06d72ba2`, `WaveletPyramid2D.java` `3dcf8aa63c4f5bdc`, `Dft2d.java` `08aaef253e4ec92b`, `Spectrum2D.java` `2fe5f011ae3a2049`, `ImagePlane.java` `38999b3d5d131df5`, `Haar2dBenchmark.java` `590f85ff5512b513` |
| Commands | See [Reproduction](#reproduction), JMH line; JSON at `monada-neuron-evaluation/build/reports/jmh/haar2d.json` |
| Environment | Eclipse Adoptium OpenJDK 64-Bit Server VM 27.0.1.1+4 (`/home/…/27.0.1.1+4-tem/bin/java`), JVM flags `--add-modules=jdk.incubator.vector -Dfile.encoding=UTF-8 -Duser.country=US -Duser.language=en`; Linux 7.3.6-300.fc45.x86_64 x86_64; AMD Ryzen 7 7730U, 16 logical CPUs, AVX2 and FMA (Vector API species 4 double lanes, unused by both sides); 30.7 GiB memory; default G1. Captured by `claim-environment.sh` after the run, not before it. Machine load during the run: no other build or benchmark ran, but the laptop was not idle and was not frequency pinned; the load average was not recorded during the run |
| Method | JMH 1.37, `avgt`, 2 forks, 5 warm up and 5 measurement iterations of 1 s, 1 thread, `-prof gc`; every benchmark method returns its `Result` to JMH |
| Semantic check | The two sides compute different transforms, so there is no shared output to compare. Each is checked against its own independent reference: `Haar2dTest` checks every coefficient against a non recursive block sum within `1e-12` at sizes up to 64x64 (noise included), and the round trip within `1e-9`; `Dft2dTest` checks the DFT against a direct double sum. On the fixtures both invert every plane to its exact bytes (H-S1, H-S2) |
| Work performed | The allocation per operation equals the layout: the Haar round trip allocates 65.2 KiB at 64x64, two `W · H` double arrays (the pyramid and the output plane, 64 KiB) plus two `max(W, H)` buffers and the small result objects; the DFT round trip allocates 172.3 KiB, as #148 accounted. Time grows about 4 times per side doubling for Haar (`O(W · H)`) and about 7 times for DFT (`W · H · (W + H)`), as the work predicts, so neither timed region was elided |
| Bound check | Arithmetic count at 64x64: a Haar round trip is 2 · 5 460 pairs of 2 additions and 2 divisions, about 44 K floating point operations; a DFT round trip is 2 · 524 288 complex multiply adds of at least 4 operations, about 4.2 M. The operation ratio is about 96; the measured 22 to 33 is within it |
| Limiter | `not required`: the statement reports a measured ratio and attributes it to no cause |
| Share of end to end | `pending`, and excluded by the narrowed statement: this is a one plane microbenchmark; the paths that would run either transform end to end (#150, #151) do not exist yet |
| Limits | One machine, one JDK, one run of two forks, an unpinned laptop CPU. Full depth only; one input distribution (noise, which does not change either path's timing). Power of two sizes only, because Haar rejects the others |

### Results

| Metric | Size | Baseline (DFT2D round trip) | Variant (Haar2D round trip) | Speedup DFT2D/Haar2D (lower time is better) | Result |
| :--- | ---: | ---: | ---: | ---: | :--- |
| µs per operation | 64x64 | 1 191.93 ± 140.98 (1 050.9 to 1 332.9) | 44.65 ± 3.91 (40.7 to 48.6) | 26.7 (21.6 to 32.7) | better |
| µs per operation | 64x16 | 189.94 ± 22.98 (167.0 to 212.9) | 10.80 ± 0.19 (10.6 to 11.0) | 17.6 (15.2 to 20.1) | better |
| KiB allocated per operation | 64x64 | 172.32 | 65.16 | 2.6 | better |

The speedup range divides the ends of the two 99.9 % confidence intervals.

### Verdict

- Status: `NARROWED`
- Invalid-claim rules that fired: none. `IC7` does not fire because the statement says microbenchmark; `IC5` does not
  fire because JMH reports two forks with their error.
- Statement to ship: "In a JMH microbenchmark of one 64x64 plane of noise on one AMD Ryzen 7 7730U with Temurin
  27.0.1.1+4, a full depth Haar2D round trip took 44.7 µs (40.7 to 48.6) and a DFT2D round trip 1 192 µs (1 051 to
  1 333), about 27 times longer (22 to 33). The two compute different representations, and the share of any end to
  end path is not measured."
- Pending fields and what would resolve them: Share of end to end (a run through #151's runner once it exists).

## Negative results and limits

- **Haar2D is not a better DFT2D; it is a different trade.** At `K = W · H / 8` it loses to DFT2D on train (mean
  66.98 dB against 79.33 dB, 17 against 12 images below 40 dB) and roughly ties on validation (74.64 against 73.37 dB,
  8 and 8 below 40 dB). It wins on impulses, steps and silhouettes and loses on tones, gradients and the one pixel
  checkerboard. Which basis is better depends on the content, which is why both arms go to #151.
- **The one pixel checkerboard and the Nyquist tone fail badly (9 dB).** Their energy sits in `N² / 4` equal level 1
  `HH` (or `HL`) coefficients, twice the budget; keeping half of them with ties by index leaves half the plane wrong.
  DFT2D represents both with a single bin.
- **Locality does not mean a smaller error everywhere.** On smooth content the Haar truncation error is blocky and
  spread over most pixels (50 % to 100 % changed on tones and gradients).
- **Dyadic alignment matters.** A boundary on a multiple of `2^j` is invisible below level `j + 1` (the steps and the
  aligned square of `Haar2dTest`); the same edge one pixel off lights up every level. The transform is not shift
  invariant, so a pyramid describes where an edge falls on the dyadic grid, not only that it exists.
- **Power of two only.** A plane with any other side is rejected, not padded: no fixture is affected (all are 32 or
  64), but a 48x48 or 60x36 plane, which DFT2D accepts, has no Haar pyramid under this contract.
- **No semantic claim.** A large high level coefficient marks a local intensity difference at a scale and orientation;
  nothing here identifies an edge class, a part or an object from it, and no coefficient is a frequency of light.
- **The test split is not reconstructed.** The lossy figures on the test split belong to #151 at V6.

## Reproduction

```bash
# H-S2 on every split and the comparison with DFT2D on train and validation, written under
# monada-neuron-evaluation/build/visual-haar2d/ (exit status 0 when H-S2 holds and the run is deterministic)
./gradlew :monada-neuron-evaluation:runWaveletEvaluation

# The H-S2 test and the unit tests, also part of ./gradlew test
./gradlew :monada-neuron-evaluation:test --tests 'monada.neuron.evaluation.spectral.WaveletEvaluationTest'
./gradlew :test --tests 'monada.neuron.visual.Haar2dTest' --tests 'monada.neuron.visual.WaveletPyramid2DTest' \
  --tests 'monada.neuron.visual.VisualPackageBoundaryTest'

# JMH latency and allocation (JMH writes the JSON relative to the module directory and does not create it)
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='Haar2dBenchmark -prof gc -rf json -rff build/reports/jmh/haar2d.json'
```

## Report fields (contract Section 13)

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`, Section 8.10; per id split in the runner's per fixture table |
| Seeds | none in the transform; JMH workload `SplittableRandom(149)` |
| Arms and selection | none: H-S2 is lossless; nothing was selected on any split |
| Thresholds | Section 9.2 rows for Haar2D exact values, energy and round trip; lossy budget `K = W · H / 8`, bar `40 dB` (informational) |
| JDK | Eclipse Adoptium 27.0.1.1+4 |
| OS and architecture | Linux 7.3.6-300.fc45.x86_64, amd64 |
| CPU model | AMD Ryzen 7 7730U with Radeon Graphics |
| Available processors | 16 (every path single threaded) |
| Heap and GC | default G1, max heap 8 241 807 360 bytes |
| JMH settings | 2 forks, 5 warm up and 5 measurement iterations of 1 s, average time, 1 thread, `-prof gc` |
| Neuron commit | evaluation runner and digest: `4be48b7` (runner, transform and fixtures unchanged since); JMH: `d13162d+dirty`, the measured files byte identical at `39e5262` and this PR's head (see the claim evidence) |
| `cwebp` version | not used by this issue |
| Determinism | exact: same digest across the cold and warm run and across fresh JVM runs |
| Per fixture table | `monada-neuron-evaluation/build/visual-haar2d/report.md` (build output, not committed) |
