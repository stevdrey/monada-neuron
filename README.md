# Monada Neuron

**Monada Neuron** is an experimental artificial intelligence system focused on building a modular, adaptive, and resonance-oriented intelligent architecture.

The goal of this project is **not** to build another LLM wrapper, chatbot, or LangChain clone. The goal is to explore an artificial intelligent system composed of specialized cognitive units that can perceive signals, reason over them, evolve from feedback, and interact with external memory systems through resonance-based protocols.

## Core Objective

Monada Neuron aims to become a native artificial intelligent system based on:

- modular cognitive units;
- signal and frequency-oriented processing;
- resonance-based interaction with memory;
- adaptive reasoning cycles;
- evolutionary feedback loops;
- explicit separation between intelligence, memory, tools, and external models.

In simple terms:

> **Monada Neuron thinks, adapts, and acts. Monada Resonance Store remembers.**

## Architectural Vision

The project follows a layered cognitive architecture:

```text
Primary Monad
   ↓ coordinates
Aeons
   ↓ organize cognitive domains
Nodes
   ↓ execute focused operations
Signals
   ↓ carry information as structured wave/frequency-like data
Resonance Bridge
   ↓ communicates with external resonance memory
Monada Resonance Store
```

## Key Concepts

### Monad

A **Monad** is the primary intelligent identity of the system.

It coordinates the global cognitive state, integrates results from different Aeons, and decides how the system should evolve or act.

A Monad should not be treated as a single LLM, service, class, or prompt. It is the coordinating intelligence layer of the system.

### Aeon

An **Aeon** is a specialized cognitive emanation of the Monad.

Each Aeon represents a major intelligence capability, such as perception, reasoning, evolution, action, or self-monitoring.

Aeons should organize internal nodes and process signals within a clear cognitive purpose.

Examples:

```text
Perception Aeon
Reasoning Aeon
Evolution Aeon
Action Aeon
Constraint Aeon
Self-Monitoring Aeon
```

### Node

A **Node** is a focused operational unit inside an Aeon.

Nodes perform concrete work, such as:

- encoding inputs;
- comparing signals;
- extracting errors;
- evaluating confidence;
- generating hypotheses;
- selecting actions;
- transforming feedback.

Nodes should remain small, composable, measurable, and testable.

### Signal

A **Signal** is the primary information carrier inside Monada Neuron.

Signals should be treated as structured data that may represent text, audio, images, numeric values, behavioral traces, or abstract cognitive states.

The long-term direction of the project is to represent learning and memory-related data through wave-like, frequency-like, or resonance-compatible structures whenever it makes technical sense.

### Resonance Bridge

The **Resonance Bridge** connects Monada Neuron with external resonance memory.

Monada Neuron should not own long-term memory directly. Instead, it should interact with **Monada Resonance Store** through an explicit adapter or protocol.

The bridge is responsible for:

- sending encoded signals to memory;
- requesting resonance-based retrieval;
- receiving resonance matches;
- preserving boundaries between cognition and storage;
- avoiding memory logic duplication inside Monada Neuron.

## Relationship with Monada Resonance Store

Long-term memory, resonance-based storage, retrieval, ranking, and diagnostics belong to the separate project:

```text
monada-resonance-store
```

Monada Neuron consumes that system as an external memory capability.

This boundary is intentional:

```text
Monada Neuron
   ├── perception
   ├── reasoning
   ├── evolution
   └── action

Monada Resonance Store
   ├── memory
   ├── resonance retrieval
   ├── storage
   ├── ranking
   └── evaluation diagnostics
```

## Relationship with LangChain and LangGraph

LangChain, LangGraph, Spring AI, OpenAI, Ollama, Groq, and similar systems may be useful as external integrations.

However, they should not define the core architecture of Monada Neuron.

Monada Neuron should use a native orchestration model aligned with its own concepts:

```text
Signal → Aeon → Resonance → Hypothesis → Evaluation → Adaptation → Action
```

This is intentionally different from the common LLM application flow:

```text
Prompt → LLM → Tool → Memory → Response
```

