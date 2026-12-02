# Primitive Fitter Reference (Issue #144, Gate V2)

## Question

Can a bounded, deterministic CPU reference explain the annotated binary masks of `visual-fixtures/1` as a canonical
geometry plus a separate pose, within the frozen geometry thresholds of contract
[`visual-geometry/1`](../specs/visual-geometry-v1.md) Section 9.2, and abstain with the right typed reason on empty,
full, thin, noisy and ambiguous masks (hypothesis H-G1, gate V2)?

**Answer on the validation split: yes, gate V2 is GO.** All 29 gated validation cases pass with the selected
thresholds `τ_fit = 0.80` and `τ_margin = 0.02`; determinism is exact; no false merge. The test split was not read:
it is single use and belongs to issue #151 (contract Section 8.10).

## Fitting is not recognition

A hypothesis says that a posed canonical shape covers the mask with a given IoU. It never names what the mask
depicts. The fitter reads the mask pixels and, for a composite, a host supplied annotation of part and hole kinds;
it never reads a color, a file name, a fixture id or a gold column. The duck fixtures fit as "a composite of two
circles and a triangle", nothing more; the word "duck" exists only in the fixture catalogue, which the fitter cannot
see. `PrimitiveKind` values (`CIRCLE`, `SQUARE`, `TRIANGLE`) are geometry families, not classes. When the evidence
does not single out one geometry the fitter abstains (`AMBIGUOUS`, `NO_PRIMITIVE_ABOVE_MARGIN`) instead of guessing.

## What was built

| Area | Type | Role |
| :--- | :--- | :--- |
| `monada.neuron.visual` (opt in, experimental) | `PrimitiveFitter`, `FitThresholds` | the reference fitter and its two thresholds |
| | `Annotation`, `PrimitiveKind` | host supplied part and hole kinds for a composite fit |
| | `FitResult` (`Hypotheses`, `Abstain`), `AbstainReason`, `ShapeHypothesis` | ranked hypotheses or a typed abstention, never both |
| | package private `PoseFitter`, `CompositeFitter`, `PatternSearch`, `FitCandidate`, `MaskStatistics` | pose search, composite decomposition, bounded search, frozen catalogue, mask scan |
| | `CenterRuleRasterizer` (changed) | now also hands out a `Placement`, so the fitter scores poses with the one implementation of the Section 4.4 arithmetic and without allocating a raster per pose |
| `monada-neuron-evaluation`, `monada.neuron.evaluation.geometry` | `GeometryMetrics` | IoU, boundary set, mean symmetric and Hausdorff boundary distance, pose error (Section 9.1), written from the contract text and sharing no code with the fitter |
| | `PolygonBaseline` | direct mask and convex polygon baselines |
| | `PrimitiveFitterEvaluation`, `PrimitiveFitterRunner` | pass rules, threshold sweep and selection, report |
| `monada.neuron.evaluation.jmh` | `PrimitiveFitterBenchmark` | JMH latency and allocation |

The evaluation classes live in a package of their own because the corpus package `monada.neuron.evaluation.visual` may
not refer to the core visual types it is the gold for (issue #217, `EvaluationVisualBoundaryTest`).

No stage, no `Signal`, no default composition and no persistence changed. `VisualPackageBoundaryTest` still finds no
core class outside `monada.neuron.visual` that refers to it, so the default runtime is unchanged.

## Algorithm

### Decision order (contract Section 4.9)

1. Malformed input (null) throws `IllegalArgumentException`. An annotation over 16 parts or 16 holes is
   `CAP_EXCEEDED`, and a mask that is not square is `SIZE_UNSUPPORTED`, both before any work.
2. `EMPTY` (no foreground pixel); `TOO_SMALL` (foreground box below 2 px in width or height, so a single row or
   column abstains however long it is); `FULL` (foreground fraction `>= 0.999`); for an annotation without holes,
   `PART_COUNT_MISMATCH` when the mask has more 8 connected components than annotated parts.
3. Scoring: every catalogue candidate (circle `0`, square `1`, `T1` to `T3` `2` to `4`) at its best pose, or one
   composite (ordinal `6`) for an annotated fit. The score is the IoU, at the mask's size, of the canonical geometry
   rendered analytically at that pose with the Section 4.4 arithmetic. A candidate whose render would be below two
   pixels on its smaller canonical side (Section 4.3) is never proposed.
4. Candidates below `τ_fit` are dropped: none left is `NO_PRIMITIVE_ABOVE_MARGIN`; two or more whose top two differ by
   less than `τ_margin` is `AMBIGUOUS`; otherwise the ranked list (score descending, ordinal ascending).

### Pose search for one candidate (`PoseFitter`)

- **Seeds** from one `O(N²)` scan of the region: area and centroid (scale from area, translation from centroid); the
  bounding box (scale from the larger box ratio, the box aligned to the side that does not touch the raster border,
  so a shape clipped by the frame keeps its size); and, for circles and squares inside a composite, the deepest pixel
  of a 3-4 chamfer distance transform (the largest inscribed disc).
- **Rotation scan** over the candidate's symmetry period in 5 degree steps (circle: none; square: 90 degrees; `T1`:
  120 degrees; `T2`, `T3`: 360 degrees). Every (rotation, seed) start is scored and the 4 best are refined.
