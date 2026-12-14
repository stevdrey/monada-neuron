#!/usr/bin/env python3
"""The replay of amendment 2 (issue #231): one fresh directory, one manifest of expected rows, one run. Standard library.

Usage: replay.py <new output dir> <variants dir>

JAVA names the java executable. Build the checkout and the base and port copies of make-variant.sh first. Refuses a
directory that exists and a checkout with uncommitted changes. Stops at the first failed benchmark. Summarize with
summarize.py <output dir>, which rejects anything the manifest does not expect.
"""
import json
import os
import subprocess
import sys
import time

ROUNDS = 5
PROFILERS = ["-prof", "gc", "-prof", "monada.neuron.evaluation.jmh.WorkerCyclesProfiler"]
KERNEL = {"strictPair": "strict", "portPair": "port", "portSharedPair": "portShared", "identity": "identity"}
DISTRIBUTIONS = ["SMALL", "SMALL_POLLUTED", "POSE"]
LIFECYCLES = ["PLAIN:STRICT", "PLAIN:PORT", "PLAIN:PORT_SHARED", "PREPARED_POSE:STRICT", "PREPARED_SHARED:STRICT",
              "PREPARED_OWN:STRICT"]
WORKLOADS = ["1:1:0", "1:100:0", "1:100:100", "8:1:0", "8:100:0", "8:100:100", "256:1:0", "256:10:0", "256:10:100"]
SINGLE_RENDER = ["1:1:0", "8:1:0", "256:1:0"]
CONTROLS = [("WaveSynthesizerBenchmark.synthesize", {"basis": b, "sampleCount": n}) for b in ("HAAR", "DFT")
            for n in ("64", "1024")] + [("Haar2dBenchmark.forward", {"size": s}) for s in ("32x32", "64x64")]


def plan():
    """Every invocation in order. One invocation is one fork; variants of a case are neighbours in every round."""
    for round_ in range(1, ROUNDS + 1):
        for distribution in DISTRIBUTIONS:
            for method, variant in KERNEL.items():
                yield item("kernel", f"pair {distribution}", variant, "strict", round_, "checkout",
                           f"TrigKernelBenchmark.{method}", {"distribution": distribution}, 500, "ns/op")
        for method, workloads in (("lifecycle", WORKLOADS), ("construct", SINGLE_RENDER), ("render", SINGLE_RENDER)):
            for workload in workloads:
                for variant in LIFECYCLES:
                    yield item(method, workload, variant, "PLAIN:STRICT", round_, "checkout",
                               f"RotationLifecycleBenchmark.{method}", {"variant": variant, "workload": workload}, 500,
                               "us/op")
        for benchmark, params in CONTROLS:
            for variant in ("base", "port"):
                yield item("end to end", " ".join([benchmark, *params.values()]), variant, "base", round_, variant,
                           benchmark, params, 1000, "us/op")


def item(part, case, variant, reference, round_, tree, benchmark, params, millis, unit):
    name = "-".join([part, case, variant, str(round_)])
    return {"file": "".join(c if c.isalnum() else "_" for c in name) + ".json", "part": part, "case": case,
            "variant": variant, "reference": reference, "round": str(round_), "tree": tree, "benchmark": benchmark,
            "params": params, "forks": 1, "warmupIterations": 5, "measurementIterations": 5,
            "time": f"{millis} ms" if millis < 1000 else "1 s", "unit": unit}


def command(java, jars, root, tree, entry, out):
    classes = []
    for directory in dict.fromkeys([tree, root]):
        classes += [f"{directory}/monada-neuron-evaluation/build/classes/java/main",
                    f"{directory}/monada-neuron-evaluation/build/resources/main"]
        if directory == tree:
            classes.append(f"{directory}/build/classes/java/main")
    time_ = entry["time"].replace(" ", "")
    params = [x for key, value in entry["params"].items() for x in ("-p", f"{key}={value}")]
    return [java, "--add-modules", "jdk.incubator.vector", "--enable-native-access=ALL-UNNAMED", "-cp",
            ":".join(classes + jars), "org.openjdk.jmh.Main", entry["benchmark"].replace(".", r"\.") + "$", "-foe", "true",
            "-bm", "avgt", "-t", "1", "-f", "1", "-wi", str(entry["warmupIterations"]), "-i",
            str(entry["measurementIterations"]), "-w", time_, "-r", time_, *params, *PROFILERS, "-rf", "json", "-rff",
            os.path.join(out, entry["file"])]


def output(*arguments):
    return subprocess.run(arguments, check=True, capture_output=True, text=True).stdout.strip()


def main(out, variants):
    root = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../.."))
    if output("git", "-C", root, "status", "--porcelain"):
        sys.exit("commit first: the manifest names one revision")
    java = os.environ.get("JAVA", "java")
    jars = []
    cache = os.path.join(os.environ.get("GRADLE_USER_HOME", os.path.expanduser("~/.gradle")), "caches/modules-2")
    for name in ("jmh-core-1.37.jar", "jopt-simple-5.0.4.jar", "commons-math3-3.6.1.jar"):
        jars.append(output("find", cache, "-name", name).splitlines()[0])
    os.makedirs(out)  # Fails when it exists, so no row of an older run can be read.
    out = os.path.abspath(out)
    trees = {"checkout": root, "base": os.path.abspath(f"{variants}/base"), "port": os.path.abspath(f"{variants}/port")}
    entries = list(plan())
    version = subprocess.run([java, "-version"], capture_output=True, text=True, check=True).stderr.splitlines()
    example = [x.replace(os.path.expanduser("~"), "~") for x in command(java, jars, root, root, entries[0], out)]
    with open(os.path.join(out, "manifest.json"), "w") as file:
        json.dump({"revision": output("git", "-C", root, "rev-parse", "HEAD"), "java": version, "load": os.getloadavg(),
                   "started": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "command": example, "rows": entries}, file, indent=1)
    for number, entry in enumerate(entries, 1):
        with open(os.path.join(out, entry["file"][:-5] + ".log"), "w") as log:
            code = subprocess.run(command(java, jars, root, trees[entry["tree"]], entry, out), stdout=log,
                                  stderr=subprocess.STDOUT).returncode
        if code:
            sys.exit(f"failed: {entry['file'][:-5]}.log")
        if number % 50 == 0:
            print(f"{number} of {len(entries)}", flush=True)
    print(f"complete: {len(entries)} rows, load after {os.getloadavg()[0]:.2f}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
