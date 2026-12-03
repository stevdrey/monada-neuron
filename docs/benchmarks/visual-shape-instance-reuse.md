# Shape Instance Reuse in Memory (Issue #146)

## Question

Contract `visual-geometry/1` says one canonical `VisualGeometry` serves many placements, and issue #146 ships the
`ShapeInstance` that makes it so. What does one more placed shape cost in memory when it refers to a shared geometry,
compared with a copy of the geometry per placement and with a rendered raster per placement? Does the total grow as
geometries plus instances, O(G + I), and not as their product?

**Scope of the claim.** Everything here is reference reuse on the Java heap of one process. It is not a measurement
of Monada Resonance Store, of persistence, of deduplication on disk or of bytes in any file format, and it supports
no statement about them. Neuron keeps no registry of geometries; the sharing below is a caller holding one object.

## Workload

- **Shapes.** One geometry: the scalene catalogue triangle `T3`. Five geometries: `Circle(0.5, 0.5, 0.5)`,
  `Square(0.5, 0.5, 1, 0)` and the catalogue triangles `T1`, `T2`, `T3` (Section 4.8 item 4). Each is canonicalized
  once in the trial setup.
- **Poses.** The eight non circle `gold_transform` values of Section 8.4, taken in order and repeated; instance `i`
  has ordinal `i`.
- **Parameters.** `geometries` in `{1, 5}`, `instancesPerGeometry` in `{1, 8, 64, 256}`, `size` in `{32, 64}`. Only
  the raster and render arms read `size`; the other two arms were run at both values and gave the same numbers.
- **Arms.**
  1. `instancesByReference`: build every `ShapeInstance` on the shared geometries, each with a fresh `Transform2D`,
     into a `ShapeInstance[]`.
  2. `geometryCopyPerInstance`: the same, but each instance gets a fresh geometry from `VisualGeometry.canonicalize`,
     the only way to copy one. A geometry carries its 64x64 witness mask.
  3. `rasterPerInstance`: render every instance at `size` through `InstanceRasterizer` and keep a `BinaryMask[]`,
     the representation with no geometry at all.
  4. `renderOneInstance`: one `InstanceRasterizer.render` of `T3` at pose 5 (turned 30 degrees).
- **Paths not reached.** Composites, the three pose operations (each also allocates a `Result.Ok`), rejected
  renders, instances that are wholly clipped, more than 1,280 instances, any size other than 32 and 64, and several
  threads.

## Command

```bash
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='ShapeInstanceReuseBenchmark -f 2 -wi 5 -i 5 -prof gc -rf json -rff build/reports/jmh/shape-instance-reuse.json'
```

`ShapeInstanceReuseBenchmark` (`monada-neuron-evaluation`, `monada.neuron.evaluation.jmh`): average time, 2 forks, 5
warm up and 5 measurement iterations of 1 s per fork (10 measured iterations per case), 1 thread, `-prof gc` for
normalized allocation. 64 cases, 21 min 49 s in total. The raw result is written to
`monada-neuron-evaluation/build/reports/jmh/shape-instance-reuse.json` (build output, not committed).

## Environment

Printed by `.agents/skills/monada-neuron-evaluation-benchmarking/claim-environment.sh --java <toolchain java>` right
before and right after the run.

| Item | Value |
| --- | --- |
| Captured (UTC) | 2026-12-02T21:29:26Z before, 2026-12-02T21:51:17Z after |
| JDK | Eclipse Adoptium, OpenJDK 64-Bit Server VM, 27.0.1.1+4 (the Gradle toolchain JDK); JMH 1.37 |
| JVM flags | `--add-modules jdk.incubator.vector` (the `jmh` task default; the benchmark uses no vector code), default GC and heap; `JAVA_TOOL_OPTIONS` and `JDK_JAVA_OPTIONS` unset |
| Object layout | `UseCompactObjectHeaders = true` and `UseCompressedOops = true`, both as this JDK sets them without a flag (`-XX:+PrintFlagsFinal`); 8 byte object alignment |
| OS / architecture | Darwin 27.2.0, arm64 |
| CPU | Apple M2 Pro, 10 logical CPUs, NEON (the benchmark is single threaded) |
| Memory | 16.0 GiB |
| Load average (1, 5, 15 min) | 6.82 4.18 3.49 before, 2.60 2.68 2.92 after: the run started right after a full test run on a desktop machine. Allocation per operation does not depend on load; the times do |
| Neuron revision | `db4b3c70f4c2e868f2c30aa49ec479b78eca37d1` plus the uncommitted #146 change (the run predates the rebase of #146 onto #145, which changed none of the three measured files); SHA-256 prefixes `ShapeInstanceReuseBenchmark.java` `a79fbd113d8b1ed2`, `ShapeInstance.java` `0498c0952c87513f`, `InstanceRasterizer.java` `1c52467a4f74b7c6` |

