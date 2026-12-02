# Contour Topology and Signed Distance Reconstruction (Issue #145, H-G2)

## Question

Can a bounded, deterministic CPU reference represent composite silhouettes (several parts, holes, disjoint components,
diagonal self touching) as a contour and as a sampled signed distance field (SDF), invert both back to the mask
exactly, and match the brute force SDF reference, as contract [`visual-geometry/1`](../specs/visual-geometry-v1.md)
Sections 4.5, 4.6 and 9.2 require (hypothesis H-G2)? And what does each representation cost against the packed mask
and the polygon baseline of Section 12?

**Answer: yes on every mask.** All 144 mask fixtures (72 ids at 32 and 64, every split) invert exactly through the
contour and through the SDF sign, the SDF equals the brute force reference with error `0` (bit for bit), outer and
hole ring counts equal an independent flood fill, and two fresh JVM runs give the same digest. H-G2 is one half of
gate V3; the other half, H-G3, belongs to the fitter and to issue #146 (Section 11.1), so V3 is judged when #146 lands.

## What was built

| Area | Type | Role |
| :--- | :--- | :--- |
| `monada.neuron.visual` (opt in, experimental) | `Contour`, `Contour.Ring` | the pixel edge contour of a square mask: rings, holes, orientation, order; refuses ring sets that are not the contour of any mask |
| | `SignedDistanceField` | distances from pixel centers to the contour, negative inside, clamped to `±4 px` |
| | package private `PixelContours` | tracing, filling, grid checks and the band limited distance pass, shared by both views |
| `monada-neuron-evaluation`, `monada.neuron.evaluation.geometry` | `ContourEvaluation`, `ContourRunner` | H-G2 on every split, brute force SDF reference, flood fill topology, storage and baselines report |
| | `PolygonBaseline` (extended) | Section 12's Douglas Peucker polygon at `ε = 0.5 px` and the polygon byte layout |
| `monada.neuron.evaluation.jmh` | `ContourBenchmark` | JMH latency and allocation |

No stage, no `Signal`, no default composition and no persistence changed. `VisualPackageBoundaryTest` still finds no
core class outside `monada.neuron.visual` that refers to it. A contour is a view of pixels: it never carries a color,
an instance id or a label, and nothing here turns one into canonical geometry.

## Conventions (Section 4.5, made concrete)

- **Connectivity.** Foreground is 8 connected, background 4 connected, so the two never cross: each foreground
  component has exactly one outer ring, and each enclosed background component (no pixel on the raster border; outside
  the raster is background) exactly one hole ring. Background touching the border is open (the notch and L shape
  fixtures have no hole). A component inside a hole is an outer ring of its own.
- **Edges and winding.** Every side of a foreground pixel facing background is one directed unit edge with the
  foreground on its right (`y` down: top sides run east, right sides south, bottom sides west, left sides north). An
  outer ring therefore has a positive shoelace sum (clockwise on screen) and a hole a negative one.
- **Diagonal (ambiguous) corners.** Where two foreground pixels touch only diagonally the corner has two incoming and
  two outgoing edges. The walk turns left, onto the other foreground pixel: both pixels stay in one ring, which touches
  itself at that corner, and the two background pixels stay in separate holes. This is the only choice tracing ever
  makes, so the rings do not depend on where a walk starts.
- **Canonical form.** Vertices are pixel corners divided by `N`, only turning vertices are kept, each ring starts at
  its unique minimum `(y, x)` vertex, and rings are ordered outer by start vertex, each followed by its holes by start
  vertex. Equal masks give equal contours, and a mask upsampled by an integer factor gives the same contour.
- **SDF.** Sampled at pixel centers, Euclidean distance in pixels to the nearest segment, negative inside, clamped to
  `[-4, 4]`. Centers never lie on a pixel edge, so no sample is `0` and across every contour edge a `-0.5` sample
  faces a `+0.5` one (the zero crossing). Border pixels are `0.5 px` from the border segment (clipping: outside is
  background). An empty mask is `+4` everywhere. The sign is the fill of the contour, never derived from the clamped
  magnitude, so a one pixel wide line keeps its sign.

## Failure and abstention model

