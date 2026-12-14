#!/usr/bin/env bash
# Runs the JMH part of docs/experiments/numerical-kernel-v1.md (issue #231). Nothing it writes is committed.
#
# Usage: run-jmh.sh <kernel|jit|composition|end-to-end|hotspots> <output dir> [variants dir]
#
# JAVA names the java executable (default: the one on PATH). Build first:
#   ./gradlew :monada-neuron-evaluation:classes
# Every part but hotspots also reports cycles per operation (Linux only; see numerical-kernel-v1-amendment.md).
# end-to-end and hotspots read <variants dir>/{base,port,math}, made by make-variant.sh and built the same way.
set -eu

part="$1"
out="$2"
variants="${3:-}"
java="${JAVA:-java}"
root="$(cd "$(dirname "$0")/../../.." && pwd)"
mkdir -p "$out"

jars="$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2" \
  \( -name 'jmh-core-1.37.jar' -o -name 'jopt-simple-5.0.4.jar' -o -name 'commons-math3-3.6.1.jar' \) | paste -sd:)"

# -foe: without it a failed benchmark is only logged, and its row is missing from the results.
jmh() { # <tree> <result name> <jmh arguments...>
  local tree="$1" name="$2"
  shift 2
  local classes="$tree/monada-neuron-evaluation/build/classes/java/main:$tree/monada-neuron-evaluation/build/resources/main:$tree/build/classes/java/main"
  # The variants are copies of an older revision: only the profiler comes from this checkout.
  classes="$classes:$root/monada-neuron-evaluation/build/classes/java/main"
  "$java" --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED -cp "$classes:$jars" org.openjdk.jmh.Main \
    -foe true -bm avgt -t 1 -rf json -rff "$out/$name.json" "$@" > "$out/$name.log" 2>&1
}

# Benchmarks of the repository as they are, one case per line.
cases=(fitter render spectral scalar dft dft2d synthesis cycle haar2d)
end_to_end() { # <case> <tree> <result name> <jmh arguments...>
  local case="$1" tree="$2" name="$3"
  shift 3
  local select
  case "$case" in
    fitter) select=('PrimitiveFitterBenchmark.fit') ;;
    render) select=('ShapeInstanceReuseBenchmark.renderOneInstance' -p geometries=1 -p instancesPerGeometry=1) ;;
    spectral) select=('SpectralResonanceDynamicsBenchmark' -p mixture=DENSE -p sampleCount=256,4096) ;;
    scalar) select=('ScalarResonanceBenchmark.(benchmarkBatch|benchmarkScalarBatchSoA|benchmarkVectorBatchSoA)$' -p batchSize=256) ;;
    dft) select=('DftWaveDecomposerBenchmark' -p sampleCount=64,1024) ;;
    dft2d) select=('Dft2dBenchmark.forward' -p size=32x32,64x64) ;;
    synthesis) select=('WaveSynthesizerBenchmark' -p sampleCount=64,1024) ;;
    cycle) select=('CognitiveCycleBenchmark.benchmarkCognitiveCycleNoOp') ;;
    haar2d) select=('Haar2dBenchmark.forward' -p size=32x32,64x64) ;;
  esac
  jmh "$tree" "$name-$case" "${select[@]}" "$@"
}

profile=(-prof gc -prof monada.neuron.evaluation.jmh.WorkerCyclesProfiler)
contract=(-f 2 -wi 5 -i 5 -w 1s -r 1s "${profile[@]}")
case "$part" in
  kernel)
    for distribution in ZERO SMALL SMALL_POLLUTED POSE REPEATED; do
      jmh "$root" "kernel-pair-$distribution" 'TrigKernelBenchmark.(identity|.*Pair)$' -p "distribution=$distribution" "${profile[@]}"
    done
    for distribution in SMALL POSE; do
      jmh "$root" "kernel-single-$distribution" 'TrigKernelBenchmark.(strict|port)(Sin|Cos)$' -p "distribution=$distribution" "${profile[@]}"
    done ;;
  jit)
    select=('TrigKernelBenchmark.(strictPair|portPair)$' -p distribution=SMALL,SMALL_POLLUTED,POSE "${profile[@]}")
    jmh "$root" jit-default "${select[@]}"
    jmh "$root" jit-no-escape-analysis "${select[@]}" -jvmArgsAppend -XX:-DoEscapeAnalysis
    jmh "$root" jit-inline-1000 "${select[@]}" -jvmArgsAppend -XX:FreqInlineSize=1000
    jmh "$root" jit-c1 "${select[@]}" -jvmArgsAppend -XX:TieredStopAtLevel=1 ;;
  composition)
    for round in 1 2; do
      for workload in 1:1:0:32:UNIQUE 8:1:0:64:UNIQUE 8:100:0:64:UNIQUE 8:100:100:64:UNIQUE 10:100:50:32:UNIQUE \
          100:10:10:32:UNIQUE 256:1:0:64:UNIQUE 256:10:100:64:UNIQUE 8:1000:0:32:UNIQUE 8:100:0:64:CONTRACT; do
        jmh "$root" "composition-$round-${workload//:/-}" 'SyntheticCompositionBenchmark' -f 1 -p "workload=$workload" "${profile[@]}"
      done
    done ;;
  end-to-end)
    for round in 1 2; do
      for case in "${cases[@]}"; do
        for variant in base port math; do
          end_to_end "$case" "$variants/$variant" "e2e-$variant-$round" "${contract[@]}"
        done
      done
    done ;;
  hotspots)
    for case in "${cases[@]}"; do
      end_to_end "$case" "$variants/base" hotspots -f 1 -wi 5 -i 5 -w 1s -r 1s -prof "jfr:dir=$out/jfr"
    done ;;
  *) echo "unknown part: $part" >&2; exit 2 ;;
esac