## Results

Allocation is `gc.alloc.rate.norm` in bytes per operation, the JMH mean over 10 iterations in 2 forks. Its 99.9%
error is below 3 B in every row but one, which is marked. Time is the JMH mean ± the 99.9% error.

### Bytes allocated per operation

| Arm | Size | Geometries | 1 instance each | 8 each | 64 each | 256 each |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `instancesByReference` | any | 1 | 80 | 560 | 4,368 | 17,424 |
| `instancesByReference` | any | 5 | 352 | 2,736 | 21,776 | 87,056 |
| `geometryCopyPerInstance` | any | 1 | 1,336 | 10,609 | 84,757 | 338,978 |
| `geometryCopyPerInstance` | any | 5 | 5,801 | 46,325 | 370,486 | 1,481,892 |
| `rasterPerInstance` | 32 | 1 | 240 | 1,840 | 14,609 | 58,389 |
| `rasterPerInstance` | 32 | 5 | 1,520 | 12,081 | 96,536 | 386,094 |
| `rasterPerInstance` | 64 | 1 | 624 | 4,991 (± 191) | 39,190 | 156,712 |
| `rasterPerInstance` | 64 | 5 | 3,440 | 27,444 | 219,437 | 877,698 |

### Bytes per added instance

`(bytes at 256 − bytes at 8) / 248` at one geometry, and the same difference divided by `5 · 248` at five. The
computed column is counted by hand from the field lists at the object layout above (8 byte header, 4 byte
references, 12 byte array header, 8 byte alignment) and is what stays reachable from the returned array.

| Arm | Size | Measured, 1 geometry | Measured, 5 geometries | Computed retained | What the computed bytes are |
| --- | ---: | ---: | ---: | ---: | --- |
| `instancesByReference` | any | 68.0 | 68.0 | 68 | `ShapeInstance` 24, `Transform2D` 40, array slot 4 |
| `geometryCopyPerInstance` | any | 1,324.1 | 1,157.7 | 692 for `T3` | the 68 above, plus `VisualGeometry` 16, `Triangle` 56, `BinaryMask` 24 and its `long[64]` 528 |
| `rasterPerInstance` | 32 | 228.0 | 301.6 | 172 | `BinaryMask` 24, `long[16]` 144, array slot 4 |
| `rasterPerInstance` | 64 | 611.8 | 685.7 | 556 | `BinaryMask` 24, `long[64]` 528, array slot 4 |

Reading the table:

- The reference arm measures exactly its computed size, 68 bytes per instance, at one geometry and at five. Its
  whole allocation is the array plus 64 bytes per instance: `12 + 4 · I` rounded up to a multiple of 8, plus
  `64 · I`, gives 80, 560, 4,368 and 17,424 for `I` of 1, 8, 64 and 256, and 87,056 for 1,280 instances, each equal to the measured
  value. Nothing in it grows with the number of geometries. The geometries themselves are held once (624 bytes for
  `T3` by the same count), so the total is `G` geometries plus `I` instances, O(G + I).
- The geometry copy arm allocates 1,324 bytes per added instance, 19.5 times the reference arm. That number counts
  short lived objects of `canonicalize` too, so it is an upper bound on what a copy keeps. The computed retained
  size of a copy is 692 bytes, 10.2 times the reference arm. The claim below uses the measured values and the
  thresholds of the spec, and holds on the computed value as well.
- The raster arm keeps 172 bytes per instance at 32x32 and 556 at 64x64 by the count. The measured values are 56
  bytes higher at one geometry at both sizes. That excess is short lived allocation on the render path and is not
  attributed: the candidates are the `ShapeInstance` (24 bytes), its `Transform2D`, the `Result.Ok`, the
  rasterizer's `Placement` (56 bytes on its own) and its compiled point test, and escape analysis decides which of
  them are allocated at all. No allocation profiler was run, so do not budget on any one of them. At five
  geometries the measured value is higher still, and that gap is not explained here.

