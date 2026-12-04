# Bounded RGB Planes, Alpha and Color Space Conversions (Issue #147, H-A1 conversion rows)

## Question

Can a bounded, deterministic CPU reference hold color as its own value, separate from geometry and from spatial
spectra, convert it between sRGB and linear light, and keep alpha and channel order intact, within the tolerances of
contract [`visual-geometry/1`](../specs/visual-geometry-v1.md) Sections 5 and 9.2? And what do the `double` planes cost
against keeping the 8 bit bytes as they are?

**Answer: yes on every image.** All 96 RGB fixtures (48 ids at 32 and 64, every split) decode, convert to linear,
convert back and encode to their exact bytes, transparent pixels included. All 256 byte values survive sRGB to linear
to sRGB, the worst double round trip is `2.22e-16` starting from sRGB (bar `1e-12`) and `2.33e-9` starting from linear
(bar `1e-8`, the branch step of Section 5), the 13 flat ids match hand computed gold, no channel or pixel moves, and two
fresh JVM runs give the same digest. These are the conversion rows of H-A1; its composition rows belong to issue #150,
so gate V4 is judged when #148, #149 and #150 land (Section 11.1).

## What was built

| Area | Type | Role |
| :--- | :--- | :--- |
| `monada.neuron.visual` (opt in, experimental) | `ColorSpace` | `SRGB` or `LINEAR`: how samples encode intensity, never a wavelength |
| | `ImagePlane` | one immutable plane of samples in `[0, 1]`, at most 64x64, rectangular allowed, tagged with a color space |
| | `RgbaImage` | four named planes of one size: `R`, `G`, `B` in one color space, straight linear alpha |
| | `SrgbCodec` | the IEC 61966-2-1 transfer functions, the encode rule, and the 8 bit interleaved RGBA codec |
| `monada-neuron-evaluation`, `monada.neuron.evaluation.color` | `ColorEvaluation`, `ColorRunner` | H-A1 conversion rows on every split, transfer function sweep, independent reference, flat gold, footprint report |
| `monada.neuron.evaluation.jmh` | `ColorConversionBenchmark` | JMH latency and allocation, with two no conversion baselines |

No stage, no `Signal`, no default composition and no persistence changed. `VisualPackageBoundaryTest` still finds no
core class outside `monada.neuron.visual` that refers to it, and now also checks the reverse: no visual class refers to
a Neuron type outside its package, so no plane or image reaches `Signal`, `FrequencyState`, the 1D spectral types or
the Resonance Store's fixed dimension `FrequencyVector` frames.

## Conventions (Section 5, made concrete)

