# Numerical Kernel Alternatives: Amendment 2 to Protocol v1 (Issue #231)

Written after the review of pull request #233 and before the replay it describes. [Protocol v1](numerical-kernel-v1.md)
and [amendment 1](numerical-kernel-v1-amendment.md) are unchanged, with every threshold in them. The published results
stay in the report, labelled as the earlier run.

## Why

1. The published cycles predate three fixes of the harness: a failed benchmark stopped nothing, the cycle counters were
   not checked for sharing, and the polluted profile left out two loops.
2. In the synthetic composition `STRICT` and `PREPARED` use one layer record with room for the prepared values. The
   baseline carries memory it does not use, and each layer keeps the pair of its square although layers that share a
   geometry could share it. Retained memory was not compared.
3. The intervals pool the iterations of all forks. Iterations of one JVM share its compiled code and are not
   independent.

## Replay

One run of `replay.py`, at the committed revision its manifest names, on the same machine and JDK (Temurin 27.0.1.1).
Five rounds; in each round every variant of a case runs in one fresh JVM, next to the others. 5 warm up and 5
measurement iterations, 0.5 s each, or 1 s for end to end.

- **Kernel**: pairs of `STRICT`, `PORT`, `PORT_SHARED` and the identity loop on `SMALL`, `SMALL_POLLUTED` and `POSE`.
- **Lifecycle** (`RotationLifecycleBenchmark`): 1, 8 and 256 layers over four shared geometries at 64x64; one render,
  and 100 renders (10 for 256 layers) with 0% and 100% of the poses changed before each. Construction and one render are
  also measured apart. Variants:
  - `PLAIN`: no prepared field, with `STRICT`, `PORT` and `PORT_SHARED`;
  - `PREPARED_POSE`: the pair of the pose is kept;
  - `PREPARED_SHARED`: that, and one compiled geometry for all layers that use it;
  - `PREPARED_OWN`: negative control, a compiled geometry for each layer, built again when only the pose changes.
- **Retained memory** (`RotationFootprint`): the heap bytes of one instance of each record, read from the allocation
  counter of this JVM, times the distinct objects reachable from the layers.
- **End to end controls**: wave synthesis (Haar and DFT, 64 and 1024) and Haar 2D, untouched copy against `PORT` copy.

`MEMO`, `ZERO_FAST`, `MATH` and the other end to end cases are not measured again.

## Analysis

- The pooled calculation of amendment 1 is still printed, to trace the published numbers.
- **By fork**: the value of a fork is the mean of its iterations. The change of a variant is its ratio to the reference
  fork of the same round, with a 99.9% Student interval over the five rounds. A cycle claim of this replay needs that
  interval to exclude zero, besides the threshold of protocol v1. With fewer than five forks no claim is made.
- Five forks are few. The interval assumes roughly normal fork means, so "not separate" means not shown, not equal.
- Every expected row must be there once with the expected settings, or the summary prints nothing.

## Decisions fixed here

- **Local recommendation for #150**: it stands only if, against `PLAIN` with `STRICT`, `PREPARED_SHARED` allocates at
  least 50% less beyond the output planes for renders of unchanged layers. Its retained memory, its construction and its
  cost when every pose changes are reported beside that. Where the whole lifecycle does not allocate less, the
  recommendation is narrowed to exclude that case.
- **End to end latency stays `PENDING` whatever the controls show**: amendment 1 does not let another run decide it.
  The controls are repeated to learn whether the drift persists.
- The replay is not repeated to obtain another result. If it stops on an error, the report says so and why it was
  started again.
- The V5 measurement of the real compositor belongs to #150.