### Time

| Arm | Size | Geometries | 1 instance each | 8 each | 64 each | 256 each |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `instancesByReference`, µs | any | 1 | 0.0070 ± 0.0000 | 0.0422 ± 0.0004 | 0.3241 ± 0.0065 | 1.284 ± 0.025 |
| `instancesByReference`, µs | any | 5 | 0.0262 ± 0.0005 | 0.2021 ± 0.0033 | 1.653 ± 0.013 | 6.746 ± 0.080 |
| `geometryCopyPerInstance`, µs | any | 1 | 11.28 ± 0.25 | 91.60 ± 2.99 | 708.7 ± 21.7 | 2,803 ± 62 |
| `geometryCopyPerInstance`, µs | any | 5 | 93.41 ± 1.61 | 741.0 ± 8.2 | 5,909 ± 41 | 23,550 ± 242 |
| `rasterPerInstance`, µs | 32 | 1 | 4.009 ± 0.083 | 26.16 ± 0.15 | 209.5 ± 1.3 | 838.0 ± 5.7 |
| `rasterPerInstance`, µs | 32 | 5 | 17.28 ± 0.19 | 148.2 ± 1.8 | 1,184 ± 16 | 4,678 ± 76 |
| `rasterPerInstance`, µs | 64 | 1 | 20.12 ± 0.11 | 120.4 ± 1.2 | 950.0 ± 9.3 | 3,792 ± 33 |
| `rasterPerInstance`, µs | 64 | 5 | 67.76 ± 0.63 | 562.6 ± 8.8 | 4,505 ± 66 | 17,949 ± 328 |

The first two arms were measured at `size` 32 and 64 with the same result inside the error; the table shows the 32
rows.

`renderOneInstance` does not read `geometries` or `instancesPerGeometry`, so it ran eight times per size:

| Size | Trials set up with 1 geometry | Trials set up with 5 geometries | Allocation |
| ---: | ---: | ---: | ---: |
| 32 | 3.18 to 3.19 µs (errors up to ± 0.11) | 4.50 to 4.53 µs (errors up to ± 0.05) | 240 B |
| 64 | 12.87 to 13.18 µs (errors up to ± 0.52) | 18.94 to 18.99 µs (errors up to ± 0.19) | 624 B |