| Input | Outcome |
| :--- | :--- |
| empty mask | a contour with no ring; it rasterizes empty at every size; SDF `+4` everywhere |
| all foreground | one outer ring along the raster border; SDF `-0.5` on the border, `-4` four pixels in |
| diagonal self touch | one ring through the shared corner twice (tested both diagonals) |
| enclosed background touching diagonally | two separate holes |
| mask not square | `Contour.of` returns `SIZE_UNSUPPORTED` |
| `n` outside `[1, 64]` | `rasterize` and `SignedDistanceField.of` return `SIZE_UNSUPPORTED` |
| vertices not corners of an `n x n` raster | `BELOW_GRID_RESOLUTION`: a center could lie on an edge |
| zero area, non rectilinear, non turning, misoriented or misstarted ring | `Contour.Ring` throws `IllegalArgumentException` |
| crossing, overlapping, misordered, unassigned or 4 connected style rings | `Contour` throws `IllegalArgumentException`: they are not the contour of any mask |

A `Contour` value is always the canonical contour of some mask, so no operation ever meets an ambiguous contour.

## Algorithm and data structures

- **Tracing** (`O(N²)`): one pass marks outgoing edge directions as 4 bit masks in a `byte` array over the
  `(N + 1)²` corners; an 8 connected labelling (explicit `int` stack, no recursion) assigns each ring to its component;
  one walk follows each unit edge once; rings are sorted by start vertex (`R log R`, at most `N² / 2` rings for a
  checkerboard). Working memory is about 17 KiB at 64x64, plus the rings.
- **Validation** (`O(64 · V + N²)`): the constructor finds the smallest raster whose corners hold every vertex, fills
  and retraces there. `Contour.of` pays this twice (trace, then validate); that is the price of the "every value is
  valid" guarantee (JMH numbers below).
