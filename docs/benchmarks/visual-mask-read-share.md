# Share of the Mask Read in the Fitter and the Tracer (Issue #216)

## Question

[The layout comparison of issue #143](visual-binary-mask-layout.md) found one operation where the packed `long[]`
layout of `BinaryMask` loses to a flat plane: a bare 32x32 `get(x, y)` scan, by about 6%. Issue #216 asks what that
costs inside real workloads, the primitive fitter of #144 and the contour tracer of #145, and fixes the rule for the
decision before the run:

> Packed stays if the end to end time with packed masks is within the error interval of the better flat plane, or
> slower by less than 5%, on both workloads. Otherwise the report proposes a `/2` change (a different layout, or a
> word level read API that avoids per pixel `get`) with its own before and after numbers.

This write up changes no code in `monada.neuron.visual` and nothing in contract `visual-geometry/1`.

## Summary

- **Fitter: packed stays on shape masks and fails on empty masks.** The mask read is 0.001% to 0.002% of a fit on
  every shape mask. The fitter reads the mask once and compares hypotheses on packed words.
- **Tracer: packed fails the rule on a small shape.** `Contour.of` on the triangle mask is 5.4% slower at 32x32 and
  7.0% slower at 64x64 than the derived flat plane time. On the circle (2.6%, 2.7%) and on noise (1.3%, 0.9%) it
  passes. Those numbers are against a flat plane that still copies into a `boolean[]`. Against a flat plane that
  needs no copy at all (the ceiling) the triangle is 9.1% and 10.5% slower.
- **Proposal: keep the packed layout and add a word level read.** A word by word unpack is 1.6 to 1.9 times faster
  than the `get` scan (1.7 to 1.9 on shape masks) and brings the triangle trace to 1.4% and 2.8% behind the flat plane
  that copies. It needs no layout change and no new contract version if it stays inside `monada.neuron.visual`.
- **The proposal is not shown to meet the rule.** Against the ceiling the word level read leaves the triangle
  5.003% behind at 32x32 and 6.1% behind at 64x64, and empty masks fail under both baselines. Which baseline
  applies, and whether empty masks count, are two questions for the issue owner. See [Decision](#decision).
- **Empty masks fail in every case before the change**: 78% and 101% slower for the fitter, 27% for the tracer at
  64x64 and 23% at 32x32 (earlier run; this run's 32x32 trace row is disturbed). That is 0.4 to 1.7 µs per call.
  After the change the fitter is 24% and 45% behind and the 64x64 trace 11.8% behind, 0.12 to 0.73 µs per call.
- The flat plane times are derived, not measured: no flat plane version of either workload exists. See
  [Method](#method).

## Where the workloads read the mask

Read from the source at `304d0be`. Neither workload calls `get` per hypothesis or per neighbourhood.

| Workload | Call site of `BinaryMask.get` | Scans per call | What happens after |
| --- | --- | ---: | --- |
| `PrimitiveFitter.fit` | `MaskStatistics.of` (`MaskStatistics.java:67`), one full scan into a `boolean[]` | 1 | pose search reads the `boolean[]`; every hypothesis is scored with `BinaryMask.iou` on packed words (`PrimitiveFitter.java:103`) |
| `Contour.of` | `PixelContours.pixels` (`PixelContours.java:201`), one full scan into a `boolean[]` | 2 (1 on a mask with no ring) | the trace, then the `Contour` constructor fills the rings and traces again to validate (`Contour.java:55`) on the smallest raster that holds every vertex (`Contour.grid`): the mask size for every shape mask here, 1x1 for a contour with no ring; all neighbourhood reads hit the `boolean[]` |
| `SignedDistanceField.of` | its own loop (`SignedDistanceField.java:77`), one `get` per pixel next to a `StrictMath.sqrt` | 1 | the mask it reads is built inside the call by `PixelContours.fill`, never a caller's mask |

## Workload

- **Masks**, built in the trial setup at 32x32 and 64x64:
  - `circle`: the disc of `BinaryMaskLayoutBenchmark` (812 and 3,228 lit pixels);
  - `triangle`: the scalene `T3` turned 100 degrees at scale 0.68, as in `PrimitiveFitterBenchmark` (115 and 457 lit
    pixels), a small shape;
  - `noise`: half the pixels lit at random, `SplittableRandom(216)` (491 and 1,983 lit pixels), the most work per
    mask;
  - `empty`: no lit pixel, the least work per mask and so the largest share a mask read can have. The fitter
    abstains with `EMPTY` right after its statistics and the tracer finds no ring.
- **End to end arms**, packed masks as shipped: `fit` (`PrimitiveFitter.fit(mask)` with `FitThresholds.SELECTED`),
  `trace` (`Contour.of(mask)`), `field` (`SignedDistanceField.of(contour, size)`).
- **Unpack arms**, the loop of `MaskStatistics.of` and `PixelContours.pixels` alone, with the same `boolean[]`
  allocation and the same row major stores:
  - `unpackPacked`: from the `BinaryMask` through `get(x, y)`, as shipped;
  - `unpackBoolean`, `unpackByte`: from a bare `boolean[]` or `byte[]` plane with no wrapper and no bounds check of
    its own: a flat layout that still copies into a private `boolean[]`. It is not the best case of a flat layout,
    see the ceiling under [Method](#method);
  - `unpackWords`: from `BinaryMask.words()`, one bit at a time with the index arithmetic of `get`;
  - `unpackWordLoop`: from `BinaryMask.words()`, one word at a time, shifting a local word in the inner loop.
- **Paths not reached.** Composite fits with an annotation (they call `MaskStatistics.of` once as well), non square
  masks, sizes other than 32 and 64, a full mask, the readers in `monada-neuron-evaluation` (`GeometryMetrics`,
  `ContourEvaluation`, `PolygonBaseline`), and several threads.

## Method

- Scans per call: 1 for a fit. 2 for a trace of a mask with a ring, 1 for a trace of an empty mask, whose second
  scan is of a 1x1 raster (`Contour.grid` gives 1 for a contour with no ring) and is counted as zero.
- Share of the mask read = scans per call × `unpackPacked` / end to end time. The unpack arm includes the
  `boolean[]` allocation and the stores, which a flat layout would also pay, so the share is an upper estimate of
  the time in `BinaryMask.get` itself.
- **Derived flat plane time** = end to end − scans × `unpackPacked` + scans × the faster of `unpackBoolean` and
  `unpackByte` (`unpackBoolean` in every case). It is arithmetic on measured arms, not a measured run. `BinaryMask` is
  final and both workloads take a `BinaryMask`, so a flat plane run would need a fork of the fitter and the tracer.
  For the fitter the derivation leans against packed: a flat plane fitter would also lose the packed `iou` and the
  packed rasterizer output, and the layout comparison measured those at 3.7 to 33 times slower on a flat plane. For
  the tracer it does not, see the next point.
- **Ceiling: a flat unpack cost of zero** = end to end − scans × `unpackPacked`. Both unpack sites only read their
  `boolean[]` after the loop that fills it (the stores at `MaskStatistics.java:67` and `PixelContours.java:201` are
  the only ones), so a flat `boolean[]` mask could hand its own plane to them inside the package with no copy and
  no allocation. This is the true best case of a flat layout. The one packed advantage it leaves out in the tracer
  is the mask build inside `fill`, which the layout comparison puts at about 16 ns at 32x32 and about 100 ns at
  64x64.
- **Applying the rule.** The difference between the two times is scans × (`unpackPacked` − `unpackBoolean`), which
  the unpack arms measure to within a few percent. "Within the error" means that difference is not larger than the
  99.9% error of the end to end time. Comparing the two intervals for overlap would be too lenient, because the
  derived time carries the same end to end error.
- **After numbers** = end to end − scans × `unpackPacked` + scans × `unpackWordLoop`, also derived.
- This method is recorded as an assumption (local spec 0016, status `Assumed`), not deliberated.

## Command

```bash
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='MaskReadShareBenchmark -prof gc -rf json -rff build/reports/jmh/mask-read-share.json'
```

`MaskReadShareBenchmark` (`monada-neuron-evaluation`, `monada.neuron.evaluation.jmh`): average time, 2 forks, 5 warm
up and 5 measurement iterations of 1 s per fork (10 measured iterations per case), 1 thread, `-prof gc` for
normalized allocation. 64 cases, 22 min 14 s in total. The raw result is written to
`monada-neuron-evaluation/build/reports/jmh/mask-read-share.json` (build output, not committed). JMH does not create
the report folder, so the `mkdir` is needed on a fresh checkout.

## Environment

Printed by `.agents/skills/monada-neuron-evaluation-benchmarking/claim-environment.sh --java <toolchain java>` right
before and right after the run.

| Item | Value |
| --- | --- |
| Captured (UTC) | 2026-12-06T22:20:48Z before, 2026-12-06T22:43:07Z after |
| JDK | Eclipse Adoptium, OpenJDK 64-Bit Server VM, 27.0.1.1+4 (the Gradle toolchain JDK); JMH 1.37 |
| JVM flags | `--add-modules jdk.incubator.vector` (the `jmh` task default; the benchmark uses no vector code), default GC and heap; `JAVA_TOOL_OPTIONS` and `JDK_JAVA_OPTIONS` unset |
| OS / architecture | Darwin 27.2.0, arm64 |
| CPU | Apple M2 Pro, 10 logical CPUs, NEON (the benchmark is single threaded) |
| Memory | 16.0 GiB |
| Load average (1, 5, 15 min) | 2.55 2.54 2.85 before, 2.08 2.31 2.52 after: a desktop machine with other processes running |
| Neuron revision | `304d0be05cffa2feccfa1a9512f1b52c0d291e98` plus the uncommitted #216 benchmark; SHA-256 prefixes `MaskReadShareBenchmark.java` `2ec4393c4d017471`, `BinaryMask.java` `b836b7b3c9fa8ea7`, `MaskStatistics.java` `d0ac0af3a41be4a5`, `PixelContours.java` `842e9a9781183223`, `Contour.java` `409fee56e2a86a0a`, `PrimitiveFitter.java` `0480664e596a23f0` |

## Results

Time is the JMH mean ± the 99.9% error over 10 iterations in 2 forks.

### The unpack scan alone, ns per operation

| Size | Mask | `unpackPacked` | `unpackBoolean` | `unpackByte` | `unpackWords` | `unpackWordLoop` | Packed/WordLoop |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | circle | 664.67 ± 28.17 | 243.14 ± 2.48 | 353.93 ± 8.16 | 539.68 ± 8.89 | 357.09 ± 5.93 | 1.86 |
| 32 | triangle | 631.48 ± 5.86 | 243.14 ± 2.74 | 351.10 ± 6.48 | 526.82 ± 10.21 | 346.95 ± 6.07 | 1.82 |
| 32 | noise | 659.95 ± 6.63 | 243.70 ± 4.38 | 356.40 ± 5.29 | 541.76 ± 8.93 | 357.44 ± 2.82 | 1.85 |
| 32 | empty | 640.65 ± 5.03 | 245.14 ± 5.49 | 313.81 ± 15.28 | 513.81 ± 6.50 | 367.18 ± 2.89 | 1.74 |
| 64 | circle | 2,479 ± 16.65 | 746.66 ± 10.62 | 1,233 ± 18.14 | 2,255 ± 38.59 | 1,422 ± 9.12 | 1.74 |
| 64 | triangle | 2,429 ± 37.14 | 749.92 ± 21.38 | 1,239 ± 26.57 | 2,206 ± 39.90 | 1,418 ± 12.50 | 1.71 |
| 64 | noise | 2,476 ± 45.56 | 760.76 ± 35.59 | 1,231 ± 22.33 | 2,248 ± 27.65 | 1,456 ± 10.68 | 1.70 |
| 64 | empty | 2,410 ± 31.40 | 756.53 ± 16.78 | 1,087 ± 25.15 | 2,163 ± 24.98 | 1,486 ± 6.94 | 1.62 |

Allocation per operation: 1,040 B at 32x32 and 4,112 B at 64x64 for `unpackPacked`, `unpackBoolean` and
`unpackByte` (the `boolean[]`); 1,184 B and 4,640 B for the two `words()` arms, which also pay the defensive copy of
the words (144 B and 528 B).

An unpack from a `boolean[]` plane is 2.6 to 3.3 times faster than the `get` scan. This gap is larger than the 6% of
the bare scan in the layout comparison, because here the flat loop is a plain copy.

### Fitter: `PrimitiveFitter.fit`, one unpack per call

| Size | Mask | End to end, packed | Share of the mask read | Derived flat plane | Packed slower by | Rule |
| ---: | --- | ---: | ---: | ---: | ---: | :--- |
| 32 | circle | 70.60 ± 1.40 ms | 0.001% | 70.60 ms | 0.001% | stays, within the error |
| 32 | triangle | 30.15 ± 0.37 ms | 0.002% | 30.15 ms | 0.001% | stays, within the error |
| 32 | noise | 96.67 ± 2.47 ms | 0.001% | 96.67 ms | 0.000% | stays, within the error |
| 32 | empty | 903.13 ± 18.52 ns | 70.9% | 507.62 ns | 77.9% | fails |
| 64 | circle | 364.64 ± 13.15 ms | 0.001% | 364.63 ms | 0.000% | stays, within the error |
| 64 | triangle | 107.87 ± 2.19 ms | 0.002% | 107.87 ms | 0.002% | stays, within the error |
| 64 | noise | 526.25 ± 4.33 ms | 0.000% | 526.25 ms | 0.000% | stays, within the error |
| 64 | empty | 3,287 ± 36.84 ns | 73.3% | 1,634 ns | 101.1% | fails |

### Tracer: `Contour.of`, two unpacks per call, one on an empty mask

| Size | Mask | End to end, packed, ns | Share of the mask read | Derived flat plane, ns | Packed slower by | Rule | After (word loop), ns | After, slower by | Rule after |
| ---: | --- | ---: | ---: | ---: | ---: | :--- | ---: | ---: | :--- |
| 32 | circle | 33,303 ± 558.53 | 3.99% | 32,460 | 2.6% | stays, under 5% | 32,688 | 0.7% | stays |
| 32 | triangle | 15,133 ± 279.52 | 8.35% | 14,357 | 5.4% | **fails** | 14,564 | 1.4% | stays, under 5% |
| 32 | noise | 64,115 ± 1,477 | 2.06% | 63,283 | 1.3% | stays, within the error | 63,510 | 0.4% | stays |
| 32 | empty | 3,473 ± 2,172 | 18.4% | 3,078 | 12.9% | see note | 3,200 | 4.0% | see note |
| 64 | circle | 133,811 ± 5,101 | 3.71% | 130,347 | 2.7% | stays, within the error | 131,698 | 1.0% | stays |
| 64 | triangle | 51,273 ± 1,939 | 9.48% | 47,915 | 7.0% | **fails** | 49,252 | 2.8% | stays, under 5% |
| 64 | noise | 383,800 ± 19,288 | 1.29% | 380,370 | 0.9% | stays, within the error | 381,761 | 0.4% | stays |
| 64 | empty | 7,846 ± 75.04 | 30.7% | 6,193 | 26.7% | fails | 6,922 | 11.8% | fails |

Note on `trace`, 32x32, `empty`: the error of this one case (± 2,172 ns on 3,473 ns) shows a disturbed fork. The
earlier run below measured it at 2,131 ± 42.80 ns, a share of 30.0% and 22.8% slower, which fails. Read this row as
failing before the change. Its "after" value is not reliable: 4.0% from this run's end to end time, about 7% from
the earlier run's.

Allocation per `trace` call: 60,152 B, 48,464 B, 238,760 B and 11,728 B at 32x32 (circle, triangle, noise, empty);
209,393 B, 174,064 B, 1,290,690 B and 45,648 B at 64x64. Per `fit` call: 1.97 MB, 0.76 MB, 2.27 MB and 1,072 B at
32x32; 2.71 MB, 1.93 MB, 3.09 MB and 4,144 B at 64x64.

### Ceiling: a flat unpack cost of zero

The same end to end times against a flat plane that needs no copy. "Within the error" and "under 5%" are applied
as above.

| Workload | Size | Mask | Ceiling | Packed slower by | Rule | After (word loop), slower by | Rule after |
| --- | ---: | --- | ---: | ---: | :--- | ---: | :--- |
| `trace` | 32 | circle | 31,974 ns | 4.2% | stays, under 5% | 2.2% | stays |
| `trace` | 32 | triangle | 13,870 ns | 9.1% | **fails** | 5.003% | **fails**, at the line |
| `trace` | 32 | noise | 62,795 ns | 2.1% | stays, within the error | 1.1% | stays |
| `trace` | 32 | empty | 2,833 ns | 22.6% | see the note above | 13.0% | see the note above |
| `trace` | 64 | circle | 128,853 ns | 3.8% | stays, within the error | 2.2% | stays |
| `trace` | 64 | triangle | 46,415 ns | 10.5% | **fails** | 6.1% | **fails** |
| `trace` | 64 | noise | 378,848 ns | 1.3% | stays, within the error | 0.8% | stays |
| `trace` | 64 | empty | 5,436 ns | 44.3% | fails | 27.3% | fails |
| `fit` | 32 | empty | 262.48 ns | 244% | fails | 140% | fails |
| `fit` | 64 | empty | 877.89 ns | 274% | fails | 169% | fails |

On the three shape masks the fit is unchanged by the ceiling: 0.002% at most, within the error, before and after.

The 32x32 triangle after the change is 693.9 ns behind a ceiling of 13,870 ns, which is 5.003%. The rule says
"slower by less than 5%", and 693.9 ns is more than the 279.52 ns error, so it fails by a margin far smaller than
the noise of this run. The 64x64 triangle fails clearly.

### Field: `SignedDistanceField.of`, a third data point

The field loop reads `get` in place and does not unpack, so the subtraction above does not apply. `unpackPacked`
over the field time is an upper bound of the share of the read.

| Size | Mask | End to end, ns | Upper bound of the share |
| ---: | --- | ---: | ---: |
| 32 | circle | 7,538 ± 199.03 | 8.8% |
| 32 | triangle | 5,477 ± 143.23 | 11.5% |
| 32 | noise | 60,557 ± 3,013 | 1.1% |
| 32 | empty | 1,418 ± 23.51 | 45.2% |
| 64 | circle | 20,790 ± 1,019 | 11.9% |
| 64 | triangle | 14,530 ± 289.61 | 16.7% |
| 64 | noise | 295,980 ± 9,908 | 0.8% |
| 64 | empty | 5,637 ± 43.85 | 42.8% |

What a flat plane would save here is the gap of the bare scan in the layout comparison (a different run, on JDK
27+35): 39 ns at 32x32 and no measurable difference at 64x64. That is under 1% of the triangle field at 32x32 and
2.7% of the empty one. No rule is applied to this arm: it is not one of the two workloads of #216, and the mask it
reads never crosses the contract.

### Earlier run

The same benchmark without the `unpackWordLoop` arm ran once before on the same machine and revision
(2026-12-06T22:00:12Z to 22:19:43Z, 56 cases). It gave the same picture: fitter shares of 0.000% to 0.002% on shape
masks; `trace` on the triangle 5.5% slower at 32x32 (14,991 ± 550.25 ns) and 6.7% slower at 64x64 (53,083 ± 1,190
ns), both outside the error; circle 2.4% and 2.6%; noise 1.3% and 0.9%; every empty mask case failing.

A third data point from another write up: [the instance reuse comparison](visual-shape-instance-reuse.md) reports
the cost of `rasterPerInstance`, which builds masks and never reads one through `get`, so it adds nothing to the
share measured here.

## Claim evidence: share of the mask read in the fitter and the tracer

Standard: `.agents/skills/monada-neuron-evaluation-benchmarking/SKILL.md`, "Claim Evidence Report".

| Field | Value |
| :--- | :--- |
| Claim | "On shape masks at 32x32 and 64x64 the mask read is below 0.01% of a `PrimitiveFitter.fit` call and 1% to 10% of a `Contour.of` call. Against a flat `boolean[]` plane, `Contour.of` with packed masks is 0.9% to 7.0% slower by derivation, above the 5% rule of #216 on the small triangle mask; a word by word unpack brings every shape mask under 3%." The claim compares against a flat plane that copies; the ceiling with no copy was added after review on 2026-12-06 and the claim does not hold against it (the triangle stays 5.003% and 6.1% behind). Written after the first run and before the reported one; before the first run the expectation, stated to the issue owner, was that both workloads would pass |
| Source | This document, for issue #216 |
| Target metric and decision | Mean time per operation (`avgt`, ns/op). Decision: whether `visual-geometry/2` changes the mask layout, adds a faster read path, or keeps packed, by the rule quoted under [Question](#question) |
| Baseline | A bare `boolean[]` plane (the better flat plane in every case) that is copied into a private `boolean[]`, reached by derivation from `unpackBoolean`; and the ceiling, the same plane read with no copy, reached by subtraction |
| Variant | `monada.neuron.visual.BinaryMask` as it ships at `304d0be`, inside `PrimitiveFitter.fit` and `Contour.of` |
| Tuning of each side | Same JMH forks, flags, thread and masks. The flat plane has no wrapper or validation. Its copy loop is measured; its best case, no copy, is the ceiling and is derived |
| Workload | See [Workload](#workload), including the paths not reached |
| Commands | See [Command](#command) |
| Environment | See [Environment](#environment) |
| Method | JMH 1.37, `-bm avgt -f 2 -wi 5 -i 5 -r 1s -prof gc`, 1 thread; every benchmark method returns its result to JMH. Shares and flat plane times are derived as under [Method](#method) |
| Semantic check | `MaskReadShareBenchmark.requireSameWork` runs in every trial setup and fails the trial unless the five unpack arms return the same pixels and the lit count equals `BinaryMask.cardinality()`. Exact, no tolerance. All 128 trials printed `unpackArmsAgree=true`. `MaskReadShareBenchmarkTest` (37 cases) checks each arm against `get` |
| Work performed | The same setup line prints, per trial, the lit count (812, 115, 491, 0 at 32x32; 3,228, 457, 1,983, 0 at 64x64), the fit outcome (`hypotheses:5` for the circle, `hypotheses:2` for the triangle, `abstain:NO_PRIMITIVE_ABOVE_MARGIN` for noise, `abstain:EMPTY`), the ring count (1, 1, 55 and 222, 0) and `fieldMatchesMask=true`. Unpack allocation matches the array sizes |
| Bound check | A layout change can remove at most the whole mask read, so the gain on a workload is bounded by its share: at most 0.002% of a fit and 9.5% of a trace on shape masks. Every derived gain is below its share |
| Limiter | `pending`: no profiler run shows why the `get` scan is 2.6 to 3.3 times slower than the plane copy. Two bounds checks, a multiply and a shift per pixel against a loop the JIT can copy in bulk is the likely cause, unmeasured. The statement below states no cause |
| Share of end to end | This is the measurement: see the three result tables. It resolves the `pending` field of the layout comparison for the fitter and the tracer |
| Limits | One machine (Apple M2 Pro, arm64), one JDK, four masks per size, sizes 32 and 64, background load. Flat plane and "after" times are derived, not measured. Scans per call come from reading the source, not from a counter; the grid of the second trace was checked by hand (1 for the empty contour, the mask size for the shape masks). Each case runs on one fixed mask, see [Limits](#limits) |

### Verdict

- Status: `NARROWED`
- Invalid-claim rules that fired: none against the statement below. `IC7` would fire against any wording that calls
  the flat plane or the "after" times measured end to end results; the statement says derived.
- Statement to ship: "In a JMH benchmark on one Apple M2 Pro with Temurin 27.0.1.1, the scan that unpacks a packed
  `BinaryMask` was 0.001% to 0.002% of a `PrimitiveFitter.fit` call and 1.3% to 9.5% of a `Contour.of` call on a
  circle, a small triangle and a noise mask at 32x32 and 64x64. Replacing that scan with a copy from a bare
  `boolean[]` plane would, by derivation, make `Contour.of` 0.9% to 2.7% faster on the circle and the noise mask and
  5.4% and 7.0% faster on the triangle; a word by word unpack of the packed words would leave it 0.4% to
  2.8% behind that flat plane. Against a flat plane read with no copy, `Contour.of` is 1.3% to 4.2% slower on the
  circle and the noise mask and 9.1% and 10.5% slower on the triangle, and the word by word unpack would leave the
  triangle 5.0% and 6.1% behind. On an empty mask the scan is 71% and 73% of a fit and about 30% of a trace."
- Pending fields and what would resolve them: Limiter (a JFR or async-profiler run of the two unpack loops). The
  derived times become measured ones when the word level read exists in `monada.neuron.visual` and `ContourBenchmark`
  is run before and after.

## Decision

By the rule fixed in #216, packed does not simply stay: the tracer fails it on the small triangle mask at both
sizes, in two runs, and every empty mask case fails it.

Proposed change, with the before and after numbers above:

1. **Keep the packed `long[]` layout.** The fitter, the heavier workload by three to four orders of magnitude, gets
   nothing from a flat plane (0.002% at most) and scores every hypothesis on packed words. A flat layout would give
   up the build, count, `equals`, `hashCode` and allocation results of the layout comparison to win 0.8 to 3.5 µs
   per trace on a shape mask.
2. **Add a word level read for the two unpack sites**, `MaskStatistics.of` and `PixelContours.pixels`: unpack one
   word at a time, as `unpackWordLoop` does. Derived effect on `Contour.of`: the triangle goes from 15,133 to 14,564
   ns at 32x32 and from 51,273 to 49,252 ns at 64x64, which is 1.4% and 2.8% behind the flat plane that copies and
   inside the rule against that baseline. Against the ceiling it is 5.003% and 6.1% behind, which is outside the
   rule.
3. **This needs no `visual-geometry/2`.** Both sites are in `monada.neuron.visual` and can read the words through a
   package private method, without the copy that `words()` makes. The mask words, their hashes and the public API
   stay as they are. A public bulk read would be a contract addition and is not proposed.
   This departs from the wording of #216 and of acceptance criterion 3 in spec 0016, which name the fallback a `/2`
   change. The reading here is that a read no caller outside the package can see changes no contract. Whether
   that meets the criterion is for the issue owner to accept or reject in the pull request.
4. **Empty masks stay outside the rule after the change** (24% and 45% behind for the fitter, 11.8% for the tracer at
   64x64). The cost goes from 0.4 to 1.7 µs per call before to 0.12 to 0.73 µs per call after. A read that skips zero
   words was not measured here and is the obvious thing to try in the same change.

**What this proposal does not show.** It meets the rule fixed in #216 only if the issue owner accepts two
things, and neither was fixed before the run:

- **The baseline.** The rule says "the better flat plane" and does not say whether that plane copies. Spec 0016
  asks for the ceiling as well. With a copy, the word level read passes on every shape mask. With no copy, the
  triangle fails at 64x64 (6.1%) and sits on the line at 32x32 (5.003%). The copy baseline is what a flat layout
  costs with the two unpack sites as they are written today; the ceiling is what it could cost if those sites were
  changed to share the plane. The ceiling is the stricter and the fairer one, because the proposal also changes
  those sites. A read that skips the unpack altogether (the tracer and the statistics working on the packed words)
  could pass against the ceiling, and was not measured.
- **Empty masks.** The empty mask was chosen as a workload before the run and the rule applies per workload, mask
  and size. It fails for the fitter and the tracer, before and after, under both baselines. Setting it aside is a
  change to the fixed criterion, proposed here for this reason: the mask has no shape to fit or trace, and the
  whole penalty is 0.4 to 1.7 µs per call (0.12 to 0.73 µs after). If the issue owner does not accept that, the
  proposal fails the rule as it stands, and a read that skips zero words has to be measured first.

So the result of #216 is: packed fails the fixed rule in the tracer, the layout should still stay packed (item 1),
and the word level unpack is a measured improvement that is not yet shown to be enough. The decision between
"accept the copy baseline", "measure a read with no unpack" and "change the layout" stays open for the issue
owner.

The change itself touches core code and is not part of #216, which decides. It belongs in a follow up issue that
measures `ContourBenchmark` and `PrimitiveFitterBenchmark` before and after, and that carries the two open questions
above. That issue is
[#227](https://github.com/stevdrey/monada-neuron/issues/227).

## Limits

- The flat plane, ceiling and "after" times are arithmetic on separately measured arms. Inlining the unpack into its
  caller can change its cost in either direction.
- The share counts the whole unpack loop, allocation and stores included, so it overstates the time in `get`.
- Two scans per `Contour.of` (one on an empty mask) and one per fit come from reading the source at `304d0be`. No
  counter or test checks them.
- Every call of an arm runs on the same mask. The trace and the fit are full of branches that depend on the
  pixels, and a branch predictor can learn one fixed input over many calls; the unpack loops have no such branch.
  This makes the end to end times lower than on fresh inputs and so the shares higher. The size of the effect was
  not measured. It matters most for the 32x32 triangle, at 5.4% against a 5% line.
- The `fit` arms take 30 to 526 ms per call, so a 1 s iteration holds 2 to 33 calls and the warm up of the slowest
  case is about 10 calls. The fitter shares are far from any threshold, so this does not change the result.
- The earlier run wrote its JSON to the same path and the reported run overwrote it, so the "Earlier run" numbers
  cannot be checked against a file any more.
- The SHA-256 prefix of `MaskReadShareBenchmark.java` under [Environment](#environment) is of the file as run. A
  later edit changed one Javadoc sentence (the scans per trace) and no code.
- The triangle is one small shape. The share falls as the work per mask grows (noise) and rises as it shrinks
  (empty); other small shapes will land near the triangle but were not measured.
- One machine, one JDK, two forks, a desktop with background load; one case shows a disturbed fork.
