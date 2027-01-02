# Geometry and Color Composition, Gate V5 Evidence (Issue #150)

## Question

Contract `visual-geometry/1` asks issue #150 for one thing at gate V5: does hypothesis H-C1 hold on the validation
split? H-C1 says that eight instances render from one geometry by reference, without a copy of the geometry per
instance, and match direct mask filling. V5 also has two footprint conditions from Section 9.2: `Compositor.render`
allocates no more than its four output planes plus `1 KiB` per call, and no latency budget is overrun 10 times.

**Short answer.** Everything the compositor owes holds. H-C1 as a whole does **not** hold on validation, because
three results of the primitive fitter (#144) miss their rows. So V5 is not passed on this evidence. Nothing was tuned
to change that, and the test split was not scored.

| Part | Result |
| :--- | :--- |
| Gold layer replay, all eight shape render ids at 32 and 64 | holds, 16 of 16 rows, largest byte error `0` |
| H-C1: one geometry object behind the eight instances | holds, 5 of 5 ids |
| H-C1: one compositor call equals direct mask filling | holds, 10 of 10 rows, byte identical |
| H-C1: allocation budget of `Compositor.render` | holds, 56 of 56 JMH rows and 12 of 12 runner checks |
| H-C1: reuse oracle of Section 11.3 | **FAILS**, 3 of 5 ids pass; `m-cmp-02` and `m-cmp-21` fail |
| H-C1: fitted layers of the shape render ids | **FAILS**, 3 of 4 rows pass; `c-shp-01` at 64 fails |
| Negative controls | all three detected, and the allocation control lands over the budget |
| 10x latency bound, four budgets | no overrun |

**Scope.** Synthetic fixtures of `visual-fixtures/1` at 32x32 and 64x64. This is rendering of analytic shapes with
given fills. It is not learned image generation and supports no statement about it. The synthetic numbers of
`docs/benchmarks/numerical-kernel.md` are background only and are not used here.

## The approved reading of H-C1

The contract words H-C1 for the test split (Section 11.3). For validation the maintainer approved this reading on
2026-12-12 ([answer on #150](https://github.com/stevdrey/monada-neuron/issues/150#issuecomment-7662174285)), with
identity by reference, absolute poses, explicit counts and negative controls added:

- **(a) Reuse.** Each validation composite id (`m-cmp-02`, `m-cmp-12`, `m-cmp-21`, `m-cmp-23`, `m-cmp-24`) is fitted
  once at 64 with its annotation. Fitting at 64 is a choice of spec 0017: the larger render gives the fitter the most
  pixels, and one fit serves both sizes. Eight instances are built by reference on the fitted canonical geometry, one
  per non circle pose of Section 8.4. The pose is the absolute gold pose, not the pose the fitter returned. Each
  instance, rendered alone at 32 and 64, is scored against the gold render of the id's gold geometry at the same pose
  with the composite row of Section 9.2 (IoU `>= 0.95`, mean boundary `<= 0.5 px`, Hausdorff `<= 1.5 px`). A render
  under `8` px of extent is scored and not gated.
- **(b) One call.** The accepted instances are drawn in one `Compositor.render` call and must equal `DirectMaskFill`
  byte for byte. `DirectMaskFill` keeps one mask per layer and never calls `Compositor`.
- **(c) Color.** For the validation shape render ids (`c-shp-01`, `c-shp-04`) each layer is fitted from its own
  coverage mask and composed with its gold fill, by the combined arm row of Section 9.2.

The allocation question was settled by the maintainer's answers of
[2026-12-12](https://github.com/stevdrey/monada-neuron/issues/150#issuecomment-7662174609) and
[2026-12-14](https://github.com/stevdrey/monada-neuron/issues/150#issuecomment-7691197835) and by ADR 0054: every
byte the JDK allocates inside the call counts, and the budget stays at the planes plus `1 KiB`.

## Workload

- **Runner.** `CompositionRunner` reads the committed manifest. The gold layer replay reads every split, which
  Section 8.10 allows for lossless checks on gold values. Everything fitted reads validation only.
- **Benchmark.** `CompositorBenchmark` at 64x64, output `ColorSpace.SRGB`. Layer `k` sits at
  `tx = -0.3 + 0.6 * ((37 k) mod 100) / 99`, the same with `61` for `ty`, scale `0.25`, and rotation `1 + k / 256`
  radians when rotated. Fills come from a fixed palette of eight colors; `alpha` uses alpha `0.5`; `texture` is one
  shared gradient image.
  - `render`: 1, 10, 100 or 256 layers on one shared circle.
  - `renderScene`: `eightPoses` (the two squares composite at the eight contract poses), `turnedSquares` (256
    layers on a composite of two turned squares), `unsorted` (256 layers handed over in reverse ordinal order) and
    `mixedKinds` (256 layers over four geometries of different kinds).
  - `directMaskFill` and `geometryCopyPerLayer`: the unrotated `render` workloads, as baselines.
  - `lifecycle`: 8 or 256 rotated flat layers on the turned squares, from canonicalizing to the last render.
  - `outputPlanes`: four `new double[4096]`. `maskIou`: one `GeometryMetrics.iou` of two 64x64 masks.
- **Profiles.** `fitted` runs 80 fits of the primitive fitter in the trial setup before the layers are built,
  because the trigonometry scratch of the JDK was first seen in a JVM where the fitter had run (ADR 0054). `clean`
  does not. `lifecycle` always runs after fitting, because preparation is where the trigonometry now happens.
- **Paths not reached.** Sizes other than 64 in the benchmark, output `ColorSpace.LINEAR`, more than 256 layers,
  rejected renders, several threads, and any fitted layer of the test split.

## Commands

```bash
./gradlew :monada-neuron-evaluation:runCompositionEvaluation        # twice, in fresh JVMs
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='CompositorBenchmark -prof gc -rf json -rff build/reports/jmh/compositor.json'
java --add-modules jdk.incubator.vector \
  -cp monada-neuron-evaluation/build/classes/java/main:monada-neuron-evaluation/build/resources/main:build/classes/java/main \
  monada.neuron.evaluation.composition.LayerFootprint               # twice
```

The runner exits `1` here, by design, because H-C1 does not hold. Raw output is under
`monada-neuron-evaluation/build/visual-composition/` and `build/reports/jmh/compositor.json` (build output, not
committed).

## Environment

| Field | Value |
| :--- | :--- |
| Captured (UTC) | 2026-12-20T14:13:44Z |
| Repository | /Users/aaronchock/Java/monada-neuron at 5138a9a97ee5fd11708c0caa379afdaedf00d0b2 (the changes are local files that are never committed: `AGENTS.md` notes and scratch folders; no source file differed from the commit) |
| OS | Darwin 27.3.0 arm64 |
| CPU | Apple M2 Pro |
| Logical CPUs | 10 |
| SIMD features | neon |
| Memory | 16.0 GiB total |
| Load average | 3.68 3.22 3.00 (1, 5, 15 min) |
| JDK | Eclipse Adoptium, OpenJDK 64-Bit Server VM, 27.0.1.1+4 |
| Java executable | /Users/aaronchock/.sdkman/candidates/java/27.0.1.1-tem/bin/java |
| Vector API preferred species | Species[double, 2, S_128_BIT], 2 double lanes |
| JAVA_TOOL_OPTIONS | none |
| JDK_JAVA_OPTIONS | none |
| Heap and GC | defaults: G1, maximum heap 4 GiB, compressed references on, compact object headers on |
| JVM flags | `--add-modules=jdk.incubator.vector -Dfile.encoding=UTF-8`, nothing else |
| JMH | 1.37, average time, 2 forks, 5 warm up and 5 measurement iterations of 1 s, 1 thread, `-prof gc` |
| `cwebp` | not run here; WebP bytes are the frozen manifest columns |
| Neuron commit | runner and benchmark: `5138a9a97ee5fd11708c0caa379afdaedf00d0b2`. `LayerFootprint`: `d2d3249`, which changes only that tool. A later commit moves the body of the `lifecycle` arm into a method that takes a sink, so its smoke test needs no JMH `Blackhole`; `lifecycle` was not measured again and gates nothing |

The benchmark took 1 h 38 min on a laptop that was in use, with no frequency pinning. The load average was 3.7 at
the start and 1.9 at the end. Read the times as orders of magnitude. The allocation numbers do not depend on load.

## Results of the runner

Determinism: two runs in fresh JVMs wrote identical files, digest
`bcb92aea4856f62d8a2f8ad81c8b9048b24c66e025a7be62d9295fd59b4a5a70`. The per fixture tables, with every pose of every
id, representation bytes and the supersampled error, are in `build/visual-composition/report.md`.

### Gold layer replay (Section 9.2, composition versus direct mask fill)

| Id | Size | Fills | Layers | Coverage IoU 1.0 | Max byte error | Allowed | Result |
| :--- | ---: | :--- | ---: | :---: | ---: | ---: | :---: |
| `c-shp-01` | 32 | flat | 3 | yes | 0 | 0 | pass |
| `c-shp-01` | 64 | flat | 3 | yes | 0 | 0 | pass |
| `c-shp-02` | 32 | flat | 1 | yes | 0 | 0 | pass |
| `c-shp-02` | 64 | flat | 1 | yes | 0 | 0 | pass |
| `c-shp-03` | 32 | textured | 1 | yes | 0 | 1 | pass |
| `c-shp-03` | 64 | textured | 1 | yes | 0 | 1 | pass |
| `c-shp-04` | 32 | flat | 1 | yes | 0 | 0 | pass |
| `c-shp-04` | 64 | flat | 1 | yes | 0 | 0 | pass |
| `c-shp-05` | 32 | blended | 2 | yes | 0 | 1 | pass |
| `c-shp-05` | 64 | blended | 2 | yes | 0 | 1 | pass |
| `c-shp-06` | 32 | flat | 2 | yes | 0 | 0 | pass |
| `c-shp-06` | 64 | flat | 2 | yes | 0 | 0 | pass |
| `c-shp-07` | 32 | textured | 1 | yes | 0 | 1 | pass |
| `c-shp-07` | 64 | textured | 1 | yes | 0 | 1 | pass |
| `c-shp-08` | 32 | flat | 2 | yes | 0 | 0 | pass |
| `c-shp-08` | 64 | flat | 2 | yes | 0 | 0 | pass |

### H-C1 (a): reuse oracle on validation

| Id | Fit | One geometry object | Attempted | Accepted | Gated | Gated passing | Result |
| :--- | :--- | :---: | ---: | ---: | ---: | ---: | :---: |
| `m-cmp-02` | composite | yes | 16 | 16 | 15 | 0 | FAIL |
| `m-cmp-12` | composite | yes | 16 | 16 | 15 | 15 | pass |
| `m-cmp-21` | composite | yes | 16 | 16 | 15 | 10 | FAIL |
| `m-cmp-23` | composite | yes | 16 | 16 | 15 | 15 | pass |
| `m-cmp-24` | composite | yes | 16 | 16 | 15 | 15 | pass |

The gated rows that miss:

| Id | Pose | Size | Accepted | Gated | IoU | Mean bnd px | Hausdorff px | Meets the row |
| :--- | ---: | ---: | :---: | :---: | ---: | ---: | ---: | :---: |
| `m-cmp-02` | 1 | 32 | yes | yes | 0.8293 | 0.855 | 2.236 | NO |
| `m-cmp-02` | 2 | 32 | yes | yes | 0.8524 | 0.741 | 2.236 | NO |
| `m-cmp-02` | 3 | 32 | yes | yes | 0.7708 | 0.680 | 1.414 | NO |
| `m-cmp-02` | 4 | 32 | yes | no | 0.8148 | 0.310 | 1.000 | NO |
| `m-cmp-02` | 5 | 32 | yes | yes | 0.8275 | 0.845 | 3.000 | NO |
| `m-cmp-02` | 6 | 32 | yes | yes | 0.8320 | 0.833 | 2.236 | NO |
| `m-cmp-02` | 7 | 32 | yes | yes | 0.8191 | 0.533 | 1.000 | NO |
| `m-cmp-02` | 8 | 32 | yes | yes | 0.9183 | 0.322 | 1.414 | NO |
| `m-cmp-02` | 1 | 64 | yes | yes | 0.8279 | 1.686 | 5.000 | NO |
| `m-cmp-02` | 2 | 64 | yes | yes | 0.8521 | 1.452 | 4.243 | NO |
| `m-cmp-02` | 3 | 64 | yes | yes | 0.8293 | 0.855 | 2.236 | NO |
| `m-cmp-02` | 4 | 64 | yes | yes | 0.7708 | 0.680 | 1.414 | NO |
| `m-cmp-02` | 5 | 64 | yes | yes | 0.8281 | 1.692 | 4.472 | NO |
| `m-cmp-02` | 6 | 64 | yes | yes | 0.8249 | 1.715 | 4.472 | NO |
| `m-cmp-02` | 7 | 64 | yes | yes | 0.8167 | 0.931 | 2.236 | NO |
| `m-cmp-02` | 8 | 64 | yes | yes | 0.9173 | 0.659 | 3.162 | NO |
| `m-cmp-21` | 1 | 32 | yes | yes | 0.9091 | 0.294 | 2.000 | NO |
| `m-cmp-21` | 8 | 32 | yes | yes | 0.9057 | 0.278 | 1.000 | NO |
| `m-cmp-21` | 3 | 64 | yes | yes | 0.9091 | 0.294 | 2.000 | NO |
| `m-cmp-21` | 6 | 64 | yes | yes | 0.9677 | 0.244 | 2.236 | NO |
| `m-cmp-21` | 8 | 64 | yes | yes | 0.9799 | 0.080 | 2.000 | NO |

Pose 4 at 32 has 6 px of extent, so it is never gated; that is why 15 of 16 are gated. No render was skipped.

**Why the two ids fail.** Both causes are in the fitted geometry. The compositor draws what it is given.

- `m-cmp-02` is the duck at pose 2. Section 8.4 places it so that the beak is clipped at the right edge by `0.075`.
  The fitter sees the clipped mask and returns the canonical form of the clipped shape. At 64 it returns
  `circle(2989,1052,991), triangle(3771,303,4096,1657,2744,1981), circle(1634,2401,1634)` on the `1/4096` grid where
  the gold is `circle(2731,1130,894), triangle(3351,1005,4096,1750,3351,1750), circle(1489,2371,1489)`. Placed at
  the eight prescribed poses (poses 2 and 8 both clip) it cannot match the gold shape: IoU `0.77` to `0.92` on all
  15 gated rows.
- `m-cmp-21` at 64 is fitted with the middle square as `square(2048,2048,855,6430)` where the gold is
  `square(2048,2048,819,0)`: a little larger and turned. 10 of 15 gated rows still pass; five miss, on IoU at the
  small renders and on Hausdorff (`2.0` to `2.2 px` against `1.5`) at the large ones.

### H-C1 (b): one call against direct mask filling

All 10 rows (five ids at two sizes, eight layers each) are byte identical to `DirectMaskFill`, and each call is
inside the allocation budget. This includes the two ids whose geometry misses the oracle: the compositor and the
reference agree on whatever geometry they get.

### H-C1 (c): fitted layers of the shape render ids

| Id | Size | Agreeing pixels | Max byte error on them | Allowed | PSNR dB, all pixels | Max alpha byte error | Result |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
| `c-shp-01` | 32 | 1018 of 1024 | 0 | 0 | 25.58 | 255 | pass |
| `c-shp-01` | 64 | 4051 of 4096 | 0 | 0 | 23.01 | 255 | FAIL |
| `c-shp-04` | 32 | 1024 of 1024 | 0 | 0 | 100.00 | 0 | pass |
| `c-shp-04` | 64 | 4096 of 4096 | 0 | 0 | 100.00 | 0 | pass |

| Id | Size | Layer | Role | Gated | Outcome | IoU | Mean bnd px | Hausdorff px | Pose error (px, scale, deg) | Result |
| :--- | ---: | ---: | :--- | :---: | :--- | ---: | ---: | ---: | :--- | :---: |
| `c-shp-01` | 32 | 0 | fitted | yes | circle | 1.0000 | 0.000 | 0.000 | 0.039 px, 1.0027, 0.000 deg | pass |
| `c-shp-01` | 32 | 1 | fitted | yes | circle | 1.0000 | 0.000 | 0.000 | 0.030 px, 1.0063, 0.000 deg | pass |
| `c-shp-01` | 32 | 2 | fitted | no | abstain AMBIGUOUS | - | - | - | - | reported |
| `c-shp-01` | 64 | 0 | fitted | yes | circle | 1.0000 | 0.000 | 0.000 | 0.019 px, 0.9997, 0.000 deg | pass |
| `c-shp-01` | 64 | 1 | fitted | yes | circle | 1.0000 | 0.000 | 0.000 | 0.030 px, 0.9981, 0.000 deg | pass |
| `c-shp-01` | 64 | 2 | fitted | yes | abstain AMBIGUOUS | - | - | - | - | FAIL |
| `c-shp-04` | 32 | 0 | fitted | yes | triangle | 1.0000 | 0.000 | 0.000 | 0.026 px, 0.9987, 0.313 deg | pass |
| `c-shp-04` | 64 | 0 | fitted | yes | triangle | 1.0000 | 0.000 | 0.000 | 0.009 px, 1.0000, 0.000 deg | pass |

**Why `c-shp-01` at 64 fails.** The beak layer has 12.3 px of extent at 64, so it is gated. The fitter abstains on
it with `AMBIGUOUS`: the catalogue triangles `T2` and `T3` both reach score `1.0` on that mask. A gated layer that
abstains fails its id (Section 9.2). At 32 the beak is under `8` px, so the same abstention is reported and not
gated. On the pixels that agree the composed bytes equal the stored bytes at both sizes, error `0`.

### Negative controls

| Control | Check | Result |
| :--- | :--- | :--- |
| two equal geometries from two fits, alternating over the eight instances | reuse | detected |
| the instance at pose 1, size 64, moved by 4 px in x against an unmoved gold render | geometry row | detected |
| ordinal 8 - p for the compositor, the reference filled from the unchanged list, size 64 | byte comparison | detected |

## Results of the benchmark

Times are JMH scores, the mean over both forks, with the 99.9% error. Bytes are `gc.alloc.rate.norm`. JMH does not
print operations per iteration in this mode; it is about `1 s` divided by the time, from about 60,000 calls for one
layer down to about 110 for the slowest row.

### The output planes

`outputPlanes` allocates `131,136.015 ± 0.001` bytes per call: four arrays of `32,784` bytes, which is `4096 * 8`
bytes of samples plus a `16` byte array header. The budget is therefore `131,136 + 1,024 = 132,160` bytes.

### Render allocation and time, both profiles (gates V5)

| layers | fill | pose | profile | Time µs | ± | Bytes per call | ± | Over the planes | Budget |
| :--- | :--- | :--- | :--- | ---: | ---: | ---: | ---: | ---: | :---: |
| 1 | flat | unrotated | clean | 18.88 | 0.51 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | flat | unrotated | fitted | 16.52 | 0.23 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | flat | rotated | clean | 18.45 | 0.22 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | flat | rotated | fitted | 16.41 | 0.50 | 131,328.1 | 0.0 | 192.1 | pass |
| 10 | flat | unrotated | clean | 129.71 | 21.17 | 131,328.8 | 0.1 | 192.8 | pass |
| 10 | flat | unrotated | fitted | 163.52 | 14.10 | 131,329.0 | 0.1 | 193.0 | pass |
| 10 | flat | rotated | clean | 129.45 | 1.97 | 131,328.8 | 0.0 | 192.8 | pass |
| 10 | flat | rotated | fitted | 169.72 | 4.90 | 131,329.1 | 0.0 | 193.1 | pass |
| 100 | flat | unrotated | clean | 889.36 | 41.02 | 131,333.7 | 0.3 | 197.6 | pass |
| 100 | flat | unrotated | fitted | 1,367.95 | 39.15 | 131,336.9 | 0.6 | 200.9 | pass |
| 100 | flat | rotated | clean | 1,016.19 | 30.21 | 131,334.6 | 0.3 | 198.6 | pass |
| 100 | flat | rotated | fitted | 1,465.29 | 33.39 | 131,337.7 | 0.6 | 201.7 | pass |
| 256 | flat | unrotated | clean | 2,149.96 | 90.84 | 131,341.7 | 0.6 | 205.7 | pass |
| 256 | flat | unrotated | fitted | 3,343.46 | 69.45 | 131,349.3 | 0.4 | 213.3 | pass |
| 256 | flat | rotated | clean | 2,467.00 | 21.49 | 131,343.7 | 0.1 | 207.7 | pass |
| 256 | flat | rotated | fitted | 3,580.06 | 100.06 | 131,350.8 | 0.6 | 214.8 | pass |
| 1 | alpha | unrotated | clean | 18.68 | 0.43 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | alpha | unrotated | fitted | 17.44 | 2.32 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | alpha | rotated | clean | 18.86 | 0.47 | 131,328.1 | 0.0 | 192.1 | pass |
| 1 | alpha | rotated | fitted | 16.42 | 0.47 | 131,328.1 | 0.0 | 192.1 | pass |
| 10 | alpha | unrotated | clean | 136.98 | 1.06 | 131,328.9 | 0.0 | 192.9 | pass |
| 10 | alpha | unrotated | fitted | 178.96 | 3.59 | 131,329.1 | 0.0 | 193.1 | pass |
| 10 | alpha | rotated | clean | 145.14 | 0.61 | 131,328.9 | 0.0 | 192.9 | pass |
| 10 | alpha | rotated | fitted | 199.91 | 23.96 | 131,329.3 | 0.1 | 193.3 | pass |
| 100 | alpha | unrotated | clean | 1,022.48 | 17.22 | 131,334.6 | 0.3 | 198.6 | pass |
| 100 | alpha | unrotated | fitted | 1,489.78 | 26.46 | 131,337.7 | 0.6 | 201.6 | pass |
| 100 | alpha | rotated | clean | 1,151.55 | 19.98 | 131,335.5 | 0.3 | 199.4 | pass |
| 100 | alpha | rotated | fitted | 1,606.98 | 34.57 | 131,338.4 | 0.7 | 202.4 | pass |
| 256 | alpha | unrotated | clean | 2,214.17 | 101.18 | 131,342.1 | 0.6 | 206.1 | pass |
| 256 | alpha | unrotated | fitted | 3,566.57 | 34.67 | 131,350.7 | 0.3 | 214.7 | pass |
| 256 | alpha | rotated | clean | 2,640.44 | 68.20 | 131,344.8 | 0.4 | 208.8 | pass |
| 256 | alpha | rotated | fitted | 3,748.54 | 29.32 | 131,351.9 | 0.2 | 215.8 | pass |
| 1 | texture | unrotated | clean | 58.89 | 1.59 | 131,328.4 | 0.0 | 192.4 | pass |
| 1 | texture | unrotated | fitted | 59.33 | 1.33 | 131,328.4 | 0.0 | 192.4 | pass |
| 1 | texture | rotated | clean | 58.50 | 0.96 | 131,328.4 | 0.0 | 192.4 | pass |
| 1 | texture | rotated | fitted | 60.70 | 2.02 | 131,328.4 | 0.0 | 192.4 | pass |
| 10 | texture | unrotated | clean | 466.09 | 6.30 | 131,331.0 | 0.0 | 195.0 | pass |
| 10 | texture | unrotated | fitted | 468.98 | 11.25 | 131,331.0 | 0.1 | 195.0 | pass |
| 10 | texture | rotated | clean | 473.78 | 12.00 | 131,331.0 | 0.1 | 195.0 | pass |
| 10 | texture | rotated | fitted | 474.94 | 4.43 | 131,331.0 | 0.0 | 195.0 | pass |
| 100 | texture | unrotated | clean | 3,489.74 | 48.23 | 131,350.2 | 0.3 | 214.2 | pass |
| 100 | texture | unrotated | fitted | 3,598.89 | 106.36 | 131,350.9 | 0.7 | 214.9 | pass |
| 100 | texture | rotated | clean | 3,823.38 | 307.00 | 131,351.9 | 0.9 | 215.9 | pass |
| 100 | texture | rotated | fitted | 3,875.06 | 132.51 | 131,352.6 | 0.9 | 216.6 | pass |
| 256 | texture | unrotated | clean | 8,760.42 | 298.04 | 131,383.7 | 1.8 | 247.7 | pass |
| 256 | texture | unrotated | fitted | 8,702.90 | 80.71 | 131,383.3 | 0.5 | 247.3 | pass |
| 256 | texture | rotated | clean | 8,910.95 | 229.41 | 131,384.5 | 1.5 | 248.5 | pass |
| 256 | texture | rotated | fitted | 9,113.10 | 233.36 | 131,385.7 | 1.5 | 249.7 | pass |

| scene | profile | Time µs | ± | Bytes per call | ± | Over the planes | Budget |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | :---: |
| eightPoses | clean | 196.89 | 30.56 | 131,329.3 | 0.2 | 193.2 | pass |
| turnedSquares | clean | 2,872.84 | 17.42 | 131,346.3 | 0.1 | 210.3 | pass |
| unsorted | clean | 2,532.38 | 9.95 | 131,616.1 | 0.1 | 480.1 | pass |
| mixedKinds | clean | 3,720.97 | 49.64 | 131,351.7 | 0.3 | 215.7 | pass |
| eightPoses | fitted | 248.04 | 4.90 | 131,329.6 | 0.1 | 193.6 | pass |
| turnedSquares | fitted | 3,864.29 | 39.61 | 131,352.6 | 0.2 | 216.6 | pass |
| unsorted | fitted | 2,878.74 | 20.98 | 131,618.3 | 0.1 | 482.3 | pass |
| mixedKinds | fitted | 3,749.96 | 40.60 | 131,351.8 | 0.3 | 215.8 | pass |

All 56 rows are inside the budget. The largest is `unsorted` at `131,618` bytes, 482 over the planes: a list that is
not in ordinal order pays for one sorted index array. Every other row is between 192 and 250 bytes over the planes,
and the number does not grow with a geometry per layer. The `fitted` profile allocates at most 9 bytes more than
`clean`, so the trigonometry scratch does not come back inside `render`. It is slower on flat and alpha rows, up to
1.6 times at 256 layers; the cause is not measured.

### Baselines (reported, the copy arm is the allocation control)

`directMaskFill`:

| layers | fill | Time µs | ± | Bytes per call | ± | Against the budget |
| ---: | :--- | ---: | ---: | ---: | ---: | :--- |
| 1 | flat | 31.70 | 0.75 | 263,088.2 | 0.0 | over |
| 10 | flat | 168.72 | 5.63 | 268,353.1 | 0.0 | over |
| 100 | flat | 1,242.05 | 21.19 | 321,280.0 | 0.4 | over |
| 256 | flat | 2,995.57 | 49.68 | 413,019.2 | 0.5 | over |
| 1 | alpha | 30.70 | 0.19 | 263,088.2 | 0.0 | over |
| 10 | alpha | 180.79 | 1.61 | 268,353.2 | 0.0 | over |
| 100 | alpha | 1,366.35 | 13.44 | 321,280.8 | 0.4 | over |
| 256 | alpha | 3,254.02 | 409.97 | 413,020.9 | 2.6 | over |
| 1 | texture | 81.93 | 2.08 | 263,088.5 | 0.0 | over |
| 10 | texture | 516.40 | 11.04 | 268,355.3 | 0.1 | over |
| 100 | texture | 4,087.89 | 113.98 | 321,298.2 | 1.3 | over |
| 256 | texture | 9,979.54 | 283.92 | 413,063.4 | 1.7 | over |

`geometryCopyPerLayer`:

| layers | fill | Time µs | ± | Bytes per call | ± | Against the budget |
| ---: | :--- | ---: | ---: | ---: | ---: | :--- |
| 1 | flat | 21.57 | 0.52 | 132,168.1 | 0.0 | over |
| 10 | flat | 198.46 | 2.19 | 139,409.3 | 0.0 | over |
| 100 | flat | 1,681.90 | 7.45 | 211,778.8 | 0.2 | over |
| 256 | flat | 4,143.65 | 22.33 | 337,218.4 | 0.2 | over |
| 1 | alpha | 22.01 | 1.63 | 132,168.1 | 0.0 | over |
| 10 | alpha | 218.46 | 1.85 | 139,409.4 | 0.0 | over |
| 100 | alpha | 1,819.10 | 15.79 | 211,779.6 | 0.2 | over |
| 256 | alpha | 4,310.16 | 78.20 | 337,219.4 | 0.5 | over |
| 1 | texture | 66.42 | 0.98 | 132,152.4 | 0.0 | inside |
| 10 | texture | 539.10 | 14.28 | 139,251.4 | 0.1 | over |
| 100 | texture | 4,344.21 | 122.32 | 210,195.6 | 0.8 | over |
| 256 | texture | 10,875.00 | 291.19 | 333,165.0 | 1.9 | over |

The control works: at 256 layers a geometry canonicalized per layer allocates `333,165` to `337,219` bytes, about
`800` bytes per layer over the shared rows, far over the budget. With one textured layer the copy is 8 bytes inside
the budget; the control is defined at 256 layers. `DirectMaskFill` keeps a mask per layer and is over the budget at
every size, and it is 1.1 to 1.7 times slower than `render`.

### Lifecycle (reported, never gated; always after fitting)

One call covers everything from canonicalizing to the last render. `once` renders one time, the other phases 100
times. `With` changes poses through `Layer.withInstance`, `New` through `new Layer(...)`.

| layers | geometry | phase | Time µs | ± | Bytes per call | ± |
| ---: | :--- | :--- | ---: | ---: | ---: | ---: |
| 8 | shared | prepare | 26.5 | 0.3 | 4,104 | 0 |
| 8 | shared | once | 152.9 | 3.3 | 135,433 | 0 |
| 8 | shared | repeated | 12,725.6 | 170.3 | 13,137,399 | 37 |
| 8 | shared | movingWith | 13,818.7 | 1,609.5 | 13,213,441 | 36 |
| 8 | shared | movingNew | 13,500.3 | 167.0 | 13,264,127 | 38 |
| 8 | shared | turningWith | 12,765.2 | 144.3 | 13,264,119 | 37 |
| 8 | shared | turningNew | 12,756.0 | 107.3 | 13,264,119 | 37 |
| 256 | shared | prepare | 35.4 | 0.2 | 58,560 | 0 |
| 256 | shared | once | 3,899.2 | 13.7 | 190,378 | 2 |
| 256 | shared | repeated | 383,017.8 | 3,765.8 | 13,194,106 | 193 |
| 256 | shared | movingWith | 382,422.9 | 3,309.1 | 15,627,062 | 27 |
| 256 | shared | movingNew | 393,723.3 | 8,556.7 | 17,249,078 | 26 |
| 256 | shared | turningWith | 400,851.6 | 2,956.8 | 17,249,077 | 28 |
| 256 | shared | turningNew | 402,550.4 | 2,198.2 | 17,249,078 | 27 |
| 8 | rebuilt | prepare | 215.4 | 0.8 | 18,177 | 0 |
| 8 | rebuilt | once | 352.0 | 2.8 | 149,506 | 0 |
| 8 | rebuilt | repeated | 12,900.1 | 222.3 | 13,152,522 | 1,939 |
| 8 | rebuilt | movingWith | 35,998.3 | 1,063.6 | 14,848,459 | 8 |
| 8 | rebuilt | movingNew | 34,981.1 | 458.7 | 14,899,140 | 6 |
| 8 | rebuilt | turningWith | 34,496.2 | 621.6 | 14,899,138 | 7 |
| 8 | rebuilt | turningNew | 34,961.9 | 346.7 | 14,899,142 | 3 |
| 256 | rebuilt | prepare | 6,773.3 | 52.1 | 552,331 | 0 |
| 256 | rebuilt | once | 10,695.9 | 137.9 | 702,116 | 1 |
| 256 | rebuilt | repeated | 389,338.4 | 1,621.4 | 13,733,287 | 54,510 |
| 256 | rebuilt | movingWith | 1,077,770.9 | 105,555.6 | 67,064,610 | 82 |
| 256 | rebuilt | movingNew | 1,089,117.5 | 115,261.6 | 66,843,523 | 478 |
| 256 | rebuilt | turningWith | 1,083,919.2 | 16,133.5 | 68,686,622 | 83 |
| 256 | rebuilt | turningNew | 1,076,105.6 | 10,557.3 | 66,843,426 | 82 |

- Preparing 256 layers on a shared geometry allocates `58,560` bytes; rebuilding the geometry per layer allocates
  `552,331` and takes about 190 times as long.
- **Moving.** With a shared geometry, `withInstance` saves the trigonometry scratch: `1,622,016` bytes less than
  `new Layer` over 99 moves of 256 layers, which is `64` bytes per layer and move, as ADR 0054 predicts. Time is
  the same within the error.
- **Turning.** `withInstance` saves nothing when the angle changes, and the numbers show it: `turningWith` and
  `turningNew` are equal to within one byte.
- **Where keeping the pair does not help.** With a geometry rebuilt per layer, 8 layers still show the saving
  (`50,681` bytes over 99 moves). At 256 layers it is lost in the cost of canonicalizing: `movingWith` allocated
  `221,087` bytes *more* than `movingNew`, and `turningWith` `1,843,196` more than `turningNew`. The cause is not
  measured; the JIT most likely removed a different set of temporary objects. Time is the same within the error.

### Retained size (reported, never gated)

`LayerFootprint`, bytes that stay reachable, from the class histogram of the JVM after a collection. Two runs agreed
to within 0.3%.

| Layers | Geometry | Bytes per set of layers | Bytes per layer |
| ---: | :--- | ---: | ---: |
| 1 | shared | 1,008 | 1,008 |
| 1 | rebuilt | 1,008 | 1,008 |
| 8 | shared | 1,880 | 235 |
| 8 | rebuilt | 7,820 | 977 |
| 256 | shared | 32,632 | 127 |
| 256 | rebuilt | 248,914 to 249,629 | 972 to 975 |

One `Layer` object is 32 bytes. A layer on a shared geometry keeps about 125 bytes (the layer, its instance, its
pose, its appearance and its list slot); a geometry of its own adds about 850.

## Gate V5

| Condition (source) | Evidence | Result |
| :--- | :--- | :---: |
| H-C1: `geometry()` identity (Section 10) | one object behind the eight instances for 5 of 5 ids; the control with two equal objects is detected | holds |
| H-C1: allocation budget of `Compositor.render` (Sections 9.2, 10) | 56 of 56 JMH rows at most `131,618` against `132,160` bytes; 12 of 12 runner checks; the two agree; the copy control is over | holds |
| H-C1: match direct mask filling (Section 10) | 10 of 10 calls byte identical; the reversed order control is detected | holds |
| H-C1: reuse oracle (Section 11.3, read for validation) | `m-cmp-12`, `m-cmp-23`, `m-cmp-24` pass 15 of 15 gated; `m-cmp-02` 0 of 15; `m-cmp-21` 10 of 15 | **FAILS** |
| H-C1: color on the agreeing pixels of a fitted layer (Section 9.2, combined arm) | byte error `0` on the agreeing pixels of all four rows; the gated beak of `c-shp-01` at 64 abstains, which fails its id | **FAILS** |
| Latency, DFT2D forward or inverse `<= 10 ms`, fails at `100 ms` | `1.30 ms` and `1.40 ms`, cited from `visual-dft2d.md` (added in `d13162d`) | no overrun |
| Latency, Haar2D levels 6 `<= 2 ms`, fails at `20 ms` | `19 µs` and `35 µs`, cited from `visual-haar2d.md` (JMH at `d13162d+dirty`, see that report) | no overrun |
| Latency, render one instance `<= 1 ms`, fails at `10 ms` | `60.70 ± 2.02 µs`: `render`, 1 layer, texture, rotated, fitted, measured here. #146 reported `12.9` to `19.0 µs` for `InstanceRasterizer` alone | no overrun |
| Latency, IoU `<= 0.1 ms`, fails at `1 ms` | `4.50 ± 0.13 µs`, measured here for the first time | no overrun |

**V5 is not passed.** H-C1 fails on validation on two of its four conditions, and both failures come from fitted
geometry, not from composition. By Section 11.1 a failed V5 means the combined arm of #151 runs without composition
and the Epic verdict is `NO-GO`.

**Section 11.1 decision, recorded from the maintainer's ruling on #150 of 2026-12-22.** V5 fails. `m-cmp-02` stays
in the V5 score: Section 8.4 includes clipped renders, the same coverage thresholds apply to clipped and unclipped
renders, and H-C1 asks whether the recovered geometry transfers across poses. Setting that id aside would not change
the result, because `m-cmp-21` (10 of 15) and the gated `AMBIGUOUS` beak of `c-shp-01` at 64 each fail H-C1 alone.
The verdict for advancing to #139 is `NO-GO`. #151 proceeds with the combined arm without composition and keeps the
single held out evaluation. The fixtures, the thresholds, the v1 scoring rules and the fitter of #144 stay unchanged;
exempting clipped inputs would change the gate and need `visual-geometry/2` under Section 15. The compositor checks
stand.

## Claim evidence: the allocation budget of `Compositor.render`

Standard: `.agents/skills/monada-neuron-evaluation-benchmarking/SKILL.md`, "Claim Evidence Report".

| Field | Value |
| :--- | :--- |
| Claim | "`Compositor.render` allocates no more than the output planes plus `1 KiB` per call." Contract Section 9.2, frozen before the compositor existed |
| Source | This document and contract `visual-geometry/1` Section 15.1, entry `/1` (issue #150, pull request 3) |
| Target metric and decision | `gc.alloc.rate.norm`, bytes per call. Decision: the allocation condition of H-C1 at V5 |
| Baseline | `geometryCopyPerLayer` (a geometry per layer) and `directMaskFill` (a mask per layer), as the classes ship |
| Variant | `Compositor.render` on layers that share geometries by reference |
| Tuning of each side | Same forks, flags, thread, layers, poses and fills. No side has a flag the other lacks |
| Workload | See [Workload](#workload), including the paths not reached |
| Commands | See [Commands](#commands) |
| Environment | See [Environment](#environment) |
| Method | JMH 1.37, 2 forks, 5 warm up and 5 measurement iterations, `-prof gc`, 1 thread; each method returns its result to JMH. The plane size is measured by `outputPlanes` in the same kind of fork |
| Semantic check | `CompositorBenchmarkTest` runs every arm once as a plain method: the direct fill arm and the copy arm give the bytes of the render arm, exactly. The runner checks the compositor against the stored fixture pixels, byte error `0` on 16 of 16 rows |
| Work performed | The same test counts geometry objects by identity (1 shared, 1 per layer in the copy arm, 4 in `mixedKinds`) and requires more than 1,000 covered pixels per render |
| Bound check | A render cannot allocate less than its four planes, `131,136` bytes; the smallest row measures `131,328`, 192 over. Within the bound |
| Limiter | `not required`: the statement explains no speedup. The latency numbers are reported against sanity bounds only |
| Share of end to end | `pending`: this is a microbenchmark; the ablation runner of #151 does not exist yet |
| Limits | One machine (Apple M2 Pro, arm64), one JDK (Temurin 27.0.1.1+4) with compact object headers; 64x64 only; sRGB output only; a shared laptop. The runner's in process checks run after 40 warm up calls, before `render` is fully compiled |

### Verdict

- Status: `NARROWED`
- Invalid-claim rules that fired: none. `IC7` does not fire because the statement says microbenchmark.
- Statement to ship: "In a JMH microbenchmark on one Apple M2 Pro with Temurin 27.0.1.1+4, one `Compositor.render`
  of 1 to 256 layers at 64x64 allocated its four output planes plus 192 to 482 bytes, in a fresh JVM and in one
  where the primitive fitter had run, inside the contract budget of the planes plus `1 KiB`. The same layers with a
  geometry canonicalized per layer allocated about 800 bytes more per layer. This is the allocation condition of
  H-C1 only. H-C1 as a whole does not hold on validation, for the fitter results above."
- Pending fields and what would resolve them: Share of end to end (a run through #151's runner).

## Report fields of Section 13

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`; replay on every split (lossless), everything fitted on validation; per id in the runner report |
| Seeds | none: the runner and the benchmark workloads are deterministic and use no random number |
| Arms and their selection | none selected here; the arms belong to #151 |
| `τ_fit` and `τ_margin` | `FitThresholds.SELECTED`, chosen by #144 on validation (`visual-primitive-fitter.md`); nothing is chosen here |
| Thresholds | Section 9.2: composition versus direct mask fill; composite row; combined arm row; `8` px gating extent; allocation budget; four latency budgets. Section 11.3 for the oracle |
| Pose error statistics | per fitted layer in the table of H-C1 (c): at most `0.039 px`, scale `0.9981` to `1.0063`, at most `0.313` degrees, on the six layers that were fitted |
| JDK, OS, architecture, CPU, processors | see [Environment](#environment) |
| Heap and GC settings, JMH settings | see [Environment](#environment) |
| `cwebp` version | not run here |
| Neuron commit | `5138a9a` (runner, benchmark), `d2d3249` (footprint tool) |
| Determinism check | identical files and digest across two fresh JVM runs |
| Per fixture table | `monada-neuron-evaluation/build/visual-composition/report.md` (build output, not committed) |
| Negative results | H-C1 fails on `m-cmp-02`, `m-cmp-21` and `c-shp-01` at 64; V5 is not passed; keeping the cosine and sine saves nothing when layers turn or when geometries are rebuilt |

## Limits

- Three of the failures trace to the fitter, but this report did not change or tune the fitter, the thresholds, the
  poses or the ids, so it cannot say which change would make them pass.
- The representation bytes and the supersampled error are reported in the runner output only, and gate nothing.
- Times come from one shared laptop. The cause of the slower `fitted` rows and of the two lifecycle rows where
  keeping the pair allocated more is not measured.
- No fitted layer of the test split was scored. V6 is not touched.