- **Refinement**: a pattern search over `(tx, ty, scale, rotation)` with compound directions: besides each axis, a
  scale about each polygon corner (or each extreme point of the circle) and a rotation about it, which keep that
  anchor fixed. A coordinate search cannot grow a clipped shape away from the edge it already fits, or slide one of
  two touching parts; these moves can. Steps start at 2 px and 8 degrees and halve down to 1/64 px and 0.0625
  degree; at most 2000 evaluations per start.
- **Plateau centering**: an IoU is flat between pixel centers, so a search stops a hair inside one. The final point is
  moved to the middle of its plateau along every search direction, which keeps a later snap to the `2^-12` grid from
  moving an edge across a pixel center.
- **Reported rotation** is reduced to the symmetry period of Section 4.7. A pose turns about `(0.5, 0.5)` while `T1`
  repeats about its centroid, so the reduction moves the translation by `s · (R(θ) - R(θ')) (z - c)`; the reduced
  pose is re scored.

### Annotated composite (`CompositeFitter`)

1. **Parts, greedily**: every remaining annotated kind is fitted to the pixels no placed part explains yet,
   maximizing `covered residual - α · covered background - α · covered pixel centers beyond the raster`, and the best gain is
   placed. Without holes the target is the foreground and `α = 16`, so a part is close to inscribed and a circle that
   straddles two true circles loses. With holes the target is the foreground with enclosed background filled and
   `α = 0.25`, so the outer part may span a hole that touches its edge (a notch) or a corner (an L shape). Equal
   gains are ordered by a bias below one pixel toward the far end of the region (read on the covered pixels, so it
   never moves a pose within one pixel set): one of two touching squares goes to one end and leaves the other end
   to the next part.
2. **Holes, greedily**, the same way on the pixels the parts cover that are background.
3. **Joint refinement** of every pose by pattern search on the composite IoU, with three extra moves of the whole
   composite (translate x, translate y, scale about the mean center), then plateau centering; at most 600
   evaluations per element.
4. The parts and holes are snapped to the grid and canonicalized as one `Composite`; the canonical pose (not grid
   bound) is polished on translation and scale by IoU, the score is the IoU of that canonical geometry at that pose.

The fit never adds or changes an annotated kind, and the annotation order carries no meaning (kinds are sorted before
fitting). When two fitted parts (or holes) snap to one grid shape, which Section 4.2 keeps once, the composite would
hold fewer entries than annotated; the fit then abstains (`NO_PRIMITIVE_ABOVE_MARGIN`) instead of returning it. The
independent verification of this change found such a case by fuzzing random unions of discs.

### Complexity and bounds

| Step | Cost |
| :--- | :--- |
| Mask statistics, components, fill, chamfer | `O(N²)` each, arrays of at most 4096 entries, explicit `int` queue |
| One pose evaluation | `O(w · h)` over the window of the posed unit square, `w · h <= N²`, no allocation per pixel |
| One candidate | at most `starts + 4 · (2000 + centering)` evaluations; starts are at most `72 · 3` |
| One primitive fit | 5 candidates |
| One composite fit | at most `(parts + holes) · 5` candidate fits plus `600 · elements` joint evaluations of `O(N² · elements)`; an annotation at the cap (16 parts and 16 holes) took about 5 s at 64x64 in the verification run |

With `N <= 64`, at most 16 parts and 16 holes, every bound is a constant. All paths are single threaded, use
`StrictMath`, fixed scan orders and stable ties; no randomness, no hash order iteration.

### Conventions decided here

