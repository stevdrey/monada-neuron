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

- **Fitter: packed stays.** The mask read is 0.001% to 0.002% of a fit on every shape mask. The fitter reads the mask
  once and compares hypotheses on packed words.
- **Tracer: packed fails the rule on a small shape.** `Contour.of` on the triangle mask is 5.4% slower at 32x32 and
  7.0% slower at 64x64 than the derived flat plane time. On the circle (2.6%, 2.7%) and on noise (1.3%, 0.9%) it
  passes.
- **Proposal: keep the packed layout and add a word level read.** A word by word unpack is 1.7 to 1.8 times faster
  than the `get` scan and brings the triangle trace to 1.4% and 2.8% behind the flat plane. It needs no layout
  change and no new contract version if it stays inside `monada.neuron.visual`.
- **Empty masks fail in every case**, before and after, by 24% to 101%. The absolute cost is 0.4 to 3.3 µs per call.
- The flat plane times are derived, not measured: no flat plane version of either workload exists. See
  [Method](#method).

## Where the workloads read the mask

Read from the source at `304d0be`. Neither workload calls `get` per hypothesis or per neighbourhood.

| Workload | Call site of `BinaryMask.get` | Scans per call | What happens after |
| --- | --- | ---: | --- |
| `PrimitiveFitter.fit` | `MaskStatistics.of` (`MaskStatistics.java:67`), one full scan into a `boolean[]` | 1 | pose search reads the `boolean[]`; every hypothesis is scored with `BinaryMask.iou` on packed words (`PrimitiveFitter.java:103`) |
| `Contour.of` | `PixelContours.pixels` (`PixelContours.java:201`), one full scan into a `boolean[]` | 2 | the trace, then the `Contour` constructor fills the rings and traces again to validate (`Contour.java:55`); all neighbourhood reads hit the `boolean[]` |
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
    its own, the best case of a flat layout;
  - `unpackWords`: from `BinaryMask.words()`, one bit at a time with the index arithmetic of `get`;
  - `unpackWordLoop`: from `BinaryMask.words()`, one word at a time, shifting a local word in the inner loop.
- **Paths not reached.** Composite fits with an annotation (they call `MaskStatistics.of` once as well), non square
  masks, sizes other than 32 and 64, a full mask, the readers in `monada-neuron-evaluation` (`GeometryMetrics`,
  `ContourEvaluation`, `PolygonBaseline`), and several threads.

## Method

- Share of the mask read = scans per call × `unpackPacked` / end to end time. The unpack arm includes the
  `boolean[]` allocation and the stores, which a flat layout would also pay, so the share is an upper estimate of
  the time in `BinaryMask.get` itself.
- **Derived flat plane time** = end to end − scans × `unpackPacked` + scans × the faster of `unpackBoolean` and
  `unpackByte` (`unpackBoolean` in every case). It is arithmetic on measured arms, not a measured run.
  `BinaryMask` is final and both workloads take a `BinaryMask`, so a flat plane run would need a fork of the fitter
  and the tracer. The derivation leans against packed: a flat plane fitter would also lose the packed `iou` and the
  packed rasterizer output, and the layout comparison measured those at 3.7 to 33 times slower on a flat plane.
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

### Tracer: `Contour.of`, two unpacks per call

| Size | Mask | End to end, packed, ns | Share of the mask read | Derived flat plane, ns | Packed slower by | Rule | After (word loop), ns | After, slower by | Rule after |
| ---: | --- | ---: | ---: | ---: | ---: | :--- | ---: | ---: | :--- |
| 32 | circle | 33,303 ± 558.53 | 3.99% | 32,460 | 2.6% | stays, under 5% | 32,688 | 0.7% | stays |
| 32 | triangle | 15,133 ± 279.52 | 8.35% | 14,357 | 5.4% | **fails** | 14,564 | 1.4% | stays, under 5% |
| 32 | noise | 64,115 ± 1,477 | 2.06% | 63,283 | 1.3% | stays, within the error | 63,510 | 0.4% | stays |
| 32 | empty | 3,473 ± 2,172 | 36.9% | 2,682 | 29.5% | see note | 2,926 | 9.1% | see note |
| 64 | circle | 133,811 ± 5,101 | 3.71% | 130,347 | 2.7% | stays, within the error | 131,698 | 1.0% | stays |
| 64 | triangle | 51,273 ± 1,939 | 9.48% | 47,915 | 7.0% | **fails** | 49,252 | 2.8% | stays, under 5% |
| 64 | noise | 383,800 ± 19,288 | 1.29% | 380,370 | 0.9% | stays, within the error | 381,761 | 0.4% | stays |
| 64 | empty | 7,846 ± 75.04 | 61.4% | 4,540 | 72.8% | fails | 5,999 | 32.2% | fails |

Note on `trace`, 32x32, `empty`: the error of this one case (± 2,172 ns on 3,473 ns) shows a disturbed fork. The
earlier run below measured it at 2,131 ± 42.80 ns, a share of 60.0% and 58.9% slower, which fails. Read this row as
failing.

Allocation per `trace` call: 60,152 B, 48,464 B, 238,760 B and 11,728 B at 32x32 (circle, triangle, noise, empty);
209,393 B, 174,064 B, 1,290,690 B and 45,648 B at 64x64. Per `fit` call: 1.97 MB, 0.76 MB, 2.27 MB and 1,072 B at
32x32; 2.71 MB, 1.93 MB, 3.09 MB and 4,144 B at 64x64.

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
| Claim | "On shape masks at 32x32 and 64x64 the mask read is below 0.01% of a `PrimitiveFitter.fit` call and 1% to 10% of a `Contour.of` call. Against a flat `boolean[]` plane, `Contour.of` with packed masks is 0.9% to 7.0% slower by derivation, above the 5% rule of #216 on the small triangle mask; a word by word unpack brings every shape mask under 3%." Written after the first run and before the reported one; before the first run the expectation, stated to the issue owner, was that both workloads would pass |
| Source | This document, for issue #216 |
| Target metric and decision | Mean time per operation (`avgt`, ns/op). Decision: whether `visual-geometry/2` changes the mask layout, adds a faster read path, or keeps packed, by the rule quoted under [Question](#question) |
| Baseline | A bare `boolean[]` plane (the better flat plane in every case), reached by derivation from `unpackBoolean` |
| Variant | `monada.neuron.visual.BinaryMask` as it ships at `304d0be`, inside `PrimitiveFitter.fit` and `Contour.of` |
| Tuning of each side | Same JMH forks, flags, thread and masks. The flat plane is measured at its best case, with no wrapper or validation |
| Workload | See [Workload](#workload), including the paths not reached |
| Commands | See [Command](#command) |
| Environment | See [Environment](#environment) |
| Method | JMH 1.37, `-bm avgt -f 2 -wi 5 -i 5 -r 1s -prof gc`, 1 thread; every benchmark method returns its result to JMH. Shares and flat plane times are derived as under [Method](#method) |
| Semantic check | `MaskReadShareBenchmark.requireSameWork` runs in every trial setup and fails the trial unless the five unpack arms return the same pixels and the lit count equals `BinaryMask.cardinality()`. Exact, no tolerance. All 128 trials printed `unpackArmsAgree=true`. `MaskReadShareBenchmarkTest` (35 cases) checks each arm against `get` |
| Work performed | The same setup line prints, per trial, the lit count (812, 115, 491, 0 at 32x32; 3,228, 457, 1,983, 0 at 64x64), the fit outcome (`hypotheses:5` for the circle, `hypotheses:2` for the triangle, `abstain:NO_PRIMITIVE_ABOVE_MARGIN` for noise, `abstain:EMPTY`), the ring count (1, 1, 55 and 222, 0) and `fieldMatchesMask=true`. Unpack allocation matches the array sizes |
| Bound check | A layout change can remove at most the whole mask read, so the gain on a workload is bounded by its share: at most 0.002% of a fit and 9.5% of a trace on shape masks. Every derived gain is below its share |
| Limiter | `pending`: no profiler run shows why the `get` scan is 2.6 to 3.3 times slower than the plane copy. Two bounds checks, a multiply and a shift per pixel against a loop the JIT can copy in bulk is the likely cause, unmeasured. The statement below states no cause |
| Share of end to end | This is the measurement: see the three result tables. It resolves the `pending` field of the layout comparison for the fitter and the tracer |
| Limits | One machine (Apple M2 Pro, arm64), one JDK, four masks per size, sizes 32 and 64, background load. Flat plane and "after" times are derived, not measured. Scans per call come from reading the source, not from a counter |

### Verdict

- Status: `NARROWED`
- Invalid-claim rules that fired: none against the statement below. `IC7` would fire against any wording that calls
  the flat plane or the "after" times measured end to end results; the statement says derived.
- Statement to ship: "In a JMH benchmark on one Apple M2 Pro with Temurin 27.0.1.1, the scan that unpacks a packed
  `BinaryMask` was 0.001% to 0.002% of a `PrimitiveFitter.fit` call and 1.3% to 9.5% of a `Contour.of` call on a
  circle, a small triangle and a noise mask at 32x32 and 64x64. Replacing that scan with a copy from a bare
  `boolean[]` plane would, by derivation, make `Contour.of` 0.9% to 2.7% faster on the circle and the noise mask and
  5.4% and 7.0% faster on the triangle; a word by word unpack of the packed words would recover all but 0.4% to
  2.8% of that. On an empty mask the scan is 61% to 73% of either call."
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
   ns at 32x32 and from 51,273 to 49,252 ns at 64x64, which is 1.4% and 2.8% behind the flat plane and inside the
   rule.
3. **This needs no `visual-geometry/2`.** Both sites are in `monada.neuron.visual` and can read the words through a
   package private method, without the copy that `words()` makes. The mask words, their hashes and the public API
   stay as they are. A public bulk read would be a contract addition and is not proposed.
4. **Empty masks stay outside the rule after the change** (24% to 45% behind for the fitter, 32% for the tracer at
   64x64). The cost is 0.4 to 3.3 µs per call. A read that skips zero words was not measured here and is the
   obvious thing to try in the same change.

The change itself touches core code and is not part of #216, which decides. It belongs in a follow up issue that
measures `ContourBenchmark` and `PrimitiveFitterBenchmark` before and after.

## Limits

- The flat plane and "after" times are arithmetic on separately measured arms. Inlining the unpack into its caller
  can change its cost in either direction.
- The share counts the whole unpack loop, allocation and stores included, so it overstates the time in `get`.
- Two scans per `Contour.of` and one per fit come from reading the source at `304d0be`.
- The triangle is one small shape. The share falls as the work per mask grows (noise) and rises as it shrinks
  (empty); other small shapes will land near the triangle but were not measured.
- One machine, one JDK, two forks, a desktop with background load; one case shows a disturbed fork.
