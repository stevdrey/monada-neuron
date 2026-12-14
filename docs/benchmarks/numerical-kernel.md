# Numerical Kernel Alternatives to StrictMath (Issue #231)

Protocol: [numerical-kernel-v1.md](../experiments/numerical-kernel-v1.md), fixed before the first run, and
[amendment 1](../experiments/numerical-kernel-v1-amendment.md), fixed before the second. Decision:
[ADR 0054](../adr/0054-keep-strictmath-trigonometry.md). No production code changed.

The review of the harness led to a [replay](#replay-with-the-corrected-harness) under
[amendment 2](../experiments/numerical-kernel-v1-amendment-2.md). **Run 2** below means the earlier performance run. Its
numbers are kept as they were published; where both exist, the replay is the evidence.

## Summary

- **The allocation is real and is not always there.** `StrictMath.sin` and `StrictMath.cos` allocate 32 bytes each
  (64 per pair) once the JIT has seen an angle past pi/4. Before that C2 removes it. The same render can therefore
  allocate 0 or 2,944 bytes of scratch depending on what ran earlier in the process.
- **An exact kernel without allocation exists.** A port of the Netlib fdlibm source returned the bits of `StrictMath`
  in every comparison and costs half the cycles per pair on full range angles (33.1 against 66.1 in the replay).
- **It is not worth adopting now.** It removes 36% to 100% of the bytes of the fitter, the 1D DFT, spectral and
  scalar resonance, and wave synthesis, but no budget of those paths asks for it, and the end to end latency verdict is
  **`PENDING`**: a negative control failed in run 2, and the replay was not allowed to decide it. It also cannot be shared with `monada.neuron.visual` without breaking a tested boundary.
- **For the compositor of #150 no new kernel is needed.** Evaluating each rotation once and keeping the pair with its
  immutable owner removes the repeated scratch with `StrictMath` itself. This holds for layers rendered more than once
  without a new pose, and costs 16 bytes for each layer and 32 for each geometry. It does not pay for a single render of
  a few layers.
- **`Math` is rejected.** It changes 6.5% of the pairs by one ULP and breaks two golden tests.
- **Missing:** native ARM64, which is a condition for ever adopting the port, and any JIT other than HotSpot C1 and C2.

Run 2, with pooled intervals:

| Candidate | Same bits | Cycles per pair, full range | Bytes per pair | Verdict |
| --- | --- | ---: | ---: | --- |
| `STRICT` | reference | 65.0 ±2.1 | 64 | keep |
| `PREPARED` | yes, same calls | 0 after preparation | 0 after preparation | **local adoption**, for #150, narrowed to layers rendered again |
| `PORT` | yes | **32.1 ±0.3** | **0** | **further research**, with triggers |
| `PORT_SHARED` | yes | 35.7 ±0.2 | 0 | rejected: behind `PORT` on every distribution |
| `PREPARED_PORT` | yes | as `PREPARED` | 0 | rejected: adds a kernel to save only the first evaluation |
| `MEMO` (512 slots) | yes | 101.2 ±2.6 on misses, 12.1 ±0.8 on hits | 64 on a miss | rejected |
| `ZERO_FAST` | yes | 70.4 ±6.1 | 64 | rejected as a general kernel |
| `MATH` | **no** | 57.2 ±0.3 | 0 | rejected |
| JVM flag `FreqInlineSize=1000` | yes | 42.6 ±0.2 | 0 | rejected: a library cannot set it |

Cycles include about 3 for the loop and the read of the angle.

Pareto front among the compatible kernels, on cycles, bytes per call and retained bytes: `PORT` when angles are new,
`PREPARED` when they repeat. The others are dominated. The front leaves out the cost of owning about 200 lines of
numerical code, which is why the front is not the decision.

## Numerical results

Arguments whose sine or cosine has other bits than `StrictMath`. Each argument checks both functions.

| Check | `PORT` and `PORT_SHARED`, each | `ZERO_FAST` and `MEMO`, each | `MATH` | One ULP control |
| --- | ---: | ---: | ---: | ---: |
| random bit patterns | 0 of 2,147,483,648 | 0 of 16,777,216 | 549,178 of 16,777,216 | 16,768,953 |
| uniform in `[-pi, pi)` | 0 of 2,147,483,648 | 0 of 16,777,216 | 1,097,252 of 16,777,216 | all |
| uniform in `[-1000, 1000)` | 0 of 2,147,483,648 | 0 of 16,777,216 | 1,097,714 of 16,777,216 | all |
| special values and thresholds, ±1,000 ULP | 0 of 308,170 | 0 of 308,170 | 27,330 | 308,167 |
| `k * pi/2` for `k` to `2^19 + 2`, ±64 ULP | 0 of 135,266,820 | 0 of 135,266,820 | 1,365,152 | all |
| approaches to `k * pi/2`, every binary distance | 0 of 377,488,800 | 0 of 377,488,800 | 11,174,760 | all |
| every twiddle angle for `N` in 1 to 4096 | 0 of 8,390,656 | 0 of 8,390,656 | 551,344 | all |

The samples do not prove the port. The argument for the whole domain is: `StrictMath` is specified to return what
fdlibm returns; Java arithmetic is strict IEEE 754; the port runs the same operations in the same order; and above
`2^19 * pi/2` it calls `StrictMath` (and allocates). The samples look for transcription errors.

**Counterexamples.** `Math` differs at `x = 1.9159437109711526`, and at `x = 4.1887902047863905`, a twiddle angle. The
error is one ULP; the bit contract does not allow it.

**What another kernel does downstream.**

- Masks, 262,144 random poses and 262,144 on a lattice that puts pixel centers on edges: `PORT_SHARED` 0 changed, `MATH`
  0 changed. The one ULP control changes none of the random masks but 18,655 of the lattice ones, by up to 84 pixels.
  Random poses are too easy to certify a kernel.
- Phase score `(1 + cos d) / 2`, one million: `PORT_SHARED` 0, `MATH` 22,312, by at most 1.1e-16.
- The whole test suite against copies of the core (2,506 tests without the Store adapter):
  - untouched: 0 failures;
  - `PORT`: 1 failure, `VisualPackageBoundaryTest.noVisualClassRefersToANeuronTypeOutsideThePackage`. It is not
    numerical: the visual package may not refer to another Neuron package, and a shared kernel is one;
  - `MATH`: 2 failures, the golden bits of `DftWaveDecomposerTest` and `WaveSynthesizerTest`.

**Deterministic, compatible and correctly rounded are three things.** Against a `BigDecimal` oracle, over 200,000
results in `(-pi, pi)`, `StrictMath` misses the correctly rounded value 6,709 times (3.35%), by at most 0.793 ULP.
`Math` misses it 230 times (0.12%), by at most 0.509 ULP. So `Math` is the more accurate here and still the wrong
choice, and a correctly rounded library cannot be `StrictMath` compatible.

## Where the allocation comes from

`FdLibm.Sin.compute` and `FdLibm.Cos.compute` start with `new double[2]` and hand it to the argument reduction when
`|x| > pi/4`. The reduction is about 590 bytes of bytecode, above the 325 byte limit of C2 for hot methods
(`FreqInlineSize`). It stays a call, so the array escapes. Bytes per pair, the same on Temurin 27.0.1.1 and Zulu 27.0.0:

| Configuration | `\|x\| < pi/4`, clean profile | The same angles after large ones | Full range |
| --- | ---: | ---: | ---: |
| default | 0 | 64 | 64 |
| `-XX:FreqInlineSize=1000` | 0 | 0 | 0 |
| `-XX:-DoEscapeAnalysis` | 32 | 64 | 124 |
| C1 only | 64 | 64 | 124 |
| `PORT`, all four | 0 | 0 | 0 |

Raising only the inline limit removes the allocation, which confirms the cause. The second column explains the report
in #150 that small angles allocate in some call profiles and not in others.

### What this means for gate V5

`Compositor.render` may allocate its output planes plus 1 KiB. #150 estimated at most 512 bytes of scratch for eight
rotated layers. That counts the pose rotation only; Section 4.4 also needs a pair for each square of a shape, and the
two pixel rule reads the bounding box of every square. Eight renders at the non circle poses of Section 8.4 through the
production `InstanceRasterizer`, untouched copy minus `PORT` copy, identical in three runs each:

| Validation composite | Clean process | After `PrimitiveFitter` ran |
| --- | ---: | ---: |
| `m-cmp-02`, no square | 0 B | 512 B |
| `m-cmp-21`, one square | 0 B | 1,408 B |
| `m-cmp-23`, two squares | 0 B | **2,944 B** |

No pose turns by more than 45 degrees, so a clean process never enters the reduction. The fitter does, and #150 fits
its geometry first. **A V5 measurement must therefore state whether fitting ran in the measured JVM.** These renders
are not the compositor: they bound what it would allocate if it did the same work for each layer. Compiling a shared
geometry once per render, or keeping its pairs, removes the part that grows with the number of layers.

This check was added after the protocol, because the review of #150 raised the question.

## Replay with the corrected harness

One run of `replay.py` at `b0244cbe`, as amendment 2 fixed it: 570 fresh JVMs, five for each row, all 570 expected
results present and none else. Every iteration counted one thread, and its counters ran for 100% of the time. The run took
63 minutes on a desktop in use: the one minute load, sampled every 20 s, had a median of 3.2 and a maximum of 9.0 on 16
CPUs, with builds of another project in between. The change is paired by round, with a 99.9% interval over five forks.

### Kernel

| Angles | Kernel | Cycles per pair in each fork | Change by fork | Pooled change | Bytes |
| --- | --- | --- | ---: | ---: | ---: |
| below pi/4, clean | `STRICT` | 16.7, 15.7, 15.8, 15.8, 15.9 | reference | reference | 0 |
| | `PORT` | 16.3, 15.8, 15.8, 16.0, 15.7 | -0.2% ±6.1%, not shown | -0.2% | 0 |
| | `PORT_SHARED` | 23.6, 21.5, 21.6, 21.6, 21.6 | **+37.9% ±8.3%** | +37.9% | 0 |
| the same after large ones | `STRICT` | 37.8, 38.6, 38.3, 42.1, 38.6 | reference | reference | 64 |
| | `PORT` | 30.6, 28.9, 28.6, 29.2, 27.9 | **-25.6% ±16.4%** | -25.8% | 0 |
| | `PORT_SHARED` | 35.8, 33.3, 33.6, 36.7, 33.4 | -11.5% ±13.4%, not shown | -11.6% | 0 |
| full range | `STRICT` | 66.9, 65.4, 67.1, 66.3, 64.9 | reference | reference | 64 |
| | `PORT` | 33.1, 33.1, 32.7, 32.7, 33.9 | **-49.9% ±5.3%** | -49.9% | 0 |
| | `PORT_SHARED` | 35.9, 35.1, 35.3, 35.1, 35.7 | **-46.4% ±3.5%** | -46.5% | 0 |

The loop alone takes 2.96 cycles. The halving on full range angles holds. The two analyses disagree on `PORT_SHARED` after
large angles: the pooled intervals called it faster.

### Where the rotation pair lives

In run 2 every arm kept the same layer record, so the baseline already paid for fields it did not read, and each layer
kept the pair of its square although a geometry could share it. `RotationLifecycle` compares real alternatives with the
same poses and pixels. Layers use up to four geometries, two of which have a turned square. All variants paint the same bits.

| | `PLAIN` | `PREPARED_POSE` | `PREPARED_SHARED` | `PREPARED_OWN`, control |
| --- | ---: | ---: | ---: | ---: |
| Kept for a layer | nothing | pose pair | pose pair, shared compiled geometry | pose pair, own compiled geometry |
| **Retained bytes**, 1 layer | 72 | 88 | 120 | 120 |
| 8 layers | 480 | 608 | 736 | 864 |
| 256 layers | 12,384 | 16,480 | 16,608 | 24,672 |
| **Construction**, 8 layers, bytes | 432 | 1,104 | 1,392 | 1,616 |
| 256 layers, bytes | 13,361 | 33,845 | 34,133 | 50,231 |
| 8 layers, cycles | 232 | 727 | 893 | 916 |
| **One render beyond its planes**, 8 layers, bytes | 865 | 95 | 68 | 80 |
| 256 layers, bytes | 26,973 | 10,622 | 2,743 | 2,597 |

Retained bytes are the heap size of one instance of each record in this JVM times the distinct objects, without the
array of layers. A render row is the measured allocation less 131,168 bytes for four planes and the array that holds them;
the rest includes a 32 byte scratch pair of the model and what JMH itself allocates, which weighs more on slow operations.

Whole lifecycles at 64x64 with `STRICT`, in bytes against `PLAIN`:

| Layers, renders, poses changed | `PLAIN` | `PREPARED_POSE` | `PREPARED_SHARED` | `PREPARED_OWN`, control | `PLAIN` with `PORT` |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1, 1, 0% | 131,249 | +17 | **+63** | +66 | +1 |
| 1, 100, 0% | 13,118,449 | +212 | +406 | +136 | -5 |
| 1, 100, 100% | 13,129,795 | +1,660 | **+1,665** | +4,826 | -6,227 |
| 8, 1, 0% | 132,464 | +130 | **+168** | +400 | -772 |
| 8, 100, 0% | 13,200,597 | -49,028 | -74,652 | -74,269 | -75,721 |
| 8, 100, 100% | 13,238,342 | +13,094 | -13,000 | +37,902 | -76,261 |
| 256, 1, 0% | 171,010 | +4,129 | -3,718 | +12,943 | -24,283 |
| 256, 10, 0% | 1,592,482 | -143,953 | -228,102 | -212,154 | -246,817 |
| 256, 10, 100% | 1,700,075 | +39,477 | -40,705 | +123,164 | -248,267 |

- **The criterion holds for 8 and 256 layers.** A render of unchanged layers allocates 92% and 90% less beyond its planes
  with `PREPARED_SHARED`. With one layer there is nothing to remove: it has no square, and the JIT had removed the scratch of
  its one angle.
- **It is narrowed.** The whole lifecycle allocates more with one layer, and with eight layers rendered once. Keeping only
  the pose pair costs memory when every pose changes; what saves there is the shared geometry.
- **Sharing is what matters.** The control that rebuilds the geometry with each pose allocates more than `PLAIN` whenever
  poses change, and keeps 8 KiB more for 256 layers.
- **Cycles: no lifecycle or render differs from `PLAIN` by fork.** The intervals reach from ±1% to ±49%, so this is "not
  shown" and not "equal". Preparing eight layers costs 661 cycles more, about 0.2% of one render.

### End to end controls

| Case | Change of the `PORT` copy by fork | Run 2 |
| --- | ---: | ---: |
| Haar synthesis, 64 | +0.3% ±5.7% | **+19.3%** |
| Haar synthesis, 1024 | +1.0% ±10.5% | +0.4% |
| Haar 2D, 32x32 and 64x64 | -0.5% ±2.7%, -0.4% ±2.0% | +0.2%, +0.1% |
| DFT synthesis, 64 | -22.2% ±11.3% | -21.8% |
| DFT synthesis, 1024 | -11.8% ±23.4%, not shown | -14.2% |

The drift of 19.3% did not come back, and its cause is still unknown. **The end to end latency verdict stays `PENDING`**,
because amendment 1 does not let another run decide it, and no latency is claimed from this table.

## Synthetic composition

Run 2. `STRICT` here keeps the prepared fields without using them, so this table says nothing about retained memory; see
[the replay](#where-the-rotation-pair-lives).

*Not the compositor of #150.* Whole lifecycles, preparation included, against `STRICT` at 64x64 or 32x32.

| Workload (layers, renders, layers changed per render) | `STRICT` bytes per lifecycle | `PREPARED` | `MEMO` | `PORT` | `ZERO_FAST` |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1, 1, 0% at 32 | 33,003 | 0 | **+12,337** | 0 | 0 |
| 8, 1, 0% | 132,999 | 0 | **+12,394** | -770 | 0 |
| 8, 100, 0% | 13,200,222 | -76,222 | -63,767 | -77,249 | 0 |
| 8, 100, 100% | 13,296,892 | 0 | -12,393 | -76,633 | 0 |
| 10, 100, 50% at 32 | 3,438,348 | -44,338 | -43,557 | -89,605 | 0 |
| 100, 10, 10% at 32 | 450,009 | -77,942 | -49,076 | -96,075 | 0 |
| 256, 1, 0% | 189,165 | 0 | **+12,417** | -24,461 | 0 |
| 256, 10, 100% | 1,882,419 | 0 | -4,693 | -232,793 | 0 |
| 8, 1000, 0% at 32 | 33,663,790 | -772,328 | -759,624 | -773,345 | 0 |
| 8, 100, 0%, poses of Section 8.4 | 13,201,761 | -75,799 | -63,392 | -76,520 | -31,677 |

Columns show the difference from `STRICT`. `ZERO_FAST` and `PREPARED` cells up to 5,100 bytes where the candidate
changes nothing are run to run noise and are shown as 0.

- **Eight layers with unique rotations use 12 pairs, 768 bytes, per render**: eight poses and four squares. That is
  about 89% of what a render allocates beyond its planes, and 0.6% of what it allocates in all.
- `PREPARED` removes it for layers that do not change, and nothing when every layer changes or there is one render.
- `MEMO` costs 12.3 KiB before its first hit and is 22% slower in cycles on a single layer.
- `ZERO_FAST` saves 41% of the scratch of the contract poses. The compositor already skips a zero rotation.
- **Cycles: no measurable difference for `PREPARED`, `PORT` or `ZERO_FAST` in any workload.**
  Pixel work
  dominates. Some forks, `STRICT` included, land in a compilation 8% to 22% away from the others.

## Project wide impact

Run 2. Untouched core against copies with the kernel replaced. CPU share is the share of JFR samples inside sin or cos, an
estimate of what a kernel could save: sampling error, inlining and other code around the call all move it. The sample
counts were not published and the recordings were not kept.

| Subsystem | Case | CPU share | Bytes, untouched | `PORT` | Cycles, `PORT` (exploratory) | Cycles, `MATH` (exploratory) |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Primitive fitter | 8 masks, 32 and 64 | 0.0% to 0.8% | 0.8 to 3.1 MB | -36% to -60% | -5.2% to +6.6% | -5.1% to +3.8% |
| Instance render | circle, 32 and 64 | 0.0% to 0.6% | 241, 629 | 0% | -0.3%, +0.1% | +0.4%, 0.0% |
| Spectral resonance | dense, 256 | 44.7% | 18,130 | -45% | -4.8% | -5.2% |
| | dense, 4096 | 44.3% | 286,955 | -46% | -4.5% | -4.9% |
| Scalar resonance | batch of 256 | 53.1% | 8,194 | -100% | -1.4% | -5.7% |
| | scalar SoA, 256 | 54.6% | 8,194 | -100% | -0.6% | -4.5% |
| | vector SoA, 256 | 0.0% | 0 | 0% | -0.1% | -0.5% |
| DFT 1D | 64 | 27.9% | 6,105 | -67% | -11.1% | -2.7% |
| | 1024 | 3.1% | 94,537 | -69% | -0.7% | -1.8% |
| DFT 2D | 32x32 | 0.2% | 19,616 | -10% | -1.5% | -0.9% |
| | 64x64 | 0.4% | 71,954 | -6% | +0.3% | -2.3% |
| Wave synthesis | DFT, 64 | 40.5% | 7,713 | -79% | -21.8% | -11.6% |
| | DFT, 1024 | 4.3% | 123,125 | -80% | -14.2% | -22.2% |
| Cognitive cycle | no op | 6.9% | 20,202 | -3% | -2.0% | -1.3% |
| **Control:** Haar 2D | 32x32, 64x64 | 0% | 8,529, 33,365 | 0% | +0.2%, +0.1% | +0.2%, 0.0% |
| **Control:** Haar synthesis | 64 | 0% | 1,144 | 0% | **+19.3%** | **+14.4%** |
| | 1024 | 0% | 16,522 | 0% | +0.4% | +2.5% |

**The latency verdict is `PENDING`, as amendment 1 fixed in advance.** `WaveSynthesizer` with the Haar basis calls no
sin or cos, yet the `PORT` copy needs 19.3% more cycles, in all four forks. Its source is identical; the class file is
not, since the DFT path of the same class calls another kernel. The compiler evidently produces other code for the
unchanged loop (+4.5% instructions); the exact cause was not established. A change of this size without any change in the
work means that the cycle columns cannot support a claim. Two more signs say the same: wave synthesis at 1024 gains 14%
where the sampled CPU share is 4.3%, which is a warning and not a proof, and at 64 the gains of `PORT` and `MATH` do not follow their kernel cost.

What does hold:

- **Bytes.** The scratch disappears wherever it was. In the fitter the percentage also depends on what else C2 removes:
  forks of one case differ by up to a factor of five (101,405 and 530,436 bytes for the 32 triangle), so read it as a
  range.
- **Little to gain in four paths.** The fitter, instance render, DFT 2D and vector resonance show under 1% of their
  samples in sin and cos, so a faster kernel is unlikely to change their time measurably.
- **Less garbage is not a measured throughput gain.** Cycles leave out the collector. Heap pressure, pauses and collector
  CPU were not measured.
- **The cognitive cycle here is the no op one.** It is a baseline and says nothing about a cycle that decomposes,
  synthesizes and resonates waves.
- **Kernel speed does not carry over.** Scalar resonance spends half its samples in cosine, the port halves the cost of
  a cosine in isolation, and the batch moves by 1.4%.

### The first run was discarded

The laptop's clock moved between two levels, a factor of about 2.7, while variants ran minutes apart. The Haar 2D control
showed `PORT` "63% faster". Without that control the run would have supported large gains for some subsystems and large
losses for others. Run 2 counts user mode cycles and interleaves the variants, and both Haar 2D controls then agree
within 0.2%. Allocation agreed between the runs except for the fork dependent fitter cases.

## Candidates not measured

| Candidate | Why it was deferred |
| --- | --- |
| RLIBM, CORE-MATH and other correctly rounded kernels | Cannot return the bits of `StrictMath`: 3.35% of its results are not correctly rounded. They need a new numerical contract and new golden data, and they are the sensible choice if one is ever written |
| CORDIC, fixed point | Other results by construction, so they need another numerical contract. Their speed was not measured here; they stay open as independent research |
| Adaptive precision | Is a route to correct rounding, so the first row applies |
| SIMD | The Vector API is still an incubator module; its own sin and cos promise no reproducible bits, and an fdlibm port over lanes needs a batch caller, which only the twiddle tables offer |
| SLEEF | A native vector library with its own error bounds, not the bits of fdlibm; it also needs a native dependency, which the issue excludes |
| Change in OpenJDK | The best place for the fix. The source still has `new double[2]` in sin, cos and tan. It is outside this repository, and contributing has its own process |
| Other JVMs | OpenJ9 for Java 27 exists but was not installed; no GraalVM for Java 27 was available |

## Licensing

The JDK `FdLibm.java` is GPL 2 with the Classpath Exception and was read, not copied. The port comes from the Netlib C
files, whose notice allows use, copy, modification and distribution if the notice is kept; `FdlibmTrig.java` keeps it.
Adoption would also need the notice in the distributed artifact. This is an engineering reading, not legal advice.

## Deviations from the protocol

1. Amendment 1: cycles, interleaving and the rule for the controls. No threshold changed.
2. **The check "approaches to `k * pi/2`" was added after the first full run.** A mutation of the port (second reduction
   round at 40 cancelled bits instead of 16) passed the tests as first written; the new check rejects it. All numbers in
   the table come from a full rerun with it. A second mutation, dropping the guard on the third round, is equivalent: it
   gives the same bits on 16,777,218 doubles around ±pi/2, the only place where the guard acts.
3. `EightPoseAllocation` was added after the protocol.
4. The CPU shares come from the first run. They are ratios within one recording, so the clock does not affect them.
5. The numbers of run 2 predate the review fixes to the harness. In them the `SMALL_POLLUTED` setup did not call the
   `ZERO_FAST` and `MEMO` loops, only the JDK code they share with `STRICT`, and the profiler did not yet check that its
   counters ran all the time.
6. Amendment 2: the replay, its fairer lifecycles and the analysis by fork. No threshold changed.
7. **The intervals of run 2 pool the iterations of two to four JVMs as if they were independent**, so they can be too
   narrow. Its raw files were not kept, so they cannot be analysed by fork. Nothing in run 2 that the replay did not
   measure again should be read as a significant difference in cycles.

## Limits

- **One machine, AMD64.** The contributor's measurement in #150 shows the allocation on macOS AArch64 too, but the bits
  and cycles of the port were not checked there. `TrigVerificationTest` carries a digest of about 550,000 results that
  an ARM64 run replays. Determinism across platforms is not claimed.
- HotSpot only, default G1, one thread. Temurin and Zulu are two distributions of one compiler, so the inlining and escape
  analysis results say nothing about OpenJ9 or GraalVM. Cycles leave out garbage collection, so the gain of allocating
  less under memory pressure was not measured.
- Five forks for each row of the replay, always in the same order within a round, on a machine with other work.
- The compositor of #150 is not on this revision. The reserved visual test split was not read.

## Reproduce

```bash
./gradlew :monada-neuron-evaluation:test --tests '*numerics*'
./gradlew :monada-neuron-evaluation:runNumericalKernelEvaluation   # 10 to 25 minutes on 16 threads

dir=docs/experiments/numerical-kernel-v1
for v in base port math; do
  $dir/make-variant.sh $v /tmp/kernel/$v
  (cd /tmp/kernel/$v && ./gradlew :monada-neuron-evaluation:classes && ./gradlew --continue test)
done
./gradlew :monada-neuron-evaluation:classes
for part in kernel jit composition; do $dir/run-jmh.sh $part /tmp/kernel/results; done
$dir/run-jmh.sh end-to-end /tmp/kernel/results /tmp/kernel
$dir/run-jmh.sh hotspots /tmp/kernel/hotspots /tmp/kernel
$dir/summarize.py /tmp/kernel/results          # TSV
java $dir/TrigShare.java /tmp/kernel/hotspots/jfr   # TSV
java -cp /tmp/kernel/base/build/classes/java/main $dir/EightPoseAllocation.java fit
```

The replay needs the `base` and `port` copies, and a checkout without changes:

```bash
$dir/check-harness.sh                                       # negative controls
$dir/replay.py /tmp/kernel/replay /tmp/kernel               # about an hour; the directory must be new
$dir/summarize.py /tmp/kernel/replay                        # TSV, or the reason why the run is rejected
java -cp monada-neuron-evaluation/build/classes/java/main monada.neuron.evaluation.numerics.RotationFootprint
```

The bit comparison writes `numerical-kernel.tsv` and fails when a compatible candidate differs. The variant copies come
from `4157185f` unless `make-variant.sh` is given another revision, and are disposable. Results are not committed, as
the repository asks.

## Claim evidence: exact trigonometry without allocation

| Field | Value |
| :--- | :--- |
| Claim | The fdlibm port returns the bits of `StrictMath.sin` and `StrictMath.cos`, allocates nothing up to `2^19 * pi/2`, and lowers project latency |
| Source | Issue #231; protocol v1, SHA-256 `76a37c95d474628d104721d46cd8f250978f7dea9426be5015f0402be3920d32`; amendment 1, SHA-256 `61d10799cd0405ed51ac83afe6002bf790923845a8b2aa2bbf755c770cee0085`; amendment 2, SHA-256 `db419dec581469f1b1dc3233928b7b4c7ccd023001113581ea778945345afe1c` |
| Target metric and decision | Differing bits; bytes and cycles per operation; whether production replaces `StrictMath` |
| Baseline | `StrictMath` at `4157185f`, default flags |
| Variant | `FdlibmTrig` in this change; for end to end, a copy of `4157185f` with the 35 lines that call sin or cos redirected |
| Workload | The tables above; synthetic inputs, seeds in code. Not reached: the compositor of #150, production hosts, the reserved test split |
| Commands | [Reproduce](#reproduce) |
| Environment | Fedora, Linux 7.3.8 x86_64; AMD Ryzen 7 7730U, 16 logical CPUs, avx2, fma; 30.7 GiB; Temurin 27.0.1.1+4 and, for the JIT table, Zulu 27.0.0+35; profile `balanced`; desktop in use. Load average 1.50 before and 1.59 after run 2; median 3.2 during the replay |
| Method | Replay: five rounds of one fresh JVM for each variant, 99.9% Student interval over the paired fork changes. Run 2: JMH 1.37, average time, 5 warm up and 5 measurement iterations, 1 s end to end and 0.5 s otherwise; 2 forks (composition: 1 fork in each of 2 rounds); end to end in 2 interleaved rounds; `-prof gc`, `WorkerCyclesProfiler`; 99.9% Student intervals |
| Semantic check | Raw bits against `StrictMath`, tolerance zero; `TrigVerificationTest`, `runNumericalKernelEvaluation`, whole suite on the copies |
| Work performed | JMH consumes every result; compositions compare a pixel checksum with `STRICT` before measuring; instructions per operation |
| Bound check | Wave synthesis at 1024 gains more than its sampled CPU share suggests. The share is an estimate, so this is a warning; the failed Haar control is why no latency is claimed |
| Limiter | Allocation: the reduction is not inlined, confirmed with `FreqInlineSize=1000`. Latency: not established |
| Share of end to end | 0% to 55% of CPU samples, by case |
| Limits | [Limits](#limits) |

### Results

| Metric | Size | Baseline | Variant | Gain (direction) | Result |
| :--- | ---: | ---: | ---: | ---: | :--- |
| Differing arguments, uniform in `[-pi, pi)` | 2^31 | reference | 0 | none allowed | same bits |
| Bytes per pair, full range | 4,096 angles | 64 | 0 | all (lower is better) | better |
| Cycles per pair, full range, replay | 4,096 angles | 66.1 | 33.1 | -49.9% ± 5.3% (lower is better) | better |
| Cycles per pair, below pi/4, replay | 4,096 angles | 15.9 | 15.9 | -0.2% ± 6.1% (lower is better) | no difference shown |
| Cycles, end to end | table above | table above | table above | not stated | inconclusive: control failed in run 2 |

### Verdict

- Status: NARROWED
- Invalid-claim rules that fired: IC6, for the latency part of the claim, which is dropped
- Statement to ship: "On AMD64 with HotSpot 27 the fdlibm port returned the bits of `StrictMath` in every check, allocates
  nothing for arguments up to `2^19 * pi/2`, and halves the cycles of an isolated pair on full range angles."
- Pending fields and what would resolve them: end to end latency (a new protocol fixed in advance, on a quiet machine,
  whose controls pass); ARM64 (replay the tests and the kernel benchmark on native hardware).
