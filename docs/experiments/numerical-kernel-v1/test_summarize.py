#!/usr/bin/env python3
"""Controls of summarize.py on synthetic JMH files (issue #231, amendment 2). Run: python3 test_summarize.py"""
import contextlib
import copy
import io
import json
import os
import tempfile
import unittest

import replay
import summarize


def result(row, cycles, size=0.0):
    flat = lambda value, unit: {"scoreUnit": unit, "rawData": [[value] * row["measurementIterations"]]}
    return {"benchmark": "monada.neuron.evaluation.jmh." + row["benchmark"], "mode": "avgt", "threads": 1,
            "forks": 1, "warmupIterations": row["warmupIterations"], "measurementIterations": row["measurementIterations"],
            "warmupTime": row["time"], "measurementTime": row["time"], "jdkVersion": "27", "vmName": "vm",
            "vmVersion": "1", "params": row["params"], "primaryMetric": flat(1.0, row["unit"]),
            "secondaryMetrics": {"gc.alloc.rate.norm": flat(size, "B/op"), "worker.cycles": flat(cycles, "cycles/op"),
                                 "worker.instructions": flat(1.0, "insns/op")}}


class SummarizeTest(unittest.TestCase):

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = temporary.name
        self.plan = [row for row in replay.plan() if row["case"] == "pair POSE"]
        self.write("manifest.json", {"rows": self.plan})
        for row in self.plan:
            self.write(row["file"], [result(row, 100.0 if row["variant"] == "strict" else 50.0 + int(row["round"]))])

    def write(self, name, content):
        with open(os.path.join(self.directory, name), "w") as file:
            json.dump(content, file)

    def lines(self):
        return {line["variant"]: line for line in summarize.rows(summarize.table(self.directory))}

    def rejected(self, expected):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaisesRegex(summarize.Invalid, expected):
            self.lines()

    def row(self, variant, round_):
        return next(r for r in self.plan if r["variant"] == variant and r["round"] == str(round_))

    def test_a_complete_run_is_accepted(self):
        lines = self.lines()
        self.assertEqual({"strict", "port", "portShared", "identity"}, lines.keys())
        self.assertEqual("5", lines["port"]["forks"])
        self.assertEqual("yes", lines["port"]["fork separate"])
        self.assertEqual("reference", lines["strict"]["fork separate"])

    def test_divergent_forks_stay_visible_when_their_iterations_agree(self):
        for round_, cycles in enumerate((60.0, 60.0, 60.0, 60.0, 110.0), 1):
            row = self.row("port", round_)
            self.write(row["file"], [result(row, cycles)])
        for round_, cycles in enumerate((60.0, 62.0, 64.0, 66.0, 99.0), 1):
            row = self.row("portShared", round_)
            self.write(row["file"], [result(row, cycles)])
        lines = self.lines()
        self.assertEqual("60 60 60 60 110", lines["port"]["fork means"])
        self.assertEqual("31.9%", lines["port"]["fork spread"])
        self.assertEqual("no", lines["port"]["fork separate"])
        # The pooled calculation takes the repeated iterations for evidence and calls the same data separate.
        self.assertEqual(("yes", "no"), (lines["portShared"]["pooled separate"], lines["portShared"]["fork separate"]))

    def test_missing_variant_or_round(self):
        os.remove(os.path.join(self.directory, self.row("port", 3)["file"]))
        self.rejected("missing")

    def test_stale_file(self):
        self.write("older.json", [result(self.row("port", 1), 1.0)])
        self.rejected("unexpected")

    def test_duplicate_entry(self):
        row = self.row("port", 1)
        self.write(row["file"], [result(row, 1.0), result(row, 2.0)])
        self.rejected("2 results")

    def test_result_of_another_case_under_an_expected_name(self):
        other = copy.deepcopy(self.row("port", 1))
        other["params"] = {"distribution": "ZERO"}
        self.write(self.row("port", 1)["file"], [result(other, 1.0)])
        self.rejected("params")

    def test_other_unit_or_settings(self):
        row = self.row("port", 1)
        for change, expected in (({"unit": "us/op"}, "unit"), ({"measurementIterations": 3}, "measurementIterations"),
                                 ({"time": "1 s"}, "Time")):
            with self.subTest(change):
                self.write(row["file"], [result({**row, **change}, 1.0)])
                self.rejected(expected)

    def test_missing_metric(self):
        row = self.row("port", 1)
        broken = result(row, 1.0)
        del broken["secondaryMetrics"]["worker.cycles"]
        self.write(row["file"], [broken])
        self.rejected("no cycles")

    def test_more_than_one_jvm(self):
        row = self.row("port", 1)
        self.write(row["file"], [{**result(row, 1.0), "vmVersion": "2"}])
        self.rejected("more than one JVM")

    def test_published_layout_rejects_duplicates_and_unequal_rounds_and_claims_nothing_from_few_forks(self):
        for name in os.listdir(self.directory):
            os.remove(os.path.join(self.directory, name))
        arms = {"STRICT": 100.0, "PORT": 50.0}
        base = {**self.row("port", 1), "benchmark": "SyntheticCompositionBenchmark.lifecycle"}
        rows = {a: {**base, "params": {"arm": a, "workload": "8:1:0"}} for a in arms}
        for round_ in (1, 2):
            self.write(f"composition-{round_}-8-1-0.json", [result(rows[a], c) for a, c in arms.items()])
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual("few", self.lines()["PORT"]["fork separate"])
        self.write("composition-2-again.json", [result(rows["PORT"], 1.0)])
        self.rejected("appears twice")
        os.remove(os.path.join(self.directory, "composition-2-again.json"))
        self.write("composition-2-8-1-0.json", [result(rows["STRICT"], 100.0)])
        self.rejected("has rounds")


if __name__ == "__main__":
    unittest.main()
