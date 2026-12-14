#!/usr/bin/env python3
"""Summary of JMH files as TSV on stdout (issue #231, amendments 1 and 2). Standard library only.

Usage: summarize.py <output dir of replay.py or run-jmh.sh>

Compares cycles per operation with the reference of the same case, in two ways:

* pooled, the calculation of amendment 1: 99.9% Student intervals over all iterations of all forks. Iterations of one JVM
  are not independent, so these intervals can be too narrow. Kept to trace the published numbers.
* by fork, the sensitivity analysis of amendment 2: one value for each fork, its mean, and a 99.9% interval over the
  change of each round against the reference fork of the same round. "few" means too few forks for a statement.

A directory of replay.py has manifest.json, and then every expected row must be there once, and no other, with the
expected settings. Without a manifest only duplicates, mixed settings and unequal rounds are found, and stderr says so.
"""
import glob
import json
import math
import os
import re
import statistics
import sys
from collections import defaultdict

# Two sided 99.9% quantiles of Student's t, by degrees of freedom.
T999 = {1: 636.619, 2: 31.599, 3: 12.924, 4: 8.610, 5: 6.869, 6: 5.959, 7: 5.408, 8: 5.041, 9: 4.781, 14: 4.140,
        19: 3.883, 24: 3.745, 29: 3.659, 39: 3.558, 49: 3.500}
MINIMUM_FORKS = 5
METRICS = {"worker.cycles": ("cycles", "cycles/op"), "worker.instructions": ("instructions", "insns/op")}
SETTINGS = ("forks", "warmupIterations", "measurementIterations")


class Invalid(Exception):
    """The files are not one complete, consistent run."""


def require(condition, message):
    if not condition:
        raise Invalid(message)


def forks(result, where):
    """{metric: [iterations of fork 1, iterations of fork 2, ...]} of one JMH result."""
    values = {"time": result["primaryMetric"]["rawData"]}
    for key, metric in result["secondaryMetrics"].items():
        name, unit = ("bytes", "B/op") if key.endswith("gc.alloc.rate.norm") else METRICS.get(key, (None, None))
        if name:
            require(metric["scoreUnit"] == unit, f"{where}: {name} in {metric['scoreUnit']}, not {unit}")
            values[name] = metric["rawData"]
    for name in ("time", "cycles", "instructions", "bytes"):
        require(name in values, f"{where}: no {name}")
        require(len(values[name]) == result["forks"], f"{where}: {name} has {len(values[name])} forks")
        for fork in values[name]:
            require(len(fork) == result["measurementIterations"], f"{where}: {name} has {len(fork)} iterations")
            require(all(isinstance(v, (int, float)) and math.isfinite(v) for v in fork), f"{where}: {name} not finite")
    return values


def load(path):
    with open(path) as file:
        return json.load(file)


def read_manifest(directory):
    """Rows of a replay, after checking that the files are exactly the expected ones."""
    manifest = load(os.path.join(directory, "manifest.json"))
    expected = {row["file"]: row for row in manifest["rows"]}
    require(len(expected) == len(manifest["rows"]), "the manifest names a file twice")
    found = {os.path.basename(p) for p in glob.glob(os.path.join(directory, "*.json"))} - {"manifest.json"}
    require(not expected.keys() - found, f"missing: {sorted(expected.keys() - found)}")
    require(not found - expected.keys(), f"unexpected: {sorted(found - expected.keys())}")
    for name, row in expected.items():
        results = load(os.path.join(directory, name))
        require(len(results) == 1, f"{name}: {len(results)} results, not 1")
        result = results[0]
        require(result["benchmark"].endswith("." + row["benchmark"]), f"{name}: holds {result['benchmark']}")
        require((result.get("params") or {}) == row["params"], f"{name}: params {result.get('params')}")
        for key in SETTINGS:
            require(result[key] == row[key], f"{name}: {key} is {result[key]}")
        for key in ("warmupTime", "measurementTime"):
            require(result[key] == row["time"], f"{name}: {key} is {result[key]}")
        require(result["primaryMetric"]["scoreUnit"] == row["unit"], f"{name}: time in another unit")
        yield (row["part"], row["case"]), row["variant"], row["round"], result, name, row["reference"]


def read_published(directory):
    """Rows of run-jmh.sh, whose file names carry the part, the round and the variant."""
    for path in sorted(glob.glob(os.path.join(directory, "*.json"))):
        name = os.path.basename(path)[:-5]
        copy = re.fullmatch(r"e2e-(\w+)-([12])-(\w+)", name)
        arms = re.match(r"composition-([12])-", name)
        for result in load(path):
            method = result["benchmark"].split(".")[-1]
            params = dict(result.get("params") or {})
            if copy:
                variant, round_, part, reference = copy.group(1), copy.group(2), "e2e " + copy.group(3), "base"
                case = " ".join([method, *params.values()])
            elif arms:
                variant, round_, part, reference = params.pop("arm"), arms.group(1), "composition", "STRICT"
                case = params["workload"]
            else:
                part, reference = "jit" if name.startswith("jit") else "kernel", "strict"
                match = re.fullmatch(r"(.*?)(Pair|Sin|Cos)?", method)
                variant, round_ = match.group(1), "1"
                case = " ".join(([name] if part == "jit" else []) + [match.group(2) or "Pair", params["distribution"]])
            yield (part, case), variant, round_, result, name, reference


