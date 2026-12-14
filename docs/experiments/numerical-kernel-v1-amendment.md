# Numerical Kernel Alternatives: Amendment 1 to Protocol v1 (Issue #231)

Written after the first performance run had been read and before the second one started.
[Protocol v1](numerical-kernel-v1.md) is unchanged, and so is every decision criterion in it.

## Why

The latency part of the first run is invalid, and its own negative control says so: `Haar2dBenchmark.forward` calls no
sin or cos, yet it took 13.0 us in the untouched copy and 4.8 us in the `PORT` copy. The same classes also moved by a
factor of about 2.7 between two rounds, and sometimes within one fork. The machine is a laptop in use, under the
`balanced` power profile, and its clock moved between two levels. Variants of one case ran minutes apart, so a level
change looked like an effect. The numbers looked good for `PORT` in some places and bad in others; both are discarded.

Bytes allocated per operation and the numerical checks do not depend on the clock. They stay valid.

## Changes

1. **Cycles per operation.** `WorkerCyclesProfiler` counts user mode cycles and instructions of the benchmark thread.
   The latency criteria (20% local, 5% end to end, 3% regression) are applied to cycles per operation. Time per
   operation is still reported. Cycles leave out garbage collection and compiler threads.
2. **Interleaving.** The variants or arms of one case run one after the other, in two rounds.
3. **Intervals.** 99.9% Student intervals over all iterations of both rounds. An effect also needs the same sign in both
   rounds.
4. **Negative controls.** The largest absolute cycle difference of the Haar cases (`Haar2dBenchmark`, and
   `WaveSynthesizerBenchmark` with the `HAAR` basis) between copies is the noise floor. An effect not larger than it is
   reported as no measurable difference.

If a Haar case differs by more than 5% in cycles, the end to end latency verdict is `PENDING`, not decided by another
run.
