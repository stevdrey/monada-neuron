# ADR 0054: Keep StrictMath Trigonometry and Evaluate Each Rotation Once

## Status

Accepted (issue #231). ADR 0053 and `visual-geometry/1` stay unchanged, including the V5 budget.

## Context

The numerical contracts of the visual path, the DFT reference ([ADR 0036](0036-deterministic-dft-reference-decomposer.md)),
wave synthesis ([ADR 0042](0042-reference-wave-synthesizer.md)) and scalar resonance
([ADR 0006](0006-deterministic-scalar-resonance-metric.md)) all name `StrictMath`. While building the compositor of #150 a
contributor found that each `StrictMath.sin` or `cos` can allocate 32 bytes, which counts against the V5 budget of
1 KiB beyond the output planes. The options raised were not to count those bytes, or to port fdlibm.

Issue #231 measured the alternatives ([report](../benchmarks/numerical-kernel.md)):

- An fdlibm port returns the same bits in every check on AMD64, allocates nothing for arguments up to `2^19 * pi/2`,
  and halves the cost of an isolated pair on full range angles.
- It removes bytes in several subsystems, but none of them has a budget those bytes break. End to end latency is
  `PENDING`, because a negative control failed. A later replay did not show that drift again, but its protocol did not
  allow it to decide.
- The allocation depends on the JIT profile. Eight renders of a two square composite allocate 0 bytes of scratch in a
  clean process and 2,944 after the fitter has run.
- Keeping the pair of a rotation with its immutable owner removes the repeated scratch with no new kernel. In a model with
  a baseline that keeps nothing, renders of 8 and 256 unchanged layers allocate 92% and 90% less beyond their planes.
- `Math` changes 6.5% of the pairs and breaks two golden tests.

## Decision

1. **`StrictMath` stays the only trigonometry of production code.** No fdlibm port, no global cache and no shared
   numerical abstraction is added. `Math.sin` and `Math.cos` stay out of every path with a bit contract.
2. **The compositor of #150 evaluates each rotation once per immutable owner.** The sine and cosine of a pose belong to
   its layer, and those of a square to its compiled geometry, which layers that share the geometry also share. The
   values and the arithmetic of Section 4.4 do not change.
3. **The V5 budget still counts JDK allocation**, and the measurement says whether the fitter ran in the measured JVM.
   The case that counts is the one after fitting, since the combined arm fits first.
4. **The port stays in `monada-neuron-evaluation` as research.** It is reconsidered, in a new ADR, only when both hold:
   - a stated budget fails because of trigonometry after item 2 has been applied; and
   - the port has passed its tests and the kernel benchmark on native ARM64.

   A latency reason also needs an end to end comparison whose negative controls pass.

## Alternatives Considered

- **Adopt the port everywhere.** Rejected for now. The project would own about 200 lines of numerical code and a third
  party notice, and `monada.neuron.visual` may not refer to another Neuron package, so it would need a second copy or a
  new boundary. In return there is less garbage and no latency gain that holds.
- **Adopt the port in the compositor only.** Rejected: item 2 solves the same problem with less code.
- **Do not count JDK allocation in V5.** Rejected: it changes a frozen gate after seeing a result.
- **A bounded table of rotations.** Rejected: 12.3 KiB before the first hit, above the V5 budget by itself if it is
  created per call, shared mutable state if it is not, and slower when angles are new.
- **Only a fast path for zero.** Not enough: it leaves every rotated layer as it is. The compositor may keep the one it
  has.
- **A correctly rounded library.** Rejected: it cannot return the bits of `StrictMath`. It would be the candidate for a
  future contract that asks for correct rounding.
- **A JVM flag.** Rejected: the host chooses the flags of its JVM.

## Consequences

- No result bit, contract, golden value or public type changes.
- The DFT, synthesis, fitter and scalar resonance paths keep allocating their scratch. It dies young, and no measured
  budget is affected.
- A pose pair costs 16 bytes in its layer, and a compiled geometry 32 bytes in the model of the report. 256 layers over
  four shared geometries keep 16,608 bytes instead of 12,384.
- **Item 2 pays only for layers that are rendered again with the same pose.** For one layer, or a few layers rendered
  once, the whole lifecycle allocates slightly more. When every pose changes, only sharing the geometry saves bytes.
  Rebuilding a geometry because its pose changed costs more than preparing nothing. No change in cycles was shown.
- "Once per render" in Section 4.4 means "at most once per render", as the owner confirmed, so a pair computed earlier may
  be reused. Item 2 needs no change of the contract.
- The numbers are from one AMD64 machine with HotSpot, and from the synthetic composition and the current instance
  renderer, not from the compositor. #150 has to confirm item 2 with its own V5 measurement.

## Follow-Up

- #150: apply item 2 and report V5 allocation for the eight pose case and the 256 layer case, with and without fitting
  first.
- ARM64: replay `TrigVerificationTest` and the kernel benchmark on native hardware.
- OpenJDK: the scratch array could be removed at its source, which would help every caller. Contributing there is a
  separate decision of the owner.
