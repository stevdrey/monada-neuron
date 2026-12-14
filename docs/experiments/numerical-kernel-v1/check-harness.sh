#!/usr/bin/env bash
# Negative controls of the measurement harness (issue #231, amendment 2). Run after
#   ./gradlew :monada-neuron-evaluation:classes
# The rejected partial counter read is WorkerCyclesProfilerTest.
set -eu

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

PYTHONDONTWRITEBYTECODE=1 python3 "$here/test_summarize.py"

# Without warm up the profiler finds no benchmark thread in the first measured iteration and fails the benchmark.
printf '#!/usr/bin/env bash\nexec "%s" "$@" -f 1 -wi 0 -i 1\n' "${JAVA:-java}" > "$work/java"
chmod +x "$work/java"
if JAVA="$work/java" "$here/run-jmh.sh" jit "$work/results"; then
  echo "a failed benchmark went unnoticed" >&2
  exit 1
fi
grep -q 'no benchmark thread was counted' "$work/results/jit-default.log"
echo "a failed benchmark stops run-jmh.sh: OK"
