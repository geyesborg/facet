"""KPI rejection/aggregation tests: no JVM, GPU, or success inferred from an empty window."""
import copy
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
spec = importlib.util.spec_from_file_location("gv_kpi_tested", SCRIPTS / "gv_kpi.py")
kpi = importlib.util.module_from_spec(spec)
spec.loader.exec_module(kpi)


class KpiTests(unittest.TestCase):
    def records(self):
        report = {"status": "PASSED", "frameIntervalWarmSampleCount": 1200,
                  "frameIntervalWarmP50Ms": 3.0, "frameIntervalWarmP95Ms": 5.0, "frameIntervalWarmP99Ms": 6.0,
                  "frameIntervalWarmFromTick": 400, "frameIntervalWarmToTick": 600, "worldTicksAtEnd": 619,
                  "frameIntervalP50Ms": 0.001, "frameIntervalSampleCount": 4000,
                  "sceneCalibrationKey": "world/camera/default", "saveSlot": "qmagnet", "renderDistanceUsed": 18,
                  "cameraRequested": "217.5/48/217.5 180/10", "captureWidth": 1280, "captureHeight": 720,
                  "renderCloudsAtCapture": 2, "pinnedWorldTime": 6000, "framerateLimitSetting": 260, "vsyncEnabled": False}
        process = {"exitCode": 0, "fixtureStatus": "PASSED", "gpuRequirementMet": True,
                   "nativeDeviceName": "actual native GPU"}
        result = {"accepted": True, "exitCode": 0}
        pinned = {"renderer": {"sha256": "renderer"}, "fixture": {"sha256": "fixture"},
                  "reference": {"sha256": "reference"}}
        manifest = {"artifacts": {"renderer": pinned["renderer"], "fixture": pinned["fixture"]}}
        return [report, process, result, manifest, pinned]

    def metric(self, values=None):
        return kpi.warm_metric(*(values or self.records()), reference=False)

    def test_warm_is_the_metric_even_if_cold_looks_faster(self):
        self.assertEqual(self.metric()["p50Ms"], 3)

    def test_empty_partial_or_unidentified_warm_window_is_rejected(self):
        for key, value in (("frameIntervalWarmSampleCount", 0), ("worldTicksAtEnd", 550),
                           ("frameIntervalWarmFromTick", None), ("frameIntervalWarmToTick", 601),
                           ("frameIntervalWarmP50Ms", 0), ("frameIntervalWarmP50Ms", float("nan")),
                           ("frameIntervalWarmP95Ms", None), ("frameIntervalWarmP95Ms", 2)):
            with self.subTest(key=key, value=value):
                values = self.records()
                values[0][key] = value
                with self.assertRaises(kpi.KpiError): self.metric(values)

    def test_missing_exit_status_wrong_gpu_and_nonacceptance_are_rejected(self):
        for index, key, value in ((1, "exitCode", None), (1, "gpuRequirementMet", False),
                                  (1, "fixtureStatus", "UNCALIBRATED_PRESENTED_IMAGE"), (2, "accepted", False)):
            values = self.records()
            values[index][key] = value
            with self.assertRaises(kpi.KpiError): self.metric(values)

    def test_measuring_the_wrong_jar_is_rejected_for_either_arm(self):
        values = self.records()
        values[3]["artifacts"]["renderer"] = {"sha256": "old jar"}
        with self.assertRaises(kpi.KpiError): self.metric(values)
        values = self.records()
        with self.assertRaises(kpi.KpiError): kpi.warm_metric(*values, reference=True)
        values[3]["artifacts"]["renderer"] = values[4]["reference"]
        self.assertEqual(kpi.warm_metric(*values, reference=True)["rendererSha256"], "reference")

    def test_scene_and_camera_difference_is_not_a_speedup(self):
        left, right = self.metric(), self.metric()
        right["conditions"]["cameraRequested"] = "different camera"
        with self.assertRaises(kpi.KpiError): kpi.same_conditions({"facet": left, "celeritas": right})
        right = self.metric()
        right["conditions"]["captureWidth"] = None
        with self.assertRaises(kpi.KpiError): kpi.same_conditions({"facet": left, "celeritas": right})

    def test_a_starved_repetition_is_dropped_from_the_statistics_not_just_named(self):
        # A median that keeps the starved pair is a number about the machine. Three clean pairs must survive with their
        # ratio, and the starved one must not move it - nor be counted toward the three the verdict needs.
        clean = []
        for ratio in (1.10, 1.20, 1.30):
            pair = {"facet": self.metric(), "control": self.metric()}
            pair["facet"]["p50Ms"] = ratio
            pair["control"]["p50Ms"] = 1.0
            pair["facet"]["samples"] = 4400
            pair["control"]["samples"] = 4300
            clean.append(pair)
        starved = {"facet": self.metric(), "control": self.metric()}
        starved["facet"]["p50Ms"] = 99.0
        starved["control"]["p50Ms"] = 1.0
        starved["facet"]["samples"] = 4400
        starved["control"]["samples"] = 1200
        summary = kpi.summarize(clean + [starved], [])
        self.assertEqual([round(x, 2) for x in summary["controlRatios"]], [1.10, 1.20, 1.30])
        self.assertEqual(summary["medianControlRatio"], 1.20)
        self.assertEqual(len(summary["disturbedRepetitions"]), 1)

    def test_ranking_mode_without_a_reference_still_reports_the_control_ratio(self):
        # Dropping the reference arm halves the number of legs a ranking needs; the control ratio is what ranks builds
        # and the reference ratio is what answers "how far from Celeritas", which needs a quiet machine anyway.
        pair = {"facet": self.metric(), "control": self.metric()}
        pair["facet"]["p50Ms"] = 1.16
        pair["control"]["p50Ms"] = 1.0
        summary = kpi.summarize([pair] * 3, [])
        self.assertIsNone(summary["medianPairRatio"])
        self.assertEqual(summary["verdict"], "NO_SPEED_VERDICT", "no reference, no KPI verdict")
        self.assertEqual(summary["medianControlRatio"], 1.16)

    def test_pairs_whose_arms_produced_very_different_frame_counts_have_no_verdict(self):
        # The frames each arm completed is the throughput it actually got. A control leg that managed a quarter of the
        # candidate's frames was starved by something else, and its millisecond figure is not a measurement of the build.
        starved = {"facet": self.metric(), "celeritas": self.metric(), "control": self.metric()}
        starved["facet"]["samples"] = 4461
        # The reference legitimately produces far more frames in the same window - a faster renderer completes more of
        # them - so only the same-family pair may be compared.
        starved["celeritas"]["samples"] = 6768
        starved["control"]["samples"] = 1072
        summary = kpi.summarize([starved] * 3, [])
        self.assertEqual(summary["verdict"], "NO_SPEED_VERDICT")
        self.assertEqual(summary["disturbedRepetitions"], [1, 2, 3])
        # A healthy spread keeps its verdict.
        healthy = {"facet": self.metric(), "celeritas": self.metric()}
        healthy["facet"]["samples"] = 4461
        healthy["celeritas"]["samples"] = 6768
        self.assertEqual(kpi.summarize([healthy] * 3, [])["verdict"], "NOT_SLOWER",
                         "a 1.67x frame-count gap against the reference is normal and must not be called starvation")
        # Two same-family arms that disagree by 1.67x are starved, reference or none.
        skewed = {"facet": self.metric(), "control": self.metric()}
        skewed["facet"]["samples"] = 4461
        skewed["control"]["samples"] = 2600
        self.assertEqual(kpi.summarize([skewed] * 3, [])["verdict"], "NO_SPEED_VERDICT")

    def test_goal_condition_needs_every_percentile_faster_in_every_pair(self):
        def pair(scale99):
            facet, celeritas = self.metric(), self.metric()
            for key in ("p50Ms", "p95Ms", "p99Ms"):
                celeritas[key] = facet[key] * 1.2
            celeritas["p99Ms"] = facet["p99Ms"] * scale99
            return {"facet": facet, "celeritas": celeritas}
        self.assertEqual(kpi.summarize([pair(1.2)] * 3, [])["goalCondition"], "MET")
        # One pair whose p99 is slower fails the condition even though every median is below 1.
        self.assertEqual(kpi.summarize([pair(1.2), pair(1.2), pair(0.9)], [])["goalCondition"], "NOT_MET")

    def test_external_cpu_is_the_machine_minus_this_run_and_its_legs(self):
        # The legs' own CPU must not count against the run: a quiet machine whose busy time is all the game's reads ~0.
        start = {"busy": 100.0, "own": 1.0, "children": 10.0, "wall": 0.0}
        quiet = {"busy": 500.0, "own": 2.0, "children": 409.0, "wall": 200.0}
        self.assertAlmostEqual(kpi.external_cores(start, quiet), 0.0)
        # Something else taking two cores for the whole run is seen, whatever the legs did.
        loaded = {"busy": 900.0, "own": 2.0, "children": 409.0, "wall": 200.0}
        self.assertAlmostEqual(kpi.external_cores(start, loaded), 2.0)

    def test_single_pairs_asymmetric_flags_or_frame_caps_never_pass_the_kpi(self):
        pair = {"facet": self.metric(), "celeritas": self.metric()}
        self.assertEqual(kpi.summarize([pair], [])["verdict"], "NO_SPEED_VERDICT")
        self.assertEqual(kpi.summarize([pair] * 3, ["-Dchanged=true"])["verdict"], "NO_SPEED_VERDICT")
        self.assertEqual(kpi.summarize([pair] * 3, [])["verdict"], "NOT_SLOWER")
        pair["celeritas"]["p50Ms"] = 1
        self.assertEqual(kpi.summarize([pair] * 3, [])["verdict"], "SLOWER")
        pair["facet"]["conditions"]["framerateLimitSetting"] = 120
        self.assertEqual(kpi.summarize([pair] * 3, [])["verdict"], "NO_SPEED_VERDICT")

    def test_statistic_is_the_median_of_paired_ratios_not_unpaired_medians(self):
        pairs = []
        for left, right in ((2, 1), (100, 1000), (30, 10)):
            pair = {"facet": self.metric(), "celeritas": self.metric()}
            pair["facet"]["p50Ms"], pair["celeritas"]["p50Ms"] = left, right
            pairs.append(pair)
        self.assertEqual(kpi.summarize(pairs, [])["medianPairRatio"], 2)

    def test_an_unaccepted_leg_is_named_before_any_report_is_parsed(self):
        # A leg that never produced a report must fail with its own problems, not with a JSON parse error.
        values = self.records()
        values[2] = {"accepted": False, "exitCode": 1, "problems": ["harness exited 1"]}
        with self.assertRaises(kpi.KpiError) as caught:
            self.metric(values)
        self.assertIn("not accepted", str(caught.exception))

    def test_a_control_build_is_compared_same_arm_so_machine_drift_cancels(self):
        # The reference ratio answers "how far from Celeritas are we"; the control ratio answers "is this build faster
        # than that build", and it is the only one that can rank two builds: both legs are the same renderer family in
        # the same window, so a machine that slows down moves both.
        def metric(p50):
            pair = {"facet": self.metric(), "celeritas": self.metric()}
            pair["control"] = self.metric()
            pair["facet"]["p50Ms"] = p50
            pair["control"]["p50Ms"] = 1.0
            return pair

        pairs = [metric(1.10), metric(1.30), metric(1.20)]
        summary = kpi.summarize(pairs, [])
        self.assertEqual([round(x, 2) for x in summary["controlRatios"]], [1.10, 1.30, 1.20])
        self.assertEqual(summary["medianControlRatio"], 1.20)
        # A pair set without a control still summarises; it simply has no control ratio.
        self.assertNotIn("medianControlRatio", kpi.summarize([{"facet": self.metric(), "celeritas": self.metric()}] * 3, []))

    def test_stage_artifacts_are_bound_to_explicit_successful_build_provenance(self):
        with tempfile.TemporaryDirectory() as tmp:
            stage = Path(tmp)
            renderer, fixture, reference = (stage / name for name in (
                "facet-forge-mc1.12.2-test.jar", "facet-validation-client-test.jar", "reference.jar"))
            for path in (renderer, fixture, reference): path.write_bytes(path.name.encode())
            provenance = {"head": "a" * 40, "buildExitCode": 0, "artifacts": {
                path.name: {"sha256": kpi.digest(path)} for path in (renderer, fixture)}}
            (stage / "build-provenance.json").write_text(json.dumps(provenance))
            self.assertEqual(kpi.inputs(stage, reference)["renderer"]["sha256"], kpi.digest(renderer))
            renderer.write_bytes(b"stale or replaced jar")
            with self.assertRaises(kpi.KpiError): kpi.inputs(stage, reference)


class FreePackCopyTests(unittest.TestCase):
    def test_pack_copy_goes_and_reports_stay(self):
        import os
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            game = Path(tmp)
            for name in ("mods", "cache", "logs", "screenshots"):
                (game / name).mkdir()
                (game / name / "f").write_text("x")
            with patch.dict(os.environ, {"FACET_KPI_KEEP_PACK": ""}):
                kpi.free_pack_copy(game)
            self.assertFalse((game / "mods").exists())
            self.assertFalse((game / "cache").exists())
            self.assertTrue((game / "logs/f").exists())
            self.assertTrue((game / "screenshots/f").exists())

    def test_keep_switch(self):
        import os
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            game = Path(tmp)
            (game / "mods").mkdir()
            with patch.dict(os.environ, {"FACET_KPI_KEEP_PACK": "1"}):
                kpi.free_pack_copy(game)
            self.assertTrue((game / "mods").exists())


if __name__ == "__main__":
    unittest.main()