Recommended approach:

```text
Monada Neuron Core
│
├── Native Aeon orchestration
├── Native signal pipeline
├── Native resonance protocol
├── Native evolution loop
│
└── Optional external adapters
    ├── LangChain / LangGraph
    ├── Spring AI
    ├── OpenAI-compatible models
    ├── Ollama
    ├── Groq
    └── External APIs / tools
```

LangChain should be treated as an optional adapter, not as the foundation.

## Proposed Initial Modules

The initial implementation may evolve around these modules:

```text
monada-neuron-core
monada-neuron-aeon
monada-neuron-signal
monada-neuron-evolution
monada-neuron-resonance-adapter
monada-neuron-langchain-adapter
```

The exact module structure may change as the project matures, but the architectural boundaries should remain clear.

## Consuming Neuron as a Library

Monada Neuron is published as a plain Java library artifact. Java 27 is the supported baseline, and the artifact has
no runtime dependencies.

| | |
| --- | --- |
| Coordinates | `monada.neuron:monada-neuron:0.1.0-SNAPSHOT` |
| JPMS name | `monada.neuron` (automatic module; no `module-info`) |
| JDK | 27 |
| Contents | Core contracts and runtime, including the host API (`monada.neuron.host`), plus sources and Javadoc jars |

Use **Eclipse Temurin 27.0.1.1+4** or a later Java 27 build that your vendor confirms fixes CVE-2026-114938.
Set `JAVA_HOME` and your IDE's Gradle JVM to the patched JDK. Apply the same security requirement to any JVM
that loads Neuron, including embedded classpath and JPMS hosts. The Gradle build fails on an older Temurin 27 daemon or
toolchain. See [Java 27 runtime setup and verification](docs/java-runtime.md).

Publish to your local Maven repository (no remote repository is involved):

```bash
./gradlew publishToMavenLocal
```

Then depend on it from another Gradle project:

```kotlin
repositories {
    mavenLocal()
}

dependencies {
    implementation("monada.neuron:monada-neuron:0.1.0-SNAPSHOT")
}
```

**Vector API.** The SIMD resonance backend uses the incubating `jdk.incubator.vector` module and is optional. A
consumer on the portable path needs no extra flag and no incubator type appears in the API. Without the module, Neuron
falls back to the scalar reference implementation; to opt into SIMD, run the JVM with
`--add-modules jdk.incubator.vector`.

