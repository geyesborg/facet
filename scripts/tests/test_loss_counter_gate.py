"""Positive and negative controls for the loss-counter gate (drawpath audit X-1).

The synthetic logs are the gate's script-level positive controls: a nonzero aggregate, a
stalled device, present failures, native-pass refusals and batch-route losses must each turn
into a problem, a clean run must produce none, and evidence the log limiter cut must read as
unproven rather than clean.
"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import loss_counter_gate


def verify_line(**overrides):
    parts = {
        "lossAggregate": "[postAcceptDroppedGroups=0,orderingFlushFailures=0,"
                         "orderingFlushDroppedBatches=0,stalledGeometryDrops=0,"
                         "stalledGeometryDroppedBatches=0,unflushedTargetGroupsDropped=0,"
                         "windowFlushFailures=0,staleGroupRefusals=0,total=0]",
        "gpuStalled": "false",
        "swapPointExceptions": "0",
        "logLimitSuppressed": "0",
        # The pack activation readings (ruling Q-A) ride every verification line;
        # the healthy default is no pack selected.
        "packSelected": "OFF",
        "packState": "OFF",
        "packActivations": "0",
        "packCompileFailures": "0",
        "packFrameFailures": "0",
        "packRetries": "0",
        "packFailedTerminal": "0",
        "packFrames": "0",
        "finalSkipped": "0",
        "presentPack": "0",
        "presentNormal": "0",
    }
    parts.update(overrides)
    body = " ".join(f"{name}={value}" for name, value in parts.items())
    return f"[Celtium] CELTIUM_VERIFY via=shutdown celtium/device[passes=3] {body}"


CLEAN_LOG = "\n".join([
    verify_line(),
    "[Celtium] CELTIUM_PRESENT hookCalls=300 attempts=300 presented=299 failures=0 "
    "drainFailures=0 drainUnfinished=0 skips=1",
    "[Celtium] CELTIUM_NATIVE_PASS via=shutdown registered=4 compiled=4 compileRefusals=0 "
    "executed=120 execRefusals=0 lastFailure=[none]",
    "[Celtium] CELTIUM_BATCH_ROUTE captured=50 arrayCaptured=50 fallback=0 droppedDraws=0 "
    "discardedSegments=0 batcherDropped=0",
])


class LossCounterGateTest(unittest.TestCase):
    def test_clean_log_passes(self):
        problems, breakdown = loss_counter_gate.check(CLEAN_LOG)
        self.assertEqual([], problems)
        self.assertEqual(0, breakdown["lossAggregateTotal"])
        self.assertFalse(breakdown["gpuStalled"])
        self.assertEqual(1, breakdown["presentSkips"])

    def test_nonzero_aggregate_fails(self):
        log = verify_line(lossAggregate="[postAcceptDroppedGroups=2,orderingFlushFailures=0,"
                                        "orderingFlushDroppedBatches=0,stalledGeometryDrops=0,"
                                        "stalledGeometryDroppedBatches=0,"
                                        "unflushedTargetGroupsDropped=0,windowFlushFailures=0,"
                                        "staleGroupRefusals=0,total=2]")
        problems, breakdown = loss_counter_gate.check(log)
        self.assertEqual(2, breakdown["lossAggregateTotal"])
        self.assertTrue(any("loss aggregate is nonzero" in p for p in problems))

    def test_gpu_stalled_fails(self):
        problems, _ = loss_counter_gate.check(verify_line(gpuStalled="true"))
        self.assertTrue(any("gpuStalled=true" in p for p in problems))

    def test_swap_point_exceptions_fail(self):
        problems, _ = loss_counter_gate.check(verify_line(swapPointExceptions="3"))
        self.assertTrue(any("swapPointExceptions=3" in p for p in problems))

    def test_present_failures_fail_but_skips_do_not(self):
        log = "\n".join([
            verify_line(),
            "[Celtium] CELTIUM_PRESENT hookCalls=300 attempts=300 presented=290 failures=2 "
            "drainFailures=1 drainUnfinished=0 skips=9",
        ])
        problems, breakdown = loss_counter_gate.check(log)
        self.assertTrue(any("present failures" in p for p in problems))
        self.assertTrue(any("present drain failures" in p for p in problems))
        self.assertFalse(any("skips" in p for p in problems))
        self.assertEqual(9, breakdown["presentSkips"])

    def test_native_pass_refusals_fail(self):
        log = "\n".join([
            verify_line(),
            "[Celtium] CELTIUM_NATIVE_PASS via=shutdown registered=4 compiled=3 "
            "compileRefusals=1 executed=90 execRefusals=2 lastFailure=[bloom: state]",
        ])
        problems, _ = loss_counter_gate.check(log)
        self.assertTrue(any("compileRefusals=1" in p for p in problems))
        self.assertTrue(any("execRefusals=2" in p for p in problems))

    def test_batch_route_losses_fail(self):
        log = "\n".join([
            verify_line(),
            "[Celtium] CELTIUM_BATCH_ROUTE captured=50 arrayCaptured=48 fallback=2 "
            "droppedDraws=5 discardedSegments=1 batcherDropped=0",
        ])
        problems, breakdown = loss_counter_gate.check(log)
        self.assertTrue(any("droppedDraws=5" in p for p in problems))
        self.assertTrue(any("discardedSegments=1" in p for p in problems))
        self.assertEqual(5, breakdown["batchDroppedDraws"])

    def test_batch_keys_on_the_verify_line_fail(self):
        line = verify_line() + " batchDroppedDraws=4 batchDiscardedSegments=0"
        problems, _ = loss_counter_gate.check(line)
        self.assertTrue(any("batchDroppedDraws=4" in p for p in problems))

    def test_missing_verify_line_is_unproven(self):
        problems, breakdown = loss_counter_gate.check("some other log\n")
        self.assertTrue(any("unproven" in p for p in problems))
        self.assertFalse(breakdown["verifyLine"])

    def test_verify_line_without_aggregate_is_unproven(self):
        problems, _ = loss_counter_gate.check(
            "[Celtium] CELTIUM_VERIFY via=shutdown celtium/device[passes=3] gpuStalled=false")
        self.assertTrue(any("no lossAggregate" in p for p in problems))

    def test_suppressed_verify_tag_is_unproven(self):
        log = verify_line(logLimitSuppressed="17",
                          logLimitSuppressedByTag="[CELTIUM_VERIFY=9,CELTIUM_PRESENT=8]")
        problems, breakdown = loss_counter_gate.check(log)
        self.assertTrue(breakdown["verifySuppressed"])
        self.assertTrue(any("unproven" in p for p in problems))

    def test_log_limit_line_naming_verify_is_unproven(self):
        log = "\n".join([
            verify_line(),
            "[Celtium] CELTIUM_LOG_LIMIT suppressed 25 lines in 2 tags after 16 each "
            "(-Dceltium.debug.periodicLogs=true prints all): CELTIUM_VERIFY=20 CELTIUM_FONT=5",
        ])
        problems, breakdown = loss_counter_gate.check(log)
        self.assertTrue(breakdown["verifySuppressed"])
        self.assertEqual(25, breakdown["logLimitSuppressed"])
        self.assertTrue(any("unproven" in p for p in problems))

    def test_last_verify_line_wins(self):
        log = "\n".join([
            verify_line(gpuStalled="true"),
            verify_line(),
        ])
        problems, _ = loss_counter_gate.check(log)
        self.assertEqual([], problems)


# The follow-up wiring (landing checklist section 5): the loss keys the other drawpath
# bundles put on the verification line. FOLLOWUP_ZERO is the healthy shape of every one of
# them; each case below flips exactly one and expects the gate to name it.
FOLLOWUP_ZERO = (
    "postChainCreationFailures=0 "
    "postChainUnsupportedRefusals=0 chainInputFlushFailures=0 framebufferHintFailures=0 "
    "nativeCompositeRefusals=0 modRefusals=0 "
    "modRefusalsByReason[compile_failed=0 unsupported_stage=0 no_frame=0 target_incompatible=0 "
    "feedback=0 sampler_unbound=0 descriptor_exhausted=0 pipeline_failed=0] "
    "nativePassExecRefusals=0 nativePassCompileRefusals=0 "
    "stageGate[terrainPipelines=on failures=0 trips=0] "
    "celtium/offerDeaths[swallowed=0 noData=0 noAddress=0] "
    "celtium/nativeDrawSkips[stalled=0 refused=0] "
    "celtium/noCameraSkips[flagTrue=0 worldSkips=0 maxConsecutiveWorldSkips=0 hudSkips=0] "
    "modelRunDropped=0 modelInstancesFailed=0 modelMissingMeshes=0 "
    "fontRetainedRuns=0 fontRetainedQuads=0 fontRetainedDroppedRuns=0 "
    "fontRetainedDroppedQuads=0 fontRetainedBoundaryDroppedRuns=0 "
    "fontRetainedBoundaryDroppedQuads=0 fontRetainedReofferedRuns=0 "
    "fontRetainedReofferedQuads=0 legacyFontWindowSuppressed=0 "
    "packTerrainRefused=0 packTerrainSkippedRegions=0 offTargetRedirects=0 "
    "totalPostAcceptDrops=0"
)


def followup_line(**flips):
    line = verify_line() + " " + FOLLOWUP_ZERO
    for token, replacement in flips.items():
        assert token in line, token
        line = line.replace(token, replacement)
    return line


class FollowupWiringTest(unittest.TestCase):
    def test_followup_keys_all_zero_passes(self):
        problems, breakdown = loss_counter_gate.check(followup_line())
        self.assertEqual([], problems)
        self.assertEqual(0, breakdown["postChainCreationFailures"])
        self.assertEqual(0, breakdown["stageGateSum"])
        self.assertEqual(0, breakdown["celtium/offerDeathsSum"])
        self.assertEqual(0, breakdown["totalPostAcceptDrops"])

    def test_followup_scalar_losses_fail(self):
        cases = {
            "postChainCreationFailures=0": "postChainCreationFailures=1",
            "postChainUnsupportedRefusals=0": "postChainUnsupportedRefusals=1",
            "chainInputFlushFailures=0": "chainInputFlushFailures=3",
            "framebufferHintFailures=0": "framebufferHintFailures=1",
            "nativeCompositeRefusals=0": "nativeCompositeRefusals=1",
            "modRefusals=0": "modRefusals=4",
            "nativePassExecRefusals=0": "nativePassExecRefusals=1",
            "nativePassCompileRefusals=0": "nativePassCompileRefusals=2",
            "modelRunDropped=0": "modelRunDropped=1",
            "modelInstancesFailed=0": "modelInstancesFailed=2",
            "modelMissingMeshes=0": "modelMissingMeshes=1",
            "fontRetainedDroppedRuns=0": "fontRetainedDroppedRuns=1",
            "fontRetainedDroppedQuads=0": "fontRetainedDroppedQuads=5",
            "fontRetainedBoundaryDroppedRuns=0": "fontRetainedBoundaryDroppedRuns=1",
            "fontRetainedBoundaryDroppedQuads=0": "fontRetainedBoundaryDroppedQuads=2",
            "packTerrainRefused=0": "packTerrainRefused=7",
            "packTerrainSkippedRegions=0": "packTerrainSkippedRegions=3",
            "offTargetRedirects=0": "offTargetRedirects=1",
            "totalPostAcceptDrops=0": "totalPostAcceptDrops=6",
        }
        for token, replacement in cases.items():
            with self.subTest(replacement=replacement):
                problems, _ = loss_counter_gate.check(followup_line(**{token: replacement}))
                key = replacement.split("=")[0]
                self.assertTrue(any(key in p for p in problems),
                                f"{replacement} produced no problem: {problems}")

    def test_each_lane3_refusal_is_parsed_even_without_a_nonzero_total(self):
        keys = ("compile_failed", "unsupported_stage", "no_frame", "target_incompatible",
                "feedback", "sampler_unbound", "descriptor_exhausted", "pipeline_failed")
        for key in keys:
            with self.subTest(reason=key):
                healthy = f"{key}=0"
                problems, _ = loss_counter_gate.check(followup_line(**{healthy: f"{key}=1"}))
                self.assertTrue(any("modRefusalsByReason" in problem for problem in problems), problems)

    def test_followup_bracket_losses_fail(self):
        cases = {
            "stageGate[terrainPipelines=on failures=0 trips=0":
                "stageGate[terrainPipelines=on failures=1 trips=0",
            "celtium/offerDeaths[swallowed=0":
                "celtium/offerDeaths[swallowed=2",
            "celtium/nativeDrawSkips[stalled=0 refused=0":
                "celtium/nativeDrawSkips[stalled=0 refused=1",
            "celtium/noCameraSkips[flagTrue=0 worldSkips=0":
                "celtium/noCameraSkips[flagTrue=0 worldSkips=4",
        }
        for token, replacement in cases.items():
            with self.subTest(replacement=replacement):
                problems, _ = loss_counter_gate.check(followup_line(**{token: replacement}))
                self.assertTrue(any("bracket sums" in p for p in problems),
                                f"{replacement} produced no bracket problem: {problems}")

    def test_followup_census_keys_are_report_only(self):
        line = followup_line(**{
            "fontRetainedRuns=0": "fontRetainedRuns=12",
            "fontRetainedQuads=0": "fontRetainedQuads=340",
            "fontRetainedReofferedRuns=0": "fontRetainedReofferedRuns=3",
            "fontRetainedReofferedQuads=0": "fontRetainedReofferedQuads=30",
            "legacyFontWindowSuppressed=0": "legacyFontWindowSuppressed=8",
        })
        problems, breakdown = loss_counter_gate.check(line)
        self.assertEqual([], problems)
        self.assertEqual(12, breakdown["fontRetainedRuns"])
        self.assertEqual(340, breakdown["fontRetainedQuads"])
        self.assertEqual(8, breakdown["legacyFontWindowSuppressed"])


def pack_line(**overrides):
    """A verification line whose selected pack is healthy, with one knob flipped."""
    parts = {
        "packSelected": "BSL_v10.1.8",
        "packState": "ACTIVE",
        "packActivations": "1",
        "packCompileFailures": "0",
        "packFrameFailures": "0",
        "packRetries": "0",
        "packFailedTerminal": "0",
        "packFrames": "300",
        "finalSkipped": "0",
        "presentPack": "299",
        "presentNormal": "1",
        # The Q-B promotion readings ride the same line: a healthy selected pack
        # has promoted its presented frames and cleared nothing after a final.
        "packTemplateFrames": "299",
        "packPostFinalClears": "0",
    }
    parts.update(overrides)
    return verify_line(**parts)


class PackActivationGateTest(unittest.TestCase):
    def test_selected_active_pack_with_presents_passes(self):
        problems, breakdown = loss_counter_gate.check(pack_line())
        self.assertEqual([], problems)
        self.assertEqual("BSL_v10.1.8", breakdown["packSelected"])
        self.assertEqual("ACTIVE", breakdown["packState"])
        self.assertEqual(299, breakdown["presentPack"])

    def test_selected_pack_not_active_fails(self):
        for state in ("BACKOFF", "FAILED", "COMPILE_FAILED", "OFF"):
            with self.subTest(state=state):
                problems, _ = loss_counter_gate.check(pack_line(packState=state))
                self.assertTrue(any("packState=" in p for p in problems), problems)

    def test_selected_pack_failures_fail_even_when_recovered(self):
        cases = {
            "packFrameFailures": "1",
            "packCompileFailures": "1",
            "packFailedTerminal": "1",
        }
        for key, value in cases.items():
            with self.subTest(key=key):
                problems, _ = loss_counter_gate.check(pack_line(**{key: value}))
                self.assertTrue(any(f"{key}={value}" in p for p in problems), problems)

    def test_selected_pack_that_never_presented_fails(self):
        problems, _ = loss_counter_gate.check(pack_line(presentPack="0"))
        self.assertTrue(any("presentPack=0" in p for p in problems))

    def test_selected_pack_with_missing_readings_is_unproven(self):
        line = verify_line()
        for token in ("packState=OFF", "packFrameFailures=0", "presentPack=0"):
            line = line.replace(token, "")
        line = line.replace("packSelected=OFF", "packSelected=BSL_v10.1.8")
        problems, _ = loss_counter_gate.check(line)
        self.assertTrue(any("unproven" in p for p in problems), problems)

    def test_line_without_pack_readings_is_unproven(self):
        line = verify_line()
        for token in ("packSelected=OFF ", "packState=OFF ", "packActivations=0 ",
                      "packCompileFailures=0 ", "packFrameFailures=0 ", "packRetries=0 ",
                      "packFailedTerminal=0 ", "packFrames=0 ", "finalSkipped=0 ",
                      "presentPack=0 ", "presentNormal=0"):
            line = line.replace(token, "")
        problems, breakdown = loss_counter_gate.check(line)
        self.assertTrue(any("packSelected" in p and "unproven" in p for p in problems),
                        problems)
        self.assertIsNone(breakdown["packSelected"])


class PackWindowGateTest(unittest.TestCase):
    """Q-B (pack window promotion): the packSelected rule and the post-final clear."""

    def test_pack_off_with_zero_promotions_passes(self):
        problems, breakdown = loss_counter_gate.check(
            verify_line(packSelected="OFF", packTemplateFrames="0"))
        self.assertEqual([], problems)
        self.assertEqual("OFF", breakdown["packSelected"])

    def test_selected_pack_with_promotions_passes_and_reports_the_census(self):
        problems, breakdown = loss_counter_gate.check(verify_line(
            packSelected="BSL_v10.1.8", packState="ACTIVE", packActivations="1",
            presentPack="280",
            packTemplateFrames="280",
            packWindowSuppressed="[clear=12,terrain=560,lane2=9031]",
            packWindowLane3Overlays="44", packPromotionMismatch="0",
            packPostFinalClears="0"))
        self.assertEqual([], problems)
        self.assertEqual(280, breakdown["packTemplateFrames"])
        self.assertEqual(12 + 560 + 9031, breakdown["packWindowSuppressedSum"])
        self.assertEqual(44, breakdown["packWindowLane3Overlays"])

    def test_selected_pack_without_promotions_fails(self):
        problems, _ = loss_counter_gate.check(
            verify_line(packSelected="BSL_v10.1.8", packTemplateFrames="0"))
        self.assertTrue(any("packTemplateFrames=0" in p for p in problems), problems)

    def test_selected_pack_without_the_promotion_count_is_unproven(self):
        problems, _ = loss_counter_gate.check(verify_line(packSelected="BSL_v10.1.8"))
        self.assertTrue(any("unproven" in p and "packTemplateFrames" in p
                            for p in problems), problems)

    def test_no_pack_selected_key_skips_the_rule(self):
        # A jar predating Q-A carries no packSelected: the Q-B promotion rule
        # cannot be evaluated and must not judge the run - no problem may name
        # packTemplateFrames. Q-A's own reading of the same absence is unproven,
        # never a pass; that is the only pack problem such a line may produce.
        line = verify_line(packTemplateFrames="0").replace("packSelected=OFF ", "")
        self.assertNotIn("packSelected", line)
        problems, breakdown = loss_counter_gate.check(line)
        self.assertFalse(any("packTemplateFrames" in p for p in problems), problems)
        self.assertTrue(any("packSelected" in p and "unproven" in p for p in problems),
                        problems)
        self.assertIsNone(breakdown["packSelected"])

    def test_post_final_clears_fail(self):
        problems, _ = loss_counter_gate.check(verify_line(
            packSelected="BSL_v10.1.8", packTemplateFrames="280",
            packPostFinalClears="2"))
        self.assertTrue(any("packPostFinalClears=2" in p for p in problems), problems)


if __name__ == "__main__":
    unittest.main()