- **Fill** (`O(N² + E)`): a per row difference array over the vertical edges, winding `> 0` is foreground.
- **SDF** (`O(N² + Σ (len + 8) · 8)` instead of the reference's `O(N² · E)`): every segment lowers the squared
  distance only of the centers within the `4 px` band around it, because any farther center is clamped anyway. Squared
  distances are exact `int`s in half pixel units, so the minimum is exact and one `StrictMath.sqrt` per sample gives the
  brute force value bit for bit. The field stores `8 · N²` bytes (32 KiB at 64x64).
- **Exact grid test**: a vertex `v` is a corner at size `n` when `(double) k / n == v` for `k = round(v · n)`. The
  obvious `v · n == k` fails for `n = 49`, where `(1 / 49) · 49` rounds to `0.9999999999999999`; a test pins it.

## Results (every split, lossless)

Workload: the 72 mask ids of `visual-fixtures/1` at 32 and 64, regenerated and hash checked by the corpus loader.

| Split | Masks | H-G2 holds | Contour mismatched px | x2 mismatched px | SDF sign mismatched px | Zero samples | Max SDF error px | Topology violations |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| train | 84 | 84 | 0 | 0 | 0 | 0 | 0 | 0 |
| validation | 30 | 30 | 0 | 0 | 0 | 0 | 0 | 0 |
| test | 30 | 30 | 0 | 0 | 0 | 0 | 0 | 0 |

"x2" re rasterizes the 32 px contours at 64 and samples their field there, against the mask upsampled by two (the
resolution check). The test split is read only for these lossless checks, which select nothing (Section 8.10); the
lossy baselines below never touch it.

## Mask versus contour versus SDF versus polygon (train and validation, mean bytes on the same masks)

| Group | Size | Masks | Packed mask | Contour | DP polygon | SDF doubles | SDF 8 bit | DP IoU (min) | DP Hausdorff px (max) | DP topology violations | 8 bit SDF max error px |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| positive | 32 | 19 | 128 | 68.9 | 56.5 | 8192 | 1024 | 1.0000 | 0.000 | 0 | 0.0270 |
| positive | 64 | 19 | 512 | 131.1 | 104.9 | 32768 | 4096 | 1.0000 | 0.000 | 0 | 0.0270 |
| composite | 32 | 19 | 128 | 83.8 | 68.0 | 8192 | 1024 | 1.0000 | 0.000 | 0 | 0.0270 |
| composite | 64 | 19 | 512 | 149.9 | 114.9 | 32768 | 4096 | 1.0000 | 0.000 | 0 | 0.0270 |
| negative | 32 | 11 | 128 | 831.6 | 780.4 | 8192 | 1024 | 1.0000 | 0.000 | 0 | 0.0270 |
| negative | 64 | 11 | 512 | 3264.2 | 3052.5 | 32768 | 4096 | 1.0000 | 0.000 | 0 | 0.0270 |
| ambiguous | 32 | 8 | 128 | 107.3 | 86.3 | 8192 | 1024 | 1.0000 | 0.000 | 0 | 0.0270 |
| ambiguous | 64 | 8 | 512 | 204.3 | 154.8 | 32768 | 4096 | 1.0000 | 0.000 | 0 | 0.0270 |

Layouts: packed mask `ceil(N² / 8)` (no metadata beyond the size); contour in Section 12's polygon layout without
simplification, `4 + Σ (2 + 2 V)` (header with ring count, flags and size, then per ring a vertex count and one byte
per coordinate); DP polygon the same layout after Douglas Peucker at `ε = 0.5 px`; SDF doubles `8 N²`; SDF 8 bit
`round(d · 16)` per sample, error bound `1/32 px`, sign always kept (`|d| >= 0.5`). Bytes are reported, never gated.

Reading the table:

- For shapes, the contour is smaller than the packed mask (about a quarter of it at 64 px, a half to five sixths at
  32 px) and Douglas Peucker trims another 15 to 25 percent. For noise (the negative group holds the checkerboard and random noise ids, with up to 1922
  holes at 64), the contour is up to forty times larger than the mask: a contour pays per boundary vertex, a mask per
  pixel.
- The sampled SDF is the most expensive lossless form by far (64 bits per pixel against 1), and the 8 bit field still
  costs 8 bits per pixel. The SDF buys distances, not storage; storing it only makes sense when a consumer needs the
  distances themselves.
- The Douglas Peucker polygon at `ε = 0.5 px` re rasterized to the exact mask on every train and validation fixture.
  In development, 40 000 seeded random masks (ellipses, unions and differences of up to six ellipses, 4 to 64 px)
  showed no difference either, and `ContourEvaluationTest` pins 300 of them. This is an observation, not a proof: no
  argument here shows that a dropped corner never moves a center across the simplified edge.

## Latency and allocation

Wall clock in the runner (`System.nanoTime()`, one run per mask, second pass warm), median and max over the 72 masks
of a size:

| Size | `Contour.of` µs | `rasterize` µs | `SignedDistanceField.of` µs |
| ---: | :--- | :--- | :--- |
| 32 | 32.0, 313.9 | 1.7, 25.0 | 10.5, 240.9 |
| 64 | 87.1, 2017.6 | 5.2, 107.7 | 28.2, 1010.1 |

JMH (`ContourBenchmark`, 2 forks, 5 warm up and 5 measurement iterations of 1 s, average time, 1 thread,
`-prof gc`; `trace` is `Contour.of` including the constructor's validation, `field` is `SignedDistanceField.of`):

| Size | Workload | Operation | Time µs/op (± 99.9%) | Allocation KiB/op (± 99.9%) |
| ---: | :--- | :--- | ---: | ---: |
| 32 | circle | `trace` | 44.7 ± 13.8 | 56.1 ± 0.0 |
| 32 | ring | `trace` | 37.9 ± 10.0 | 62.4 ± 0.0 |
| 32 | noise | `trace` | 101.6 ± 27.2 | 236.3 ± 0.0 |
| 64 | circle | `trace` | 167.5 ± 56.9 | 186.4 ± 0.0 |
| 64 | ring | `trace` | 124.7 ± 28.6 | 198.3 ± 0.0 |
| 64 | noise | `trace` | 521.3 ± 24.6 | 671.0 ± 0.0 |
| 32 | circle | `rasterize` | 2.0 ± 0.4 | 4.9 ± 0.0 |
| 32 | ring | `rasterize` | 2.0 ± 0.2 | 5.2 ± 0.0 |
| 32 | noise | `rasterize` | 9.0 ± 2.0 | 11.4 ± 0.0 |
| 64 | circle | `rasterize` | 7.6 ± 3.7 | 17.9 ± 0.0 |
| 64 | ring | `rasterize` | 8.5 ± 2.1 | 18.5 ± 0.0 |
| 64 | noise | `rasterize` | 40.6 ± 10.8 | 46.0 ± 0.0 |
| 32 | circle | `field` | 12.6 ± 1.1 | 17.0 ± 0.0 |
| 32 | ring | `field` | 26.8 ± 14.9 | 17.3 ± 0.0 |
| 32 | noise | `field` | 141.5 ± 56.2 | 23.4 ± 0.0 |
| 64 | circle | `field` | 58.6 ± 22.4 | 65.9 ± 0.0 |
| 64 | ring | `field` | 43.4 ± 3.0 | 66.5 ± 0.0 |
| 64 | noise | `field` | 450.8 ± 15.0 | 94.1 ± 0.0 |

The run shared a laptop CPU with no frequency pinning, so read the times as orders of magnitude. Every operation is
under a millisecond at 64x64, noise included. Allocation is dominated by bounded arrays: the field's `8 N²` byte
output plus an `int` per sample and the fill's mask (about 66 KiB at 64); tracing pays for the corner and label arrays,
the ring objects, and the validation's second trace, so it roughly doubles with the constructor check. Noise is the
worst case because it has the most rings and edges. Contract Section 9.2 sets no budget for these operations; nothing
here gates. Raw JSON: `monada-neuron-evaluation/build/reports/jmh/contour-sdf.json` (build output, not committed).

## Negative results and limits

- **No smoothing, by construction.** The SDF here is exact at pixel centers and its sign comes from the contour fill,
  so it cannot smooth away a one pixel line or a narrow gap. The risk named by the issue appears only when a field is
  resampled, interpolated or quantized coarsely before thresholding; this issue does none of that, and the 8 bit field
  keeps every sign because the smallest magnitude is `0.5 px`.
- **The band hides distance.** Beyond `4 px` every sample is `±4`; the field says nothing about how far the nearest
  boundary is, so it cannot answer medial axis or thickness questions for anything wider than 8 px.
- **Noise is expensive.** A contour of random noise is far larger than the mask (`m-neg-09` at 64: 1 component, 1922
  holes, 20 234 bytes against 512).
- **Double validation cost.** `Contour.of` traces twice (once to build, once in the constructor's check); the JMH
  `trace` numbers include it.
- **Square rasters only.** Contour vertices are corners divided by one `N`; rectangular masks are `SIZE_UNSUPPORTED`.

## Reproduction

```bash
# H-G2 on every split and the baselines, written under
# monada-neuron-evaluation/build/visual-contour-sdf/ (exit status 0 when H-G2 holds and the run is deterministic)
./gradlew :monada-neuron-evaluation:runContourEvaluation

# The H-G2 test and the unit tests, also part of ./gradlew test
./gradlew :monada-neuron-evaluation:test --tests 'monada.neuron.evaluation.geometry.ContourEvaluationTest'
./gradlew :test --tests 'monada.neuron.visual.ContourTest' --tests 'monada.neuron.visual.SignedDistanceFieldTest'

# JMH latency and allocation (JMH writes the JSON relative to the module directory and does not create it)
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='ContourBenchmark -prof gc -rf json -rff build/reports/jmh/contour-sdf.json'
```

## Report fields (contract Section 13)

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`; the runner's per mask tables name each id and split; H-G2 on every split, baselines on train and validation |
| Seeds | none drawn by the views; the fixture seeds are those of `visual-fixtures/1`; test seeds `7`, `31`, `145`, `1450`, `4506`, `14506` |
| Arms and selection | not applicable: nothing is selected, no threshold is tuned |
| Thresholds and sources | Section 9.2: contour re rasterization exact, SDF sign exact, SDF versus brute force `1e-9 px`; band `4.0` from Section 4.6; `ε = 0.5 px` from Section 12 |
| Pose error statistics | not applicable (no pose is fitted) |
| JDK | Eclipse Adoptium `27.0.1.1+4` |
| OS and architecture | Linux `7.3.6-300.fc45.x86_64`, `amd64` |
| CPU model | AMD Ryzen 7 7730U with Radeon Graphics |
| Available processors | 16 (single threaded) |
| Heap and GC | max heap 8241807360 bytes, default collector; JVM arguments `--add-modules=jdk.incubator.vector -Dfile.encoding=UTF-8 -Duser.country=US -Duser.language=en -Duser.variant` |
| JMH settings | above |
| `cwebp` version | not used |
| Neuron commit | `db4b3c7-dirty` (the uncommitted change of issue #145 on top of `db4b3c7`) |
| Determinism | exact: `cea34095b88b71195013ca646058fa5718994a9a7209f2c06ec48128b8b1377e` (SHA-256 of every label, ring and vertex count, contour vertex, hole flag, SDF sample, lossless measurement and lossy baseline with its polygon raster: everything `report.md` prints) from two fresh JVM runs and from two evaluations within each run; `ContourEvaluationTest` repeats the in JVM check |
| Negative results | the section above |
