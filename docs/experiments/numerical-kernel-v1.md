# Numerical Kernel Alternatives: Protocol v1 (Issue #231)

Written before any measurement of this study. Results live in
[numerical-kernel.md](../benchmarks/numerical-kernel.md), which also records the SHA-256 of this file as it stood when
the first measured run started, and every later deviation.

## Question

Does replacing or avoiding `StrictMath.sin` and `StrictMath.cos` reduce allocation or latency in Monada Neuron without
changing one result bit, and is the benefit local to a workload or project wide?

## Terms

- **StrictMath compatible**: the same `double` bits as `StrictMath` for the same argument.
- **Deterministic**: the same bits on every platform. A deterministic kernel need not be StrictMath compatible.
- **Correctly rounded**: the `double` nearest the exact value. fdlibm, and so `StrictMath`, is not correctly rounded.
- **Compatible lane**: candidates that claim StrictMath compatibility. Only these can be recommended under the current
  contracts.

## Candidates

| Id | Candidate | Lane |
| --- | --- | --- |
| `STRICT` | `StrictMath.sin`, `StrictMath.cos` | reference |
| `ZERO_FAST` | `cos = 1`, `sin = x` when `x == 0`, else `STRICT` | compatible |
| `PREPARED` | the pair computed once per immutable layer by `STRICT` and kept with it | compatible |
| `MEMO` | exact, bounded, caller owned direct mapped table keyed by the raw bits of the angle, `STRICT` on a miss | compatible |
| `PORT` | fdlibm 5.3 sin and cos from the Netlib C source, reduction kept in locals, `STRICT` above `2^19 * pi/2` | compatible |
| `PORT_SHARED` | the same, one reduction for the pair, written to a caller owned `double[2]` | compatible |
| `PREPARED_PORT` | `PREPARED` filled by `PORT_SHARED` | compatible |
| `MATH` | `Math.sin`, `Math.cos` | control, not compatible |
| `IDENTITY` | returns the argument | control for loop cost |
| JVM flags | `STRICT` with escape analysis off, a larger C2 inline limit, C1 only, and a second distribution | configuration |

Screened on paper only, with the reason recorded in the report: CORDIC, fixed point, RLIBM and CORE-MATH style kernels,
adaptive precision, SIMD, an upstream JDK change. They need a new numerical contract, an experimental API or a third
party release.

## Numerical checks

Candidates against `StrictMath` on raw bits, seeds fixed in the code:

1. uniform random bit patterns, uniform angles in `(-pi, pi]` and in `[-1000, 1000]`;
2. every neighbor within 1,000 ULP of every branch threshold of the algorithm and of `k * pi/4` for `k` in `[-64, 64]`;
   64 ULP around `k * pi/2` for `k` up to `2^19 + 2`;
3. signed zeros, subnormals, infinities, NaN, the largest finite values;
4. every DFT angle `(2 * pi * m) / N` for `N` in `[1, 4096]`, which is the whole domain of the twiddle tables.

An independent `BigDecimal` oracle gives the ULP error of `StrictMath` and `Math`, and how often the correctly rounded
value differs from `StrictMath`.

**Negative controls**: `MATH`, and `STRICT` moved by one ULP, must be caught by the bit comparison.

**Downstream**: masks rendered with the arithmetic of `visual-geometry/1` Section 4.4, DFT tables, and the whole test
suite run against a disposable copy of the core whose `StrictMath.sin` and `StrictMath.cos` calls are replaced.

## Performance workloads

JMH, average time, 2 forks, 5 warm up and 5 measurement iterations, `-prof gc`, one thread, default GC.

- **Kernel.** 4,096 prepared angles per operation; sin, cos and pair. Distributions: `ZERO`; `SMALL` (`|x| < pi/4`);
  `SMALL_POLLUTED` (`SMALL`, after the profile has seen large angles); `POSE` (uniform in `(-pi, pi]`); `REPEATED`
  (`POSE`, 64 distinct values).
- **Synthetic composition.** *Not the compositor of #150.* One operation is a whole lifecycle: build `L` layers from raw
  poses, then render `R` times, replacing a share `C` of the layers with newly rotated ones before every render but the
  first. Each render allocates four `double` planes, as the V5 budget counts them. Layers cycle through a circle, a
  triangle, a square with its own rotation and a composite of a circle and such a square. Preparation is inside the
  operation. Workloads `(L, R, C, size)`: `(1,1,0,32)`, `(8,1,0,64)`, `(8,100,0,64)`, `(8,100,100,64)`, `(10,100,50,32)`,
  `(100,10,10,32)`, `(256,1,0,64)`, `(256,10,100,64)`, `(8,1000,0,32)`, all with unique nonzero rotations, and
  `(8,100,0,64)` with the pose mix of Section 8.4 (5 of 8 unrotated).
- **End to end.** The existing benchmarks of the repository, unchanged, against three copies of the core at one revision:
  untouched, `PORT`, `MATH`. The copies alternate over two rounds. Primitive fitter, shape instance render, spectral and
  scalar resonance, 1D and 2D DFT, wave synthesis, cognitive cycle. Haar 1D and 2D are negative controls: they call no
  sin or cos, so any difference there is noise.

No benchmark or check scores the reserved visual test split. Inputs are synthetic.

## Decision criteria

Fixed here; they change no existing gate.

- **Compatible lane**: zero bit differences in every check above, plus an argument that covers the whole domain.
- **Worth adopting**: at least 50% less allocation on the affected path, or at least 20% lower local latency, or at
  least 5% lower end to end latency on a representative workload.
- **Regression**: more than 3% slower with intervals that do not overlap, and larger than the negative controls show.
- **No measurable difference**: the 99.9% intervals overlap.
- **Verdict per candidate**: global adoption (the end to end criterion holds on workloads of at least two subsystems),
  local adoption (it holds, or the allocation criterion holds and matters to a stated budget, on one), further research,
  or rejection.
- Evidence from one architecture cannot give a pass on cross platform determinism. It is listed as missing.