The render is the same work in both columns (one `T3` at pose 5), yet it is about 1.4 times slower in forks whose
setup canonicalized five kinds of shape. The cause is not measured. A likely one is a type profile effect: after
that setup the JIT has seen several primitive kinds at the point test call site, so the call is no longer to one
known type, and the one geometry column is then the best case. The numbers are reported as a range and no statement
rests on the difference. The contract's budget for one render at 64x64 is 1 ms (Section 9.2, reported,
not gated). The slowest measured case is 18.99 µs, about 53 times under it, so the follow up of spec 0015 (evaluate
the pixel window of #144 when the full scan exceeds the budget) is not triggered.

## Claim evidence: instances that share a geometry by reference

Standard: `.agents/skills/monada-neuron-evaluation-benchmarking/SKILL.md`, "Claim Evidence Report".

| Field | Value |
| :--- | :--- |
| Claim | "At one geometry, by `(bytes at 256 − bytes at 8) / 248` on `gc.alloc.rate.norm`, the reference arm allocates under 128 bytes per added instance and the geometry copy arm more than 512 bytes per added instance. This is in memory reference reuse only." Written in spec 0015 (AC-13) on 2026-11-30, before the benchmark existed |
| Source | This document and contract `visual-geometry/1` Section 15.1, entry `/1` (issue #146) |
| Target metric and decision | `gc.alloc.rate.norm`, bytes per operation, turned into bytes per added instance. Decision: whether the reuse statement of issue #146 ("O(G + I), not duplicated O(G · I) canonical buffers") may ship as measured |
| Baseline | `geometryCopyPerInstance`: one `VisualGeometry.canonicalize` per instance, as the class ships. `rasterPerInstance` is a second baseline with no geometry |
| Variant | `instancesByReference`: `new ShapeInstance(sharedGeometry, new Transform2D(...), i)`, as the record ships |
| Tuning of each side | Same JMH forks, same flags, same thread, same shapes, same poses, same array type. No side has a flag the other lacks |
| Workload | See [Workload](#workload), including the paths not reached |
| Commands | See [Command](#command) |
| Environment | See [Environment](#environment) |
| Method | JMH 1.37, `-bm avgt -f 2 -wi 5 -i 5 -r 1s -prof gc`, 1 thread; every benchmark method returns its array or result to JMH |
| Semantic check | `ShapeInstanceReuseBenchmarkTest` runs the setup and each arm once as plain methods at 5 geometries and 8 instances each: the reference arm and the copy arm return arrays that are equal element by element (same geometry by exact canonical primitive, same pose, same ordinal). Exact, no tolerance. The render path itself is checked against the frozen fixtures bit for bit in `ShapeInstanceFixtureReplayTest` (96 rows) |
| Work performed | The same test counts geometry objects by identity: 5 distinct objects behind the 40 instances of the reference arm, 40 behind the 40 of the copy arm, and 40 non empty masks of the requested size from the raster arm. The measured reference allocation equals the arithmetic of the object sizes to the byte at all eight parameter pairs, so no instance was removed by the compiler |
| Bound check | The reference arm cannot allocate less than its retained 68 bytes per instance, and measures 68.0. The copy arm cannot allocate less than its retained 692 bytes, and measures 1,324.1; the excess is transient allocation inside `canonicalize`, which the profiler counts by design. Both are within their bounds |
| Limiter | `not required`: the statement explains no speedup and adopts no design. The design (a shared reference) is fixed by the contract; this run measures its cost |
| Share of end to end | `pending`, and excluded by the narrowed statement: this is a microbenchmark, and the compositor (#150) and the ablation runner (#151) that would hold instances in a real path do not exist yet |
| Limits | One machine (Apple M2 Pro, arm64), one JDK (Temurin 27.0.1.1+4) with compact object headers and compressed references on; another header or pointer layout changes every byte count. Four shape kinds, no composite. Allocation, not a heap histogram: retained sizes are computed, and only the reference arm's is confirmed by an exact match |

### Results

| Metric | Size | Baseline (geometry copy) | Variant (by reference) | Gain (baseline/variant, lower is better) | Result |
| :--- | ---: | ---: | ---: | ---: | :--- |
| Bytes allocated per added instance, 1 geometry | any | 1,324.1 (error below 1 B per operation) | 68.0 (error 0) | 19.5 | better |
| Bytes allocated per added instance, 5 geometries | any | 1,157.7 | 68.0 | 17.0 | better |
| Bytes retained per added instance, computed, `T3` | any | 692 | 68 | 10.2 | better (computed, not measured) |

Against the thresholds of the claim: 68.0 is under 128, and 1,324.1 is above 512.

### Verdict

- Status: `NARROWED`
- Invalid-claim rules that fired: none. `IC7` does not fire because the statement says microbenchmark.
- Statement to ship: "In a JMH microbenchmark on one Apple M2 Pro with Temurin 27.0.1.1+4, each added
  `ShapeInstance` that refers to a shared `VisualGeometry` allocated 68 bytes (the instance, its pose and its array
  slot), at one geometry and at five, while giving each instance its own canonicalized copy of the scalene triangle
  `T3` allocated 1,324 bytes per added instance and keeps 692 by a count of its fields. This is reference reuse on
  the Java heap only: it says nothing about Monada Resonance Store, persistence or bytes on disk. The share of any
  end to end path is not measured."
- Pending fields and what would resolve them: Share of end to end (a run through #150's compositor or #151's
  runner once they exist).

## Limits

- One machine, one JDK, two forks. The byte counts follow from the object layout of this JDK; the times are a
  comparison, not a portable constant, and the run started on a loaded machine.
- `gc.alloc.rate.norm` counts every allocated byte, kept or not. Only the reference arm's retained size is
  confirmed by measurement; the copy and raster arms' retained sizes are computed.
- A raster per instance loses the geometry, so it is not a substitute for an instance: it cannot be rendered at
  another size or pose. It is listed for scale only (172 bytes at 32x32, 556 at 64x64, against 68).
- Issue #216 (the `BinaryMask` layout for `visual-geometry/2`) may use the `rasterPerInstance` rows.
