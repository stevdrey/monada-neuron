#!/usr/bin/env python3
"""Summary of the JMH files of run-jmh.sh as TSV on stdout (issue #231, amendment 1). Standard library only.

Usage: summarize.py <output dir of run-jmh.sh>

Compares cycles per operation with the reference (strictPair, strictSin, strictCos, STRICT or the base copy) of the same
case: separate = the 99.9% Student intervals do not overlap and both rounds, if there are two, have the same sign.
"""
import glob
import json
import math
import os
import re
import statistics
import sys
from collections import defaultdict

T999 = {4: 8.610, 9: 4.781, 19: 3.883}  # two sided 99.9%, by degrees of freedom
METRICS = {"worker.cycles": "cycles", "worker.instructions": "instructions"}


def read(path):
    """Yields (case, variant, {metric: iterations}) for every result of one file."""
    name = os.path.basename(path)[:-5]
    copy = re.fullmatch(r"e2e-(\w+)-([12])-(\w+)", name)
    arms = re.match(r"composition-([12])-", name)
    for result in json.load(open(path)):
        method = result["benchmark"].split(".")[-1]
        params = dict(result.get("params") or {})
        if copy:
            variant, round_, part = copy.group(1), copy.group(2), "e2e " + copy.group(3)
            case = " ".join([method, *params.values()])
        elif arms:
            variant, round_, part = params.pop("arm"), arms.group(1), "composition"
            case = params["workload"]
        else:
            part = "jit" if name.startswith("jit") else "kernel"
            match = re.fullmatch(r"(.*?)(Pair|Sin|Cos)?", method)
            variant, round_ = match.group(1), "1"
            case = " ".join(([name] if part == "jit" else []) + [match.group(2) or "Pair", params["distribution"]])
        values = {"time": [v for fork in result["primaryMetric"]["rawData"] for v in fork]}
        for key, metric in result["secondaryMetrics"].items():
            key = "bytes" if key.endswith("gc.alloc.rate.norm") else METRICS.get(key)
            if key:
                values[key] = [v for fork in metric["rawData"] for v in fork]
        yield (part, case), variant, round_, values


def interval(values):
    return statistics.mean(values), T999[len(values) - 1] * statistics.stdev(values) / math.sqrt(len(values))


def main(directory):
    table = defaultdict(lambda: defaultdict(lambda: defaultdict(dict)))
    for path in sorted(glob.glob(os.path.join(directory, "*.json"))):
        for case, variant, round_, values in read(path):
            table[case][variant][round_] = values
    print("part", "case", "variant", "cycles", "error", "change", "rounds", "separate", "instructions", "time", "bytes",
          sep="\t")
    for (part, case), variants in table.items():
        reference = next(v for v in ("strict", "STRICT", "base") if v in variants)
        pooled = lambda variant, metric: [x for r in variants[variant].values() for x in r[metric]]
        base, base_error = interval(pooled(reference, "cycles"))
        for variant, rounds in variants.items():
            cycles, error = interval(pooled(variant, "cycles"))
            changes = [statistics.mean(r["cycles"]) / statistics.mean(variants[reference][i]["cycles"]) - 1
                       for i, r in sorted(rounds.items())]
            separate = abs(cycles - base) > error + base_error and len({c > 0 for c in changes}) == 1
            print(part, case, variant, f"{cycles:.6g}", f"{error:.3g}", f"{cycles / base - 1:+.1%}",
                  " ".join(f"{c:+.1%}" for c in changes), "yes" if separate else "no",
                  f"{statistics.mean(pooled(variant, 'instructions')):.6g}",
                  f"{statistics.mean(pooled(variant, 'time')):.6g}",
                  f"{statistics.mean(pooled(variant, 'bytes')):.1f}", sep="\t")


if __name__ == "__main__":
    main(sys.argv[1])