- **Pixel centers and ties**: the fitter renders through the same closed center rule as the fixtures (Section 4.4); a
  pixel center exactly on an edge is inside. Ties among starts keep scan order; ties among candidates keep the lower
  ordinal; ties among greedy kinds keep the lower kind.
- **Anti aliasing**: none. Masks are binary and the catalogue is rendered without anti aliasing, so there is no
  anti alias tolerance to choose; a mask with soft edges would first have to be thresholded by the host, and its
  score would carry the threshold's staircase.
- **Free form triangle**: not proposed (ordinal `5` reserved). A triangle that is not similar to `T1`, `T2` or `T3`
  gets only the scores of those three.

## Threshold selection (`τ_fit`, `τ_margin`)

The rule was fixed in code before the sweep was first run: every pair of `τ_fit ∈ {0.70, 0.75, 0.80, 0.85, 0.90,
0.95}` x `τ_margin ∈ {0.01, 0.02, 0.03, 0.05, 0.08, 0.10}` is applied to the permissive scores of the validation
cases; the pairs with the most gated passes remain; `τ_margin` is the lower median of their margins, then `τ_fit` the
lower median of the fits that remain at that margin. Choosing the middle of the passing region keeps the pair away
from an edge where one case flips. `PrimitiveFitterValidationTest` re runs the rule and checks that it still gives
`FitThresholds.SELECTED`.

| `τ_fit` \ `τ_margin` | 0.01 | 0.02 | 0.03 | 0.05 | 0.08 | 0.1 |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| 0.7 | 29 | 29 | 29 | 28 | 25 | 24 |
| 0.75 | 29 | 29 | 29 | 28 | 25 | 24 |
| 0.8 | 29 | 29 | 29 | 28 | 25 | 24 |
| 0.85 | 29 | 29 | 29 | 28 | 25 | 24 |
| 0.9 | 29 | 29 | 29 | 28 | 25 | 24 |
| 0.95 | 29 | 29 | 29 | 28 | 28 | 28 |

Gated validation passes out of 29. Selected: **`τ_fit = 0.80`, `τ_margin = 0.02`**.

What limits `τ_margin`: a clipped circle (`m-pos-06`, square second at `0.946` and `0.920`) and the scalene `T3`
(`m-pos-23`, `m-pos-24`, `T2` second at `0.944` to `0.966`) abstain as `AMBIGUOUS` from `τ_margin = 0.05` or `0.08`.
`τ_fit` does not bind on validation between `0.70` and `0.95`: positives and composites score `1.0`, noise at most
`0.53`, the ambiguous polygons fit a circle at `0.90` to `0.94`, and abstaining is an accepted answer for them.