- **Layout.** A plane is one contiguous `double[]`, row major: sample `(x, y)` at `y · width + x`, stride `width`, no
  padding. An image keeps one array per channel (planar), not interleaved pixels: Section 5 names channels as planes,
  and the spectral children (#148, #149) transform one plane at a time, so a plane is the unit every later operation
  reads in order. The 8 bit form is interleaved `R, G, B, A` (pixel `(x, y)` at byte `4 · (y · width + x)`), as PNG
  stores it and as `visual-fixtures/1` hashes it.
- **Precision and range.** Samples are `double`, finite, in `[0, 1]`; `-0.0` is stored as `+0.0`, so equal values are
  equal planes. Decoding is `v / 255`. Encoding is `clamp(floor(c · 255 + 0.5), 0, 255)`, so a tie rounds up.
- **Transfer functions.** `c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)` and
  `c <= 0.04045 / 12.92 ? 12.92 · c : 1.055 · pow(c, 1 / 2.4) - 0.055`, with `StrictMath.pow`, applied per sample in
  index order. Outputs are clamped into `[0, 1]` as a guard against a result one rounding step above `1`; no swept value
  triggered it, and `toSrgb(1)` is `0.9999999999999999`, which still encodes to byte `255`. The breakpoint
  takes the linear branch in both directions.
- **Channels.** Named planes (`r()`, `g()`, `b()`, `alpha()`), never array positions. `R`, `G` and `B` share the
  image's color space and are display primaries with a transfer function, not frequencies of light.
- **Alpha.** Straight (unassociated), linear by definition, never converted and shared by reference across
  conversions. A pixel with alpha `0` keeps its color: transparent white stays white and survives a decode and encode.
  No type stores premultiplied color; compositing (#150) premultiplies in linear light, composites, unpremultiplies and
  gives a zero alpha result the color `0` (Section 5).

## Failure model

| Input | Outcome |
| :--- | :--- |
| width or height outside `[1, 64]` (zero, negative, `Integer.MAX_VALUE`) in `ImagePlane.of` or `SrgbCodec.decode` | `Rejected(SIZE_UNSUPPORTED)`, checked before the array, so an oversized product never overflows |
| color planes in two color spaces, or an alpha plane that is not `LINEAR`, in `RgbaImage.of` | `Rejected(COLOR_SPACE_MISMATCH)` |
| null array, null plane, null color space, null image | `IllegalArgumentException` |
| sample NaN, infinite, negative or above `1`; byte array of the wrong length; planes of different sizes | `IllegalArgumentException` |
| scalar `toLinear`, `toSrgb`, `toByte` outside `[0, 1]` | `IllegalArgumentException` |
| a caller writing to its array after `ImagePlane.of` or `decode` returns, or to an array returned by `samples()` or `encode` | no effect: inputs are copied (`decode` reads them into fresh planes), outputs are fresh arrays |
| another thread writing to the input array while `ImagePlane.of` or `decode` runs | no consistent snapshot is promised: keep the input stable until the call returns. `ImagePlane.of` still stores only checked values, because it checks its copy |

## Results (every split, lossless)

`./gradlew :monada-neuron-evaluation:runColorEvaluation` (exit status `0`):

| Split | Images | Holding | Bytes identical: none, linear, round trip | Max round trip error | Misaligned samples | Transparent pixels | Flat gold images, mismatches |
| :--- | ---: | ---: | :--- | ---: | ---: | ---: | :--- |
| train | 44 | 44 | 44, 44, 44 | `1.11e-16` | 0 | 18 579 | 12, 0 |
| validation | 26 | 26 | 26, 26, 26 | `1.11e-16` | 0 | 8 073 | 6, 0 |
| test | 26 | 26 | 26, 26, 26 | `1.11e-16` | 0 | 7 360 | 8, 0 |

- **Bytes identical.** "None" is the no conversion baseline (decode, encode). "Linear" decodes, converts to linear and
  encodes from linear. "Round trip" converts to linear and back before encoding.
- **Reference.** The linear planes equal the contract formula, evaluated independently in the evaluation module, bit
  for bit (error `0`).
- **Alignment.** Every decoded sample equals `byte / 255` at its own interleaved offset: no channel swap and no shifted
  pixel on any image, rectangular unit fixtures included.
- **Flat gold.** The 13 ids whose formula paints one value per channel (`c-flat-01` to `04`, `c-chan-01` to `06`,
  `c-deg-01` to `03`) match their bytes and their hand computed linear values (`10 / 255` on the linear branch gives
  `0.003035269835488375`; `128 / 255` gives `0.21586050011389926`, not `0.5`) within `1e-15`. They pin channel order,
  the linear branch, the gamma midpoint, alpha `0`, the smallest alpha `1 / 255`, and transparent white.

Transfer function sweep (unit rows of Section 9.2): a shared sweep of 101 130 values (a grid of 100 001, 1001 values
across `[0.04045 / 12.92, + 1e-8]` and the 64 doubles on each side of the breakpoint), checked in both directions; the
sRGB first direction also checks the 256 byte values, 101 386 in all:

| Check | Result | Threshold |
| :--- | :--- | :--- |
| sRGB bytes → linear → sRGB bytes | 256 of 256 identical | all 256 |
| sRGB first round trip, worst | `2.22e-16` | `1e-12` |
| Linear first round trip, worst | `2.33e-9` | `1e-8` |
| Linear first, inside the breakpoint window | `2.33e-9` | the branch step of Section 5 |
| Codec versus the contract formula | `0` | `0` |

The worst linear first error over the whole sweep equals the worst inside the window: the branch step sets it.

## Footprint and allocation

Fixed by the layout (bytes of array payload, headers excluded):

| Size | 8 bit RGBA | `RgbaImage` (four `double` planes) | `toLinear` or `toSrgb` | `encode` |
| ---: | ---: | ---: | :--- | :--- |
| 32 | 4 096 | 32 768 | 3 new arrays, 24 576 (alpha shared) | 1 new array, 4 096 |
| 64 | 16 384 | 131 072 | 3 new arrays, 98 304 (alpha shared) | 1 new array, 16 384 |

`decode` allocates the four planes and keeps nothing of its input; a conversion to the image's own color space returns
the same image and allocates nothing; `encode` of a linear image converts each sample on the way out instead of
building three sRGB planes first.

JMH (`ColorConversionBenchmark`, 2 forks, 5 warm up and 5 measurement iterations of 1 s, average time, 1 thread,
`-prof gc`). `copyBytes` and `identityRoundTrip` are the no conversion baselines: keeping the 8 bit bytes, and decoding
to `double` planes then encoding back without changing color space.

| Size | Workload | Operation | Time µs/op (± 99.9%) | Allocation KiB/op (± 99.9%) |
| ---: | :--- | :--- | ---: | ---: |
| 32 | gradient | `copyBytes` | 0.8 ± 0.0 | 4.0 ± 0.0 |
| 32 | noise | `copyBytes` | 0.8 ± 0.0 | 4.0 ± 0.0 |
| 64 | gradient | `copyBytes` | 3.1 ± 0.6 | 16.0 ± 0.0 |
| 64 | noise | `copyBytes` | 2.4 ± 0.5 | 16.0 ± 0.0 |
| 32 | gradient | `identityRoundTrip` | 18.8 ± 7.8 | 36.2 ± 0.0 |
| 32 | noise | `identityRoundTrip` | 18.5 ± 5.2 | 36.2 ± 0.0 |
| 64 | gradient | `identityRoundTrip` | 80.3 ± 20.0 | 144.2 ± 0.0 |
| 64 | noise | `identityRoundTrip` | 62.6 ± 32.4 | 144.2 ± 0.0 |
| 32 | gradient | `decode` | 12.4 ± 3.3 | 32.2 ± 0.0 |
| 32 | noise | `decode` | 14.3 ± 2.3 | 32.2 ± 0.0 |
| 64 | gradient | `decode` | 53.6 ± 12.3 | 128.2 ± 0.0 |
| 64 | noise | `decode` | 45.6 ± 13.2 | 128.2 ± 0.0 |
| 32 | gradient | `toLinear` | 140.0 ± 34.5 | 24.1 ± 0.0 |
| 32 | noise | `toLinear` | 120.3 ± 0.8 | 24.1 ± 0.0 |
| 64 | gradient | `toLinear` | 579.5 ± 173.4 | 96.1 ± 0.0 |
| 64 | noise | `toLinear` | 528.0 ± 131.8 | 96.1 ± 0.0 |
| 32 | gradient | `toSrgb` | 181.3 ± 51.4 | 24.1 ± 0.0 |
| 32 | noise | `toSrgb` | 142.0 ± 34.5 | 24.1 ± 0.0 |
| 64 | gradient | `toSrgb` | 850.4 ± 277.5 | 96.1 ± 0.0 |
| 64 | noise | `toSrgb` | 579.5 ± 38.8 | 96.1 ± 0.0 |
| 32 | gradient | `encodeSrgb` | 10.6 ± 1.5 | 4.0 ± 0.0 |
| 32 | noise | `encodeSrgb` | 9.6 ± 2.4 | 4.0 ± 0.0 |
| 64 | gradient | `encodeSrgb` | 30.0 ± 10.5 | 16.0 ± 0.0 |
| 64 | noise | `encodeSrgb` | 22.5 ± 2.0 | 16.0 ± 0.0 |
| 32 | gradient | `encodeLinear` | 163.0 ± 17.7 | 4.0 ± 0.0 |
| 32 | noise | `encodeLinear` | 333.3 ± 41.7 | 4.0 ± 0.0 |
| 64 | gradient | `encodeLinear` | 1375.4 ± 227.1 | 16.0 ± 0.0 |
| 64 | noise | `encodeLinear` | 1310.1 ± 288.0 | 16.0 ± 0.0 |
| 32 | gradient | `linearRoundTrip` | 249.6 ± 1.0 | 60.3 ± 0.0 |
| 32 | noise | `linearRoundTrip` | 250.4 ± 1.2 | 60.3 ± 0.0 |
| 64 | gradient | `linearRoundTrip` | 1362.7 ± 543.3 | 240.3 ± 0.1 |
| 64 | noise | `linearRoundTrip` | 1122.7 ± 65.9 | 240.3 ± 0.0 |

The run shared a laptop CPU with no frequency pinning, so read the times as orders of magnitude.

- **Allocation is exactly the layout.** `decode` allocates the four planes plus about 0.2 KiB of objects (128.2 KiB at
  64x64), `toLinear` and `toSrgb` the three color planes (96.1 KiB; alpha is shared), `encode` only its output. No
  per pixel object exists on any path, and the numbers do not depend on the workload.
- **The baselines are cheap; `pow` is not.** Moving between bytes and `double` planes costs tens of microseconds at
  64x64 (`identityRoundTrip` 63 to 80 µs against 2.4 to 3.1 µs for copying the bytes). Converting the planes through the
  power branch (`toLinear`, `toSrgb`) costs about 0.5 to 0.9 ms at 64x64, roughly 40 to 70 ns per sample, and
  `encodeLinear`, which converts and quantizes, 1.3 to 1.4 ms; that is the cost of
  `StrictMath.pow`. A full decode, linearize and encode (`linearRoundTrip`) is 1.1 to 1.4 ms at 64x64 and 0.25 ms at
  32x32, about 15 times the no conversion round trip.
- **Throughput.** At 64x64, `toLinear` converts 12 288 color samples in about 0.53 to 0.58 ms, about 21 to 23 million
  samples per second on one thread; `decode` and `encodeSrgb` run at well over 100 million samples per second.

Contract Section 9.2 sets no latency budget for color conversion; nothing here gates. Raw JSON:
`monada-neuron-evaluation/build/reports/jmh/color.json` (build output, not committed).

## Negative results and limits

- **The encoding function steps down at the breakpoint.** Because of the branch step of Section 5,
  `toSrgb(0.04045 / 12.92)` is `0.04045` and the next double above it gives `0.0404499704`: the function drops by
  about `3e-8` there and is otherwise non-decreasing. It follows from the published constants, changes no byte,
  and its effect on the linear first round trip (about `2.3e-9`) is within the `1e-8` row.

- **Eight times the bytes.** A `double` plane is 8 bytes per sample against 1 for the stored byte, so an image in
  memory is 8 times its 8 bit form (128 KiB at 64x64). The contract fixes `double` samples (Section 3.3) because the
  transforms and the compositor compute in `double`; a `float` or 16 bit layout would need a `visual-geometry/2` change
  and an error budget against the `1e-12` row. At 64x64 the absolute cost is small.
- **`pow` dominates conversion.** Each sample above the breakpoint calls `StrictMath.pow`. A 256 entry table would make
  decoding to linear exact and cheap for 8 bit input, but conversions also run on computed values (#150's output,
  #148's inverse), so the reference keeps one code path; a table is a later optimization to measure, not assume.
- **No premultiplied type.** Premultiplication is only described here; its correctness is tested where it happens, in
  the compositor (#150). This issue tests the precondition that matters for it: alpha is never applied, converted or
  dropped by a conversion, and a transparent pixel keeps its color.
- **The linear first round trip is not exact.** The `2.33e-9` branch step of the published constants is inherent;
  Section 9.2 sets the `1e-8` bar for it. 8 bit values never reach that region in a way that changes a byte (256 of
  256 identical).
- **Planes of different sizes throw.** They are an inconsistent value, not a limit, so they are not a typed rejection
  (Section 15.1).

## Reproduction

```bash
# The conversion rows of H-A1 on every split, written under
# monada-neuron-evaluation/build/visual-color/ (exit status 0 when they hold and the run is deterministic)
./gradlew :monada-neuron-evaluation:runColorEvaluation

# The H-A1 test and the unit tests, also part of ./gradlew test
./gradlew :monada-neuron-evaluation:test --tests 'monada.neuron.evaluation.color.ColorEvaluationTest'
./gradlew :test --tests 'monada.neuron.visual.SrgbCodecTest' --tests 'monada.neuron.visual.ImagePlaneTest' \
  --tests 'monada.neuron.visual.RgbaImageTest' --tests 'monada.neuron.visual.VisualPackageBoundaryTest'

# JMH latency and allocation (JMH writes the JSON relative to the module directory and does not create it)
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='ColorConversionBenchmark -prof gc -rf json -rff build/reports/jmh/color.json'
```

## Report fields (contract Section 13)

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`; the runner's per fixture table names each id and split; every check on every split |
| Seeds | none drawn by the color types; the fixture seeds are those of `visual-fixtures/1`; JMH noise seed `147` |
| Arms and selection | not applicable: nothing is selected, no threshold is tuned |
| Thresholds and sources | Section 9.2: bytes through linear byte identical, sRGB first `1e-12`, linear first `1e-8`; Section 5 formulas and encode rule; flat gold tolerance `1e-15` (one rounding of hand computed values) |
| Pose error statistics | not applicable (no pose) |
| JDK | Eclipse Adoptium `27.0.1.1+4` |
| OS and architecture | Linux `7.3.6-300.fc45.x86_64`, `amd64` |
| CPU model | AMD Ryzen 7 7730U with Radeon Graphics |
| Available processors | 16 (single threaded) |
| Heap and GC | max heap 8241807360 bytes, default collector; JVM arguments `--add-modules=jdk.incubator.vector -Dfile.encoding=UTF-8 -Duser.country=US -Duser.language=en -Duser.variant` |
| JMH settings | above |
| `cwebp` version | not used |
| Neuron commit | `977869f-dirty` (the uncommitted change of issue #147 on top of `977869f`) |
| Determinism | exact: `f346184048ce73aa1ac1f9564fc39b241f198fb1cbc3e63d5a194c7c3c7ef68c` (SHA-256 of every label, lossless measurement and linear sample, and the transfer sweep: everything `report.md` prints except wall clock) from two fresh JVM runs and from two evaluations within each run; `ColorEvaluationTest` repeats the in JVM check |
| Negative results | the section above |