**Core library vs. evaluation.** `monada-neuron-evaluation` (benchmarks, JMH, baseline runners) is a
development-only module. It is not part of the published artifact and never a transitive dependency. The
[HTML knowledge-memory evaluation protocol](docs/experiments/html-knowledge-v1.md) (issue #104) specifies how its
planned knowledge experiments separate Store retrieval, Neuron recall, evidence use and grounded answers. Its
versioned HTML corpus and offline ingestion are delivered
([`runHtmlKnowledgeIngestion`](docs/benchmarks/html-knowledge-ingestion.md), issue #105), and its persistence across
separate JVMs with Neuron recall traced to exact Store atoms is verified
([`runHtmlKnowledgePersistence`](docs/benchmarks/html-knowledge-persistence.md), issue #106). Judged L1/L2 recall
over the curated `html-kq-v1` query set is measured against a lexical baseline
([`runHtmlKnowledgeRecall`](docs/benchmarks/html-knowledge-recall.md), issue #107). A bounded Neuron cycle is traced
from query Signals through the recalled references to the evidence its later stages carry, with memory-off,
removed-document and failure controls
([`runHtmlKnowledgeEvidenceTrace`](docs/benchmarks/html-knowledge-evidence-trace.md), issue #108). Cited extractive
answers with abstention are scored at L4 against frozen human judgments, with an optional generator seam exercised only
by a labelled test double ([`runHtmlKnowledgeAnswers`](docs/benchmarks/html-knowledge-answers.md), issue #109). The Store's
query-scoped relevance feedback is compared with a no-feedback control on calibration, held-out and surface-variant
queries, through the Store and through Neuron, across a restart
([`runHtmlKnowledgeFeedback`](docs/benchmarks/html-knowledge-feedback.md), issue #110); this is retrieval-rank feedback
inside the Store, not cognitive or worker-route adaptation. The whole pipeline is profiled phase by phase over a
scaling family of 25, 100 and 500 chunks, with semantic validity checked outside every timed window and a manual
follow-up triage template ([`runHtmlKnowledgeScaling`](docs/benchmarks/html-knowledge-scaling.md), issue #111). A research-only
diagnosis attributes each relevant chunk B2 loses to per-token candidate retrieval or to the merge, over a controlled
base-versus-distractor ladder ([`runHtmlKnowledgeRecallDiagnosis`](docs/benchmarks/html-knowledge-recall-diagnosis.md),
issue #135). Context-dependent HTML design choices (`div`/`iframe`, `ol`/`ul`, inline or external `script` with
`defer`, modules and CSP) are benchmarked over contrastive cases, with Store retrieval, Neuron evidence use and an
explicitly printed, evaluation-only host rule baseline reported separately
([`runHtmlDecisionBenchmark`](docs/benchmarks/html-decision.md), issue #112), scored against gold labels
independently adjudicated by a model from another vendor (issue #152). Multi-turn follow-ups and constraint changes are
evaluated with an explicit, immutable host-supplied context per turn, no-context and evidence-removed controls, and
the component holding conversational state stated (the host, never Neuron)
([`runHtmlDialogBenchmark`](docs/benchmarks/html-dialog.md), issue #113).

**Module path.** A JPMS host writes `requires monada.neuron;`. The jar is an automatic module, so it declares no
`requires jdk.incubator.vector` and the scalar fallback applies unless the host adds the module itself.

**Resonance Store adapter.** The optional adapter is published as
`monada.neuron:monada-neuron-resonance-adapter:0.1.0-SNAPSHOT` (JPMS name `monada.neuron.resonance.adapter`). Its `api`
dependencies are the core artifact and `com.monada:monada-api` / `com.monada:monada-core` at the pinned
`resonanceStoreVersion`. It is published only to a repository-local directory, and only when the sibling
`../monada-resonance-store` checkout is present.

To verify the contract end to end, `./gradlew consumerSmokeTest` publishes to a repository-local directory and builds
the standalone `consumer-fixture/` project against it with no incubator flags. `./gradlew jpmsConsumerTest` does the
same for the module-path consumer in `consumer-fixture/module-consumer`. `./gradlew forgeHostConsumerTest` runs the
Forge-like host in `consumer-fixture/forge-host` against the same core-only repository, once as a named module and once on
the classpath: reviewed task metadata in, advice and a disposition out, with no worker, no path and no Store
([forge-host-fixture-v1.md](docs/specs/forge-host-fixture-v1.md)). With the Store sibling present,
`./gradlew embeddedHostConsumerTest` publishes the core, the adapter and the actual Store publications into
`build/integration-repo` (with `STORE-PROVENANCE.txt`). It then runs the classpath and JPMS embedded-host loop in
`consumer-fixture/embedded-host`, which covers: route, fake execution, delayed evidence, Store record, close and reopen,
bounded export, feedback, and a later recommendation, plus negative cases. See
[ADR 0032](docs/adr/0032-published-module-names-and-adapter-publication.md) and Section 24 of the
[Forge Routing Contract](docs/specs/forge-routing-contract-v1.md). The standalone demo entry point is run
with `./gradlew runDemo`; it is a plain task, so it does not affect library consumers. See
[ADR 0025](docs/adr/0025-consumable-library-packaging.md).

## Embedding Neuron in a Host Application

A Java host configures a `NeuronRuntime` once and executes bounded cognitive cycles with it, without
wiring the cycle's stages itself. Memory and action capabilities are optional and stay behind
`ResonanceMemoryPort` and `ActionCapability`.

```java
var runtime = NeuronRuntime.builder()
        .monad(primaryMonad)                          // your PrimaryMonad with its registered Aeons
        .stage(reasoningStage)                        // any CognitiveStage, in any order
        .memoryPort(memoryPort, 8)                    // optional: recall up to 8 results
        .actionCapability(actionCapability, 4)        // optional: up to 4 observations
        .defaultBudget(new CognitiveBudget(1_000, 4_000, 256))
        .build();

CognitiveCycleResult result = runtime.execute(inputSignals);            // default budget
CognitiveCycleResult bounded = runtime.execute(inputSignals, budget);   // per-call budget
```

Alternatively, a runtime with a perception capability takes its initial signals from the host adapter, which
resolves the opaque `HostExecutionContext` ([ADR 0024](docs/adr/0024-host-perception-capability-boundary.md)).
Such a runtime is signal-less: executions supply the context and no signals, and a non-empty signal list is
rejected. Neuron does not prescribe a universal text or task encoder.

```java
var perceiving = NeuronRuntime.builder()
        .monad(primaryMonad)
        .stage(reasoningStage)
        .perceptionCapability(perception, 16)         // host observation -> up to 16 OBSERVATION signals
        .defaultBudget(new CognitiveBudget(1_000, 4_000, 256))
        .build();

CognitiveCycleResult perceived = perceiving.execute(
        CycleInput.of(List.of()).withHostContext(hostContext));
```

To close the feedback loop of [ADR 0021](docs/adr/0021-cross-cycle-outcome-feedback-handoff.md) with the
signal-driven runtime, configure `.feedbackAdaptation(adaptationPolicy, targetNodes)` once and hand each cycle the feedback
derived from the previous one:

```java
CycleInput next = feedbackPolicy.derive(result, targetNodeIds, ordinal)   // Optional<OutcomeFeedback>
        .map(feedback -> CycleInput.of(nextSignals).withPriorFeedback(feedback))
        .orElseGet(() -> CycleInput.of(nextSignals));
CognitiveCycleResult nextResult = runtime.execute(next);
```

The result is the cycle's own `CognitiveCycleResult` (termination, stage results, output signals,
snapshot) and failures propagate as `CognitiveCycleException`. The host prepares input Signals and
interprets the outputs; a runtime is sequential and not thread-safe. Its composition is static, and
per-cycle data (signals, budget override, prior feedback) travels in `CycleInput`. See
[ADR 0022](docs/adr/0022-embeddable-host-runtime-facade.md).

## Forge Routing (contract proposed; first slices implemented)

Monada Forge needs vendor-neutral, stage-level worker/model recommendations that learn from validated outcomes. The
versioned contract is defined in [Forge Routing Contract v1](docs/specs/forge-routing-contract-v1.md) and recorded in
[ADR 0026](docs/adr/0026-forge-routing-ownership.md). The contract is the normative design: `TaskFeatures` and its signal encoder
(`monada.neuron.routing.features`, issue #60) and the immutable route catalog with fail-closed eligibility filtering
(`monada.neuron.routing.catalog`, issue #61) and the explainable lexicographic `RoutingPolicy` with `RoutingDecision`
(`Selected`, `Abstain`, `NoEligibleRoute`) and the optional `RoutingReasoningStage` (`monada.neuron.routing`, issue #62), with its decision verification split into a
mandatory validator and a policy-specific verifier (issue #76) and a host-configured `RoutingDecisionVerifier` and
`TrustedRoutingProfile` (issue #78, [ADR 0027](docs/adr/0027-trusted-routing-decision-verification.md)), and the
provenance-preserving `RoutingOutcome` / `RoutingObservation` with the quality-gated `OutcomeEvaluator` (`monada.neuron.routing.outcome`, issue #63), and the neutral translation of bounded Resonance Store experience exports into `RoutingObservation` (`monada-neuron-resonance-adapter`, issue #64), and the separate `RoutingFeedback` with executed-route credit assignment and caller-owned applied-revision rules (`monada.neuron.routing.feedback`, issue #65, [ADR 0029](docs/adr/0029-routing-feedback-credit-assignment.md)),
are implemented, as is the bounded caller-owned adaptive routing state of issue #66 (`monada.neuron.routing.adaptation`) with the `RoutingStateCheckpoint`, ledger digest and ledger compaction of issue #89, and the offline temporal replay evaluation of issue #67 exists in the evaluation module only ([forge-routing-evaluation.md](docs/benchmarks/forge-routing-evaluation.md)), and issue #68 verifies the published API and the embedded host loop with classpath and JPMS consumers ([ADR 0032](docs/adr/0032-published-module-names-and-adapter-publication.md)), all additive and opt-in, while the other routing types it names are proposals, and the Monada Resonance Store execution-memory capabilities it depends on (Store issues #94 to #101) are implemented on the Store's `main`. A routing decision is advice. Forge keeps authorization, execution and evidence judgment, and Monada Resonance Store
keeps persistent experience. How a host opts into that advice one phase at a time, which of its values are trusted
configuration or untrusted observation, and how stale metadata is handled is stated in the
[Forge Integration Readiness Contract v1](docs/specs/forge-integration-readiness-v1.md)
(`forge-integration-readiness/1`, Neuron issue #94, [ADR 0033](docs/adr/0033-phase-gated-host-adoption-boundary.md)).

The experimental hierarchical wave cognition path of Epic #120 (explicit samples, a `WaveDecomposer` prism, spectral
resonance, coarse-to-fine next-concept hypotheses and optional synthesis) is specified in the
[NCM Wave Cognition Experiment Contract](docs/specs/ncm-wave-cognition-v1.md) (`ncm-wave-cognition/2`, issue #121,
[ADR 0034](docs/adr/0034-ncm-is-hierarchical-prediction-not-the-prism.md)). NCM is hierarchy and prediction over
decomposed evidence, not the prism; the single-wave `Signal` path is unchanged, and stop/go gates decide whether
later issues proceed. Its bounded, immutable spectral value types (`monada.neuron.spectral`, issue #122,
[ADR 0035](docs/adr/0035-compact-immutable-spectral-pattern.md)) are implemented, as is the deterministic scalar DFT
reference `DftWaveDecomposer` over explicit host-encoded `SampledWave` windows (issue #123,
[ADR 0036](docs/adr/0036-deterministic-dft-reference-decomposer.md)) and the opt-in O(N) Haar multiresolution strategy
`HaarWaveDecomposer`, which reports scale and position, never hertz (issue #124,
[ADR 0040](docs/adr/0040-haar-multiresolution-decomposer.md)), and the separate `SpectralResonanceDynamics`
(per-band alignment, signed interference, a `[0, 1]` aggregate and phase coherence between two compatible patterns;
issue #125, [ADR 0041](docs/adr/0041-spectral-resonance-dynamics.md)). Its pre-registered H2 evaluation is a
**no-go** for gate G2: on the seeded concept fixture the phase-sensitive aggregate is at chance and below the scalar
control, so spectral resonance stays diagnostics-only
([spectral-resonance-h2.md](docs/benchmarks/spectral-resonance-h2.md)). The scalar reference `WaveSynthesizer` inverts
complete DFT and Haar patterns `EXACT`ly within the contract tolerance, reports truncated ones as `LOSSY` with
retained-energy and error diagnostics, and refuses a Haar pattern without its approximation as `NOT_INVERTIBLE`
(gate G1s go for both paths; issue #126, [ADR 0042](docs/adr/0042-reference-wave-synthesizer.md)). The bounded,
deterministic `NextConceptPredictor` (`monada.neuron.reasoning.concept`, issue #127,
[ADR 0043](docs/adr/0043-hierarchical-next-concept-predictor.md)) proposes host-labeled concepts coarse to fine over a
validated `ConceptHierarchy` and a caller-owned `ConceptModel` snapshot, with typed abstention. Its pre-registered G3
evaluation is a **no-go**: C beats the no-spectral baseline by less than the registered margin in four of five
repeats, its abstention adds almost no accuracy, and it abstains less on pure noise than on clean evidence
([next-concept-g3.md](docs/benchmarks/next-concept-g3.md)). Contract revision `/2` keeps that result and allows only an
experimental opt-in: `WaveCognitionReasoningStage` (issue #128,
[ADR 0044](docs/adr/0044-opt-in-wave-cognition-reasoning-stage.md)) is a `REASONING` stage a host composes explicitly;
it resolves `SampledWave` windows from the `HostExecutionContext`, decomposes and predicts within bounded limits, and
hands concept hypotheses with `SpectralEvidence` to `EVALUATION`. A runtime without it is unchanged, and its
hypotheses carry no claim of predictive benefit. Bounded outcome feedback (issue #129,
[ADR 0049](docs/adr/0049-bounded-concept-model-outcome-feedback.md)) lets a host apply verified, attributable
`ConceptOutcome`s to its snapshot through `ConceptFeedbackPolicy`, which returns a new snapshot or the unchanged one and
never learns from the prediction itself. Its pre-registered H5 evaluation is **negative**: validated feedback moves
C's held-out rate by less than the margin, about as much as retraining on the same labels
([next-concept-g5.md](docs/benchmarks/next-concept-g5.md)). The consolidated ablation (#130, [ncm-ablation.md](docs/benchmarks/ncm-ablation.md)) runs every control on the medium
workload and C and D (plus A and B at large) on the tiny and large workloads
([coverage matrix](docs/experiments/ncm-ablation-v1.md#control-coverage-by-workload)). It adds control D (Haar and
coherence features) and closes gate G5 as **no-go**: no arm
meets the registered quality rule, the hierarchy and coherence add nothing, and Haar features are worse than DFT
magnitudes. [ADR 0050](docs/adr/0050-ncm-investment-decision.md) keeps NCM an experimental opt-in with no further
investment.

Epic #138 researches a separate, geometry first visual path: keep an object's canonical shape apart from its instances
(position, size, pose), its RGB color and alpha, and its 2D spatial frequencies, then measure how well each one
reconstructs on 32x32 and 64x64 fixtures. The [Visual Geometry Experiment Contract](docs/specs/visual-geometry-v1.md)
(`visual-geometry/1`, issue #141, [ADR 0053](docs/adr/0053-visual-geometry-experiment-protocol.md)) freezes the
vocabulary, numeric conventions, fixtures, splits, thresholds and go or no go gates before any code exists. A spatial
frequency is not a light frequency, labels stay host supplied, and the `Signal` path, the stage order and the Store
formats are unchanged. Issue #143 adds the first types, in the opt in package `monada.neuron.visual`: bounded shape
records, a packed binary mask, a canonical geometry and its separate pose. Issue #142 adds the regenerated fixture
corpus, and issue #144 a deterministic primitive fitter that explains a mask as a posed circle, square or catalogue
triangle (or, with a host annotation, a composite of them), or abstains with a typed reason; it fits shapes and never
names objects ([evidence](docs/benchmarks/visual-primitive-fitter.md)). Issue #145 adds the lossless `Contour` (pixel
edge rings with holes, 8 connected foreground) and `SignedDistanceField` views of a mask; both invert to every fixture
mask exactly ([evidence](docs/benchmarks/visual-contour-sdf.md)). Issue #147 adds color as its own value: bounded
`ImagePlane` samples in sRGB or linear light, an `RgbaImage` of named `R`, `G`, `B` planes with straight linear alpha,
and an 8 bit `SrgbCodec`; every fixture image survives decode, linearize and encode byte for byte
([evidence](docs/benchmarks/visual-color.md)). Issue #148 adds the scalar reference `Dft2d`: a separable 2D
Fourier transform and its inverse on one named plane, any size up to 64x64 (rectangular and non power of two
included), returning a `Spectrum2D` that keeps the full complex plane with its basis, source color space and channel;
bins are cycles per image width and height, never light frequencies, and every fixture plane inverts to its exact
bytes ([evidence](docs/benchmarks/visual-dft2d.md)). Issue #149 adds the scalar reference `Haar2d`: an orthonormal
multiscale 2D Haar decomposition and its inverse on one named plane with power of two sides (any other size is a typed
`NOT_POWER_OF_TWO`, never padded) and at most six levels, returning a `WaveletPyramid2D` whose subbands are addressed by
level (a dyadic scale in pixels, never a frequency in Hz) and orientation (`LL`, `LH`, `HL`, `HH`); every fixture plane
keeps its energy and inverts to its exact bytes, and every plane with Section 8.9 subband gold meets it
([evidence](docs/benchmarks/visual-haar2d.md)).

Epic #182 researches a separate, bounded language task: selecting an English or Spanish expression for an ambiguous
word in context, or abstaining. Its [data feasibility report](docs/experiments/bilingual-sense-feasibility.md)
(issue #183) finds no openly redistributable, human-annotated set for both directions, so the task is feasible only
with a new, independently annotated dataset over Tatoeba and Europarl text, family-disjoint splits and registered
stop rules. It changes no code and does not reopen the NCM wave pipeline.
Its pre-registered protocol [`bilingual-sense/1`](docs/experiments/bilingual-sense-v1.md) (issue #184,
[ADR 0051](docs/adr/0051-bilingual-sense-evaluation-protocol.md)) freezes the sources, family-disjoint splits,
annotation and data gates, majority, nearest-example and lexical controls, a Neuron hypothesis/evidence candidate, an
optional wave-token arm with matched controls, margins and per-direction stop/go rules before any data is labeled.
Because no human annotators are available, [`bilingual-sense/2`](docs/experiments/bilingual-sense-v2.md) (issue #188,
[ADR 0052](docs/adr/0052-ai-agent-annotation-bilingual-sense.md)) replaces them with two AI annotators from different
model families and an AI adjudicator under frozen prompts, logging and sealing rules. Its labels are `agent-gold`, not
human annotation: every verdict is exploratory, optionally bounded by a pre-declared owner audit, and none is
independently human-validated evidence or opens sentence translation.
The step-8 [harness](docs/benchmarks/bilingual-sense.md) (issue #185, `runBilingualSense`) implements the arms,
selection, metrics, bootstrap and checks in the evaluation module and runs only as a synthetic self-test until the v2
prerequisites (agent configuration, steps 2 to 7, sealed hashes) hold; it has produced no result.

## Design Principles

### 1. Do not build an LLM wrapper

LLMs can be used as external capabilities, but Monada Neuron should not depend on an LLM as its identity or core intelligence model.

### 2. Keep cognition separate from memory

Monada Neuron is responsible for cognitive processing.

Monada Resonance Store is responsible for long-term resonance memory.

### 3. Prefer measurable behavior

Each phase should include evaluation, diagnostics, or observable metrics before optimization.

### 4. Preserve modular evolution

Aeons and nodes should be replaceable, testable, and evolvable without rewriting the whole system.

### 5. Use Java as a first-class implementation language

The project is intended to be implemented in modern Java, using the latest stable language features whenever they make sense.

### 6. Treat resonance as a first-class concept

Resonance should not be only a metaphor. It should progressively become a measurable relationship between signals, patterns, states, and outcomes.

## Non-Goals

This project is not intended to be:

- a chatbot clone;
- a LangChain clone;
- a generic RAG application;
- a traditional neural network framework;
- a simple prompt orchestration layer;
- a database replacement;
- a replacement for Monada Resonance Store.

## Long-Term Direction

The long-term research direction is to explore whether an artificial intelligent system can emerge from coordinated specialized units that:

1. receive signals;
2. encode signals into resonance-compatible representations;
3. reason over relationships and patterns;
4. retrieve related experience from external resonance memory;
5. evaluate outcomes;
6. extract error;
7. evolve internal strategies;
8. act through explicit capabilities;
9. preserve a coherent cognitive identity over time.

## Guiding Statement

> **Monada Neuron is a modular artificial intelligence system built around signals, Aeons, resonance, adaptation, and evolution. It may use LLMs, LangChain, or external tools, but it must not become dependent on them as its core architecture.**

## License

Monada Neuron is licensed under the [Apache License 2.0](LICENSE).

This license permits use, modification, distribution, and commercial integration while preserving attribution and patent protections.