**Disclosure.** The algorithm was developed against train and validation results: four design changes (compound
search directions, border aware box seeds, plateau centering, the inscribed composite penalty) were made after
validation and train cases failed. Validation therefore guided development and is not an untouched hold out for the
algorithm; only the threshold pair was selected by the rule above. The test split was never loaded by any code in
this change, so V6 (#151) remains the only held out score.

## Results on validation (gate V2)

| Field | Value |
| :--- | :--- |
| Gated cases | 29 (15 ids at 32 and 64; `m-pos-20` at 32 renders 6 px and is reported, not gated) |
| Passing | **29 of 29** |
| Determinism | exact: two scorings in one JVM give equal results; two fresh JVM runs give the same digest and byte identical `report.md` and `digest.txt` |
| False merges (Section 9.2) | 0 |
| H-G3 (reported for V3) | 7 of 7 positives with rendered extent `>= 24 px` fit their gold canonical geometry exactly |
| Pose error, 10 cases with exact geometry | translation at most `0.520` px (posed centroids), scale ratio within `0.0656`, rotation within `0.844` degrees |

| Case | Group | Gated | Outcome | IoU | Mean bnd px | Hausdorff px | H-G3 | Pose error (px, scale, deg) | Pass | Convex hull IoU, bytes | Geometry bytes | Mask bytes |
| :--- | :--- | :---: | :--- | ---: | ---: | ---: | :---: | :--- | :---: | :--- | ---: | ---: |
| `m-amb-05@32` | ambiguous | yes | circle | 0.9016 | 0.540 | 2.000 | - | - | pass | 0.9167, 30 | 49 | 128 |
| `m-amb-05@64` | ambiguous | yes | circle | 0.9033 | 1.086 | 3.606 | - | - | pass | 0.9571, 38 | 49 | 512 |
| `m-amb-06@32` | ambiguous | yes | circle | 0.9275 | 0.419 | 1.000 | - | - | pass | 0.9388, 30 | 49 | 128 |
| `m-amb-06@64` | ambiguous | yes | circle | 0.9377 | 0.706 | 2.236 | - | - | pass | 0.9617, 46 | 49 | 512 |
| `m-cmp-02@32+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.8797, 38 | 90 | 128 |
| `m-cmp-02@64+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.9094, 56 | 90 | 512 |
| `m-cmp-12@32+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.5532, 22 | 65 | 128 |
| `m-cmp-12@64+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.5652, 38 | 65 | 512 |
| `m-cmp-21@32+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.7018, 22 | 82 | 128 |
| `m-cmp-21@64+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.7623, 38 | 82 | 512 |
| `m-cmp-23@32+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 1.0000, 14 | 73 | 128 |
| `m-cmp-23@64+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 1.0000, 14 | 73 | 512 |
| `m-cmp-24@32+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.9167, 18 | 73 | 128 |
| `m-cmp-24@64+annotation` | composite | yes | composite | 1.0000 | 0.000 | 0.000 | - | - | pass | 0.9148, 18 | 73 | 512 |
| `m-neg-11@32` | negative | yes | NO_PRIMITIVE_ABOVE_MARGIN | - | - | - | - | - | pass | 0.5250, 20 | - | 128 |
| `m-neg-11@64` | negative | yes | NO_PRIMITIVE_ABOVE_MARGIN | - | - | - | - | - | pass | 0.5137, 18 | - | 512 |
| `m-neg-12@32` | negative | yes | NO_PRIMITIVE_ABOVE_MARGIN | - | - | - | - | - | pass | 0.0560, 32 | - | 128 |
| `m-neg-12@64` | negative | yes | NO_PRIMITIVE_ABOVE_MARGIN | - | - | - | - | - | pass | 0.0485, 36 | - | 512 |
| `m-neg-13@32` | negative | yes | TOO_SMALL | - | - | - | - | - | pass | 1.0000, 14 | - | 128 |
| `m-neg-13@64` | negative | yes | TOO_SMALL | - | - | - | - | - | pass | 1.0000, 14 | - | 512 |
| `m-pos-06@32` | positive | yes | circle | 1.0000 | 0.000 | 0.000 | equal | 0.401, 0.9753, 0.000 | pass | 0.9738, 24 | 49 | 128 |
| `m-pos-06@64` | positive | yes | circle | 1.0000 | 0.000 | 0.000 | equal | 0.520, 0.9859, 0.000 | pass | 0.9789, 36 | 49 | 512 |
| `m-pos-13@32` | positive | yes | square | 1.0000 | 0.000 | 0.000 | equal | 0.012, 1.0016, 0.344 | pass | 0.9172, 46 | 53 | 128 |
| `m-pos-13@64` | positive | yes | square | 1.0000 | 0.000 | 0.000 | equal | 0.000, 0.9996, 0.063 | pass | 0.9536, 38 | 53 | 512 |
| `m-pos-20@32` | positive | no | triangle | 1.0000 | 0.000 | 0.000 | - | 0.153, 1.0656, 0.500 | pass | 0.8182, 18 | 61 | 128 |
| `m-pos-20@64` | positive | yes | triangle | 1.0000 | 0.000 | 0.000 | - | 0.142, 0.9811, 0.031 | pass | 0.8333, 22 | 61 | 512 |
| `m-pos-23@32` | positive | yes | triangle | 1.0000 | 0.000 | 0.000 | - | 0.028, 1.0083, 0.844 | pass | 0.7447, 24 | 61 | 128 |
| `m-pos-23@64` | positive | yes | triangle | 1.0000 | 0.000 | 0.000 | equal | 0.014, 1.0011, 0.000 | pass | 0.8166, 34 | 61 | 512 |
| `m-pos-24@32` | positive | yes | triangle | 1.0000 | 0.000 | 0.000 | equal | 0.171, 1.0202, 0.031 | pass | 0.8976, 24 | 61 | 128 |
| `m-pos-24@64` | positive | yes | triangle | 1.0000 | 0.000 | 0.000 | equal | 0.337, 1.0226, 0.000 | pass | 0.9476, 24 | 61 | 512 |

Thresholds per row (Section 9.2): positives IoU `>= 0.98`, composites (annotated) IoU `>= 0.95`, both mean symmetric
boundary `<= 0.5` px and Hausdorff `<= 1.5` px against the fixture mask; negatives an abstain reason in
`gold_abstain`; ambiguous ids the top kind in `gold_accept` or an abstain reason in `gold_abstain`. Geometry bytes are
the fixed layouts of Section 12 plus a 36 byte instance.

## Train split (development evidence, never scored for a gate)

86 of 86 gated train cases pass with the selected thresholds, including the annotated `m-amb-09` and `m-amb-10` (two
overlapping circles, IoU `1.0`), every ring, frame, triangle frame, notch, L shape, snowman, dumbbell and the four duck
poses. Without an annotation `m-amb-09` and `m-amb-10` abstain (`NO_PRIMITIVE_ABOVE_MARGIN`), as their gold allows.

## Negative results and failure cases

- **A 6 px circle is a 6 px square.** `m-pos-04` at 32 (scale `0.1875`, below the 8 px gating floor) renders the
  same pixels as a square; both score `1.0` and the fitter abstains `AMBIGUOUS`. It is reported, not gated, and it is
  the right answer: the pixels do not decide the kind. The core test `twoCandidatesThatExplainTheMaskEquallyAreAmbiguous`
  pins the same effect on a 4x4 block.
- **Kinds are close under clipping.** A circle clipped by two frame edges scores `0.92` to `0.95` as a square, and
  `T3` scores `0.94` to `0.97` as `T2` at 32 px. A larger `τ_margin` would abstain on correct fits; the selected
  `0.02` accepts them. A test case closer than `0.02` would abstain `AMBIGUOUS`.
- **Ambiguous shapes fit a circle, they are not recognized as one.** The pentagon and hexagon (`m-amb-05`, `06`)
  fit a circle at IoU `0.90` to `0.94`; on train the rounded squares fit a circle or a square at `0.94` to `0.98`
  and the ellipse a circle at `0.90`. Their gold accepts that, and the hypotheses fail the primitive geometry rows
  (Hausdorff up to `3.6` px), which do not apply to them. `m-amb-07` (a circle with a 4 px center hole) fits the
  circle at `0.991` and `0.998` with a Hausdorff distance of `21.5` px at 64, because the hole is inside the shape:
  IoU and the boundary distance disagree on purpose.
- **No free form triangle, no unsupervised decomposition.** A non catalogue triangle and an unannotated union of
  parts get only catalogue scores; the two overlapping circles abstain without an annotation.
- **Hand crafted features.** Anti aliased, perspective or noisy silhouettes are out of scope: the score is an IoU on
  hard pixels, the seeds assume a single region, and the search assumes a similarity pose. Salt noise at 5% and
  coin flip noise both abstain (best IoU `0.09` and `0.53`).
- **Cost.** Noise masks at 64 are the slowest case (every pose search runs to its budget); see the latency below.

## Baselines

Per case in the table above: the **direct mask** (one bit per pixel: 128 bytes at 32, 512 at 64, IoU `1.0` by
construction) and a **convex polygon** (the convex hull of the foreground pixel corners, re rasterized with the center
rule; 4 byte header, 2 byte vertex count, 2 bytes per vertex). The convex polygon stands in for the Douglas Peucker
contour polygon of Section 12, which needs the contours of #145. On validation it reaches IoU `0.74` to `0.98` on the
positives (the pixel staircase of a hull costs a triangle the most), `0.55` to `1.0` on composites (a hull cannot hold
a gap between parts), at 14 to 56 bytes; the fitted geometry reaches IoU `1.0` on every positive and composite at 49
to 90 bytes. Bytes are reported, never gated.

## Latency and allocation

Wall clock of one fit inside the runner (`System.nanoTime()`, one thread, one run per case; written to
`latency.md`, apart from `report.md` and `digest.txt`, which are byte identical across runs): the first validation
scoring includes JIT warm up, the second runs after it, and train runs last:

| Scoring | Size | Cases | Median ms | Max ms |
| :--- | ---: | ---: | ---: | ---: |
| validation, first (cold JIT) | 32 | 15 | 39.20 | 209.04 |
| validation, second (warm) | 32 | 15 | 30.51 | 131.60 |
| train, after validation | 32 | 44 | 40.18 | 194.18 |
| validation, first (cold JIT) | 64 | 15 | 188.66 | 1134.62 |
| validation, second (warm) | 64 | 15 | 120.92 | 777.76 |
| train, after validation | 64 | 44 | 154.74 | 1115.24 |

JMH (`PrimitiveFitterBenchmark`, 2 forks, 5 warm up and 5 measurement iterations of 1 s, average time, 1 thread,
`-prof gc`):

| Size | Workload | Time ms/op (± 99.9%) | Allocation KB/op (± 99.9%) |
| ---: | :--- | ---: | ---: |
| 32 | circle | 87.0 ± 37.4 | 1336 ± 362 |
| 32 | triangle | 39.7 ± 16.8 | 746 ± 2 |
| 32 | composite | 42.2 ± 9.5 | 1296 ± 3 |
| 32 | noise | 177.1 ± 61.2 | 1343 ± 0 |
| 64 | circle | 642.8 ± 284.9 | 1158 ± 12 |
| 64 | triangle | 309.7 ± 98.0 | 1368 ± 377 |
| 64 | composite | 276.1 ± 155.6 | 2159 ± 221 |
| 64 | noise | 617.4 ± 263.5 | 2482 ± 0 |

The error bars are wide (up to ±45%): the run shared a laptop CPU with no frequency pinning, so read the times as orders of magnitude (tens of ms at 32, hundreds at 64), not as precise figures. Allocation comes from one small placement object, a few seed arrays and lambda captures per pose evaluation, not from rasters; reusing a mutable placement is the obvious reduction if a later issue needs it. Noise at 64 is the worst case because every pose search spends its budget on a full raster window. Raw JSON: `monada-neuron-evaluation/build/reports/jmh/primitive-fitter.json` (build output, not committed).

Contract Section 9.2 sets no latency or allocation budget for the fitter; nothing here gates.

## Reproduction

```bash
# Score train and validation, select the thresholds, judge V2, write the report under
# monada-neuron-evaluation/build/visual-primitive-fitter/ (exit status 0 when V2 is GO)
./gradlew :monada-neuron-evaluation:runPrimitiveFitterEvaluation

# The V2 test and the fitter unit tests, also part of ./gradlew test
./gradlew :monada-neuron-evaluation:test --tests 'monada.neuron.evaluation.geometry.*'
./gradlew test --tests 'monada.neuron.visual.*'

# JMH latency and allocation (JMH writes the JSON relative to the module directory and does not create it)
mkdir -p monada-neuron-evaluation/build/reports/jmh
./gradlew :monada-neuron-evaluation:jmh \
  -PjmhArgs='PrimitiveFitterBenchmark -prof gc -rf json -rff build/reports/jmh/primitive-fitter.json'
```

## Report fields (contract Section 13)

| Field | Value |
| :--- | :--- |
| Contract version | `visual-geometry/1` |
| Manifest version and sha256 | `visual-fixtures/1`, `431a6053c9817457985c705fc83fb5d13aabbe5006271baebb4773409c5a1759` |
| Split key and per id split | `visual-fixtures/1`; the per case tables name each id; validation scored, train reported, test not read |
| Seeds | none drawn by the fitter; the fixture seeds are those of `visual-fixtures/1` |
| Arms and selection | not applicable (#151); `τ_fit = 0.80`, `τ_margin = 0.02` by the rule above |
| Thresholds and sources | Section 9.2 rows quoted above; gating floor `8` px and H-G3 floor `24` px from Section 4.3 |
| Pose error statistics | above |
| JDK | Eclipse Adoptium `27.0.1.1+4` |
| OS and architecture | Linux `7.3.6-300.fc45.x86_64`, `amd64` |
| CPU model | AMD Ryzen 7 7730U with Radeon Graphics |
| Available processors | 16 (the fitter is single threaded) |
| Heap and GC | max heap 8241807360 bytes, default collector; JVM arguments `--add-modules=jdk.incubator.vector -Dfile.encoding=UTF-8 -Duser.country=US -Duser.language=en -Duser.variant` |
| JMH settings | above |
| `cwebp` version | not used |
| Neuron commit | `906083e-dirty` (the uncommitted change of issue #144 on top of `906083e`) |
| Determinism | exact: `6dff7f30436b271ffd364d6556583ad431a10c3236cb76e898d63b14393b1196` (SHA-256 of every permissive validation result) from two fresh JVM runs and from two scorings within each run; `PrimitiveFitterValidationTest` repeats the in JVM check |
| Negative results | the section above |
