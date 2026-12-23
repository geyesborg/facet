"""Contract for the gate leg tick-attribution bundle (q-facet-v040-2570).

The contract is behavioural, not textual: gv_leg's own functions are executed and their
return values / mutated state are asserted. A gate leg (name carries "gate") must come out
of make_plan with the tick instruments armed and the gate window aligned, a caller's
explicit key must win over the bundle, a non-gate leg must be untouched, and a console
missing any of the four evidence tags must be reported incomplete - the gate2rem7 extract
lost FACET_FRAME_TICK_PERCENTILES and never had SPLIT2 / FRAME_TAIL rows at all.
"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import gv_leg as runner


class GateBundleArming(unittest.TestCase):
    def test_gate_leg_gets_tick_instruments_and_window(self):
        harness, extras = {}, []
        self.assertTrue(runner.apply_gate_instruments("e2e-fly-valoff-gate2rem9", harness, extras))
        for key in ("tickTimings", "tickSplit2", "tickTimingsCpu"):
            self.assertEqual("true", harness[key])
        self.assertEqual(("400", "650"), (harness["tickTimingsFrom"], harness["tickTimingsTo"]))
        self.assertEqual("true", harness["frameBudget"])
        self.assertIn("-Dfacet.debug.probes=" + runner.GATE_FRAME_TAIL_PROBES, extras)

    def test_gate_leg_arms_tick_percentiles_with_reachable_buffer(self):
        # Regression for gateleg-0430: FramePassTimings prints the percentile report only
        # when its buffer fills, the buffer defaults to 4 096 frames, and that leg presented
        # 2 329 frames in total - the required console line was unreachable. The bundle must
        # arm the report and size the buffer below a gate leg's frame count.
        harness, extras = {}, []
        runner.apply_gate_instruments("e2e-fly-valoff-gateleg-0430", harness, extras)
        self.assertEqual("true", harness["tickPercentiles"])
        self.assertLess(int(harness["tickPercentileFrames"]), 2329)
        self.assertGreaterEqual(int(harness["tickPercentileFrames"]), 64)

    def test_caller_key_wins_over_bundle(self):
        harness = {"tickTimingsTo": "600"}
        runner.apply_gate_instruments("gate-x", harness, [])
        self.assertEqual("600", harness["tickTimingsTo"])

    def test_existing_probes_arg_is_extended_not_duplicated(self):
        extras = ["-Dfacet.debug.probes=facet.vulkan.frameSlow"]
        runner.apply_gate_instruments("gate-x", {}, extras)
        self.assertEqual(1, len(extras))
        self.assertIn("facet.vulkan.frameSlow", extras[0])
        self.assertIn("facet.vulkan.frameTail", extras[0])

    def test_non_gate_leg_untouched(self):
        harness, extras = {}, []
        self.assertFalse(runner.apply_gate_instruments("e2e-fly-plain", harness, extras))
        self.assertEqual({}, harness)
        self.assertEqual([], extras)


class GateEvidenceCompleteness(unittest.TestCase):
    FULL = ("[Facet] FACET_TICK_SPLIT ticks=250\n[Facet] FACET_TICK_SPLIT2 ticks=250\n"
            "[Facet] FACET_FRAME_TAIL frame=1\n[Facet] FACET_FRAME_TICK_PERCENTILES tickFrames=1\n")

    def test_complete_console_reports_nothing_missing(self):
        self.assertEqual([], runner.missing_gate_evidence(self.FULL))

    def test_split2_alone_does_not_satisfy_split(self):
        text = self.FULL.replace("[Facet] FACET_TICK_SPLIT ticks=250\n", "")
        self.assertEqual(["FACET_TICK_SPLIT"], runner.missing_gate_evidence(text))

    def test_empty_console_reports_all_four(self):
        self.assertEqual(list(runner.GATE_EVIDENCE_TAGS), runner.missing_gate_evidence(""))


if __name__ == "__main__":
    unittest.main()