def table(directory):
    """{case: (reference, {variant: {round: metrics}})}, or Invalid."""
    with_manifest = os.path.exists(os.path.join(directory, "manifest.json"))
    if not with_manifest:
        print("no manifest: a case or variant that is missing everywhere is not detected", file=sys.stderr)
    cases = {}
    settings = defaultdict(set)
    machines = set()
    for case, variant, round_, result, where, reference in (read_manifest if with_manifest else read_published)(directory):
        rounds = cases.setdefault(case, (reference, defaultdict(dict)))[1][variant]
        require(round_ not in rounds, f"{where}: {case} {variant} round {round_} appears twice")
        rounds[round_] = forks(result, where)
        settings[case].add((result["primaryMetric"]["scoreUnit"], result["mode"], result["threads"],
                            result["warmupTime"], result["measurementTime"], *(result[key] for key in SETTINGS)))
        machines.add((result["jdkVersion"], result["vmName"], result["vmVersion"]))
    require(cases, "no results")
    require(len(machines) == 1, f"more than one JVM: {sorted(machines)}")
    for case, (reference, variants) in cases.items():
        require(len(settings[case]) == 1, f"{case}: mixed units or settings")
        require(reference in variants, f"{case}: no reference {reference}")
        for variant, rounds in variants.items():
            require(rounds.keys() == variants[reference].keys(), f"{case}: {variant} has rounds {sorted(rounds)}")
    return cases


def interval(values):
    """Mean and half width of the 99.9% Student interval."""
    if len(values) < 2:
        return statistics.mean(values), math.inf
    require(len(values) - 1 in T999, f"no quantile for {len(values)} values")
    return statistics.mean(values), T999[len(values) - 1] * statistics.stdev(values) / math.sqrt(len(values))


def fork_means(rounds, metric):
    return [statistics.mean(fork) for _, values in sorted(rounds.items()) for fork in values[metric]]


def rows(cases):
    for (part, case), (reference, variants) in cases.items():
        pooled = lambda variant, metric: [x for _, r in sorted(variants[variant].items()) for f in r[metric] for x in f]
        base, base_error = interval(pooled(reference, "cycles"))
        base_forks = fork_means(variants[reference], "cycles")
        for variant, rounds in variants.items():
            cycles, error = interval(pooled(variant, "cycles"))
            by_round = [statistics.mean(x for f in r["cycles"] for x in f)
                        / statistics.mean(x for f in variants[reference][i]["cycles"] for x in f) - 1
                        for i, r in sorted(rounds.items())]
            pooled_separate = abs(cycles - base) > error + base_error and len({c > 0 for c in by_round}) == 1
            means = fork_means(rounds, "cycles")
            change, change_error = interval([a / b - 1 for a, b in zip(means, base_forks)])
            if variant == reference:
                by_fork = "reference"
            elif len(means) < MINIMUM_FORKS:
                by_fork = "few"
            else:
                by_fork = "yes" if abs(change) > change_error else "no"
            spread = statistics.stdev(means) / statistics.mean(means) if len(means) > 1 else math.nan
            yield {"part": part, "case": case, "variant": variant, "cycles": f"{cycles:.6g}",
                   "pooled error": f"{error:.3g}", "pooled change": f"{cycles / base - 1:+.1%}",
                   "pooled separate": "yes" if pooled_separate else "no", "forks": str(len(means)),
                   "fork means": " ".join(f"{m:.5g}" for m in means), "fork spread": f"{spread:.1%}",
                   "paired change": f"{change:+.1%}", "paired error": f"{change_error:.1%}", "fork separate": by_fork,
                   "instructions": f"{statistics.mean(pooled(variant, 'instructions')):.6g}",
                   "time": f"{statistics.mean(pooled(variant, 'time')):.6g}",
                   "bytes": f"{statistics.mean(pooled(variant, 'bytes')):.1f}",
                   "bytes by fork": " ".join(f"{m:.0f}" for m in fork_means(rounds, "bytes"))}


def main(directory):
    lines = list(rows(table(directory)))  # Everything is checked before the first line is printed.
    print(*lines[0].keys(), sep="\t")
    for line in lines:
        print(*line.values(), sep="\t")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    try:
        main(sys.argv[1])
    except Invalid as problem:
        sys.exit(f"rejected: {problem}")
