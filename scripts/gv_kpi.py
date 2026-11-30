#!/usr/bin/env python3
"""Paired warm-window renderer measurements with explicit, hash-pinned inputs.

Uses gv_leg's checked native/GL-reference paths. A timing ratio is not visual acceptance,
a statistical significance test, or proof that a tick-numbered window is idle/fully loaded.
"""
from __future__ import annotations

import hashlib
import json
import math
import os
import shutil
import time
from pathlib import Path
import re
import statistics
import sys

import gv_leg


class KpiError(ValueError):
    pass


def object_at(path: Path) -> dict:
    value = json.loads(path.read_text())
    if not isinstance(value, dict):
        raise KpiError(f"not a JSON object: {path}")
    return value


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def stage_inputs(jars: Path, role: str) -> tuple[Path, Path, dict]:
    """Resolves one staged renderer/fixture pair and checks it against that stage's own build provenance."""
    renderer = gv_leg.one_jar(jars, "facet-forge-mc1.12.2-*.jar")
    fixture = gv_leg.one_jar(jars, "facet-validation-client-*.jar")
    provenance_path = jars / "build-provenance.json"
    provenance = object_at(provenance_path)
    if provenance.get("buildExitCode") != 0 or not re.fullmatch(r"[0-9a-f]{40}", str(provenance.get("head", ""))):
        raise KpiError("stage needs successful build provenance with its source revision")
    checked = {}
    for name, path in (("renderer", renderer), ("fixture", fixture)):
        sha = digest(path)
        if provenance.get("artifacts", {}).get(path.name, {}).get("sha256") != sha:
            raise KpiError(f"{role} {name} does not match the stage's build provenance")
        checked[name] = {"source": str(path.resolve()), "sha256": sha}
    return renderer, fixture, checked


def inputs(jars: Path, reference: Path | None, control: Path | None = None) -> dict:
    """No default historical stage, and no inference that the current git HEAD produced an arbitrary jar."""
    renderer, fixture, checked = stage_inputs(jars, "stage")
    pinned = dict(checked)
    if reference is not None:
        pinned["reference"] = {"source": str(reference.resolve()), "sha256": digest(reference)}
    else:
        pinned["reference"] = None
    provenance_path = jars / "build-provenance.json"
    provenance = object_at(provenance_path)
    pinned["buildProvenance"] = {"source": str(provenance_path.resolve()), "sha256": digest(provenance_path),
                                 "gitHead": provenance["head"], "dirtyFiles": provenance.get("dirtyFiles", [])}
    if control is not None:
        controlRenderer, controlFixture, controlChecked = stage_inputs(control, "control stage")
        # A rebuilt fixture jar never has the same bytes as the candidate's, so identity cannot be required - but the
        # comparison only holds if both fixtures report the same window, and that is checked when each report is read
        # (warmFromTick/warmToTick/sample count/completion). The difference is recorded rather than waved through.
        if controlFixture.name != fixture.name:
            raise KpiError("the control stage's fixture file name differs from the candidate's")
        pinned["control"] = controlChecked["renderer"]
        pinned["controlFixture"] = controlChecked["fixture"]
        pinned["controlFixtureDiffers"] = controlChecked["fixture"]["sha256"] != checked["fixture"]["sha256"]
    return pinned


def finite_time(report: dict, key: str) -> float:
    value = report.get(key)
    if type(value) not in (float, int) or not math.isfinite(value) or value < 0.05:
        raise KpiError(f"missing/invalid {key}: {value!r}")
    return float(value)


def warm_metric(report: dict, process: dict, result: dict, manifest: dict, pinned: dict, reference: bool,
                renderer_key: str = None) -> dict:
    if result.get("accepted") is not True or result.get("exitCode") != 0:
        raise KpiError(f"leg was not accepted: {result.get('problems')}")
    if (type(process.get("exitCode")) is not int or process["exitCode"] != 0
            or process.get("fixtureStatus") != "PASSED" or report.get("status") != "PASSED"
            or process.get("gpuRequirementMet") is not True):
        raise KpiError("missing/failed process, fixture, or actual GPU evidence")
    expected_renderer = pinned[renderer_key if renderer_key else ("reference" if reference else "renderer")]
    expected_fixture = pinned["controlFixture"] if renderer_key == "control" else pinned["fixture"]
    for role, expected in (("renderer", expected_renderer), ("fixture", expected_fixture)):
        if manifest.get("artifacts", {}).get(role, {}).get("sha256") != expected["sha256"]:
            raise KpiError(f"measured {role} differs from the pinned input")
    if report.get("frameIntervalWarmFromTick") != 400 or report.get("frameIntervalWarmToTick") != 600:
        raise KpiError("warm window identity is missing or differs from worldTicks [400,600)")
    if type(report.get("worldTicksAtEnd")) is not int or report["worldTicksAtEnd"] < 600:
        raise KpiError("fixture did not complete the warm window (increasing duration alone does not hold it open)")
    count = report.get("frameIntervalWarmSampleCount")
    if type(count) is not int or count < 50:
        raise KpiError(f"warm window has too few samples: {count!r}")
    p50 = finite_time(report, "frameIntervalWarmP50Ms")
    p95 = finite_time(report, "frameIntervalWarmP95Ms")
    if p95 < p50:
        raise KpiError("warm p95 is below p50")
    p99 = finite_time(report, "frameIntervalWarmP99Ms")
    if p99 < p95:
        raise KpiError("warm p99 is below p95")
    # The warm window's frames split by whether a client tick ran since the previous frame. The all-frames p99 is a
    # tick frame (200 of ~4 200), so a p99 ratio of ~1.0 is a statement about the tick frames' upper quartile, not
    # about the renderer's tail - and the two arms' tick frames are the same game code. Carried in the artifact so
    # the p99 can be read as what it is; absent fields stay absent rather than being invented.
    split = {}
    for name, key in (
            ("tickFrames", "frameIntervalWarmTickFrames"),
            ("tickP50Ms", "frameIntervalWarmTickFrameP50Ms"),
            ("tickP90Ms", "frameIntervalWarmTickFrameP90Ms"),
            ("tickP95Ms", "frameIntervalWarmTickFrameP95Ms"),
            ("tickP99Ms", "frameIntervalWarmTickFrameP99Ms"),
            ("plainFrames", "frameIntervalWarmPlainFrames"),
            ("plainP50Ms", "frameIntervalWarmPlainFrameP50Ms"),
            ("plainP95Ms", "frameIntervalWarmPlainFrameP95Ms"),
            ("plainP99Ms", "frameIntervalWarmPlainFrameP99Ms")):
        value = report.get(key)
        if isinstance(value, (int, float)) and not isinstance(value, bool):
            split[name] = value
    return {"p50Ms": p50, "p95Ms": p95, "p99Ms": p99, "samples": count, "worldTicksAtEnd": report["worldTicksAtEnd"],
            "frameSplit": split,
            "rendererSha256": manifest["artifacts"]["renderer"]["sha256"],
            "fixtureSha256": manifest["artifacts"]["fixture"]["sha256"],
            "device": process.get("glRendererPreflight") if reference else process.get("nativeDeviceName"),
            "jvmArgs": manifest.get("jvmArgs"), "source": manifest.get("git"),
            "conditions": {key: report.get(key) for key in (
                "sceneCalibrationKey", "saveSlot", "renderDistanceUsed", "cameraRequested", "captureWidth",
                "captureHeight", "renderCloudsAtCapture", "pinnedWorldTime", "framerateLimitSetting", "vsyncEnabled")}}


def same_conditions(pair: dict) -> None:
    left, right = pair["facet"]["conditions"], pair["celeritas"]["conditions"]
    if any(value is None for value in left.values()) or left != right:
        raise KpiError("the arms have missing/different scene, camera, resolution, distance, clouds, time or pacing settings")


def name_samples(pair: dict, name: str) -> int:
    return pair[name]["samples"]


def summarize(pairs: list[dict], arm_only: list[str]) -> dict:
    # A repetition whose same-family arms produced very different frame counts did not run on one machine. It is
    # dropped from the statistics rather than merely flagged: a median that includes it is a number about the machine.
    def starved(pair: dict) -> bool:
        same_family = [pair[name]["samples"] for name in ("facet", "control") if name in pair]
        return len(same_family) == 2 and max(same_family) > 1.5 * min(same_family)

    disturbed = [p.get("repetition", index + 1) for index, p in enumerate(pairs) if starved(p)]
    clean = [p for p in pairs if not starved(p)]
    reference_pairs = [p for p in clean if "celeritas" in p]
    ratios = [p["facet"]["p50Ms"] / p["celeritas"]["p50Ms"] for p in reference_pairs]
    ratio = statistics.median(ratios) if ratios else None
    control_ratios = [p["facet"]["p50Ms"] / p["control"]["p50Ms"] for p in clean if "control" in p]
    # A single pair, asymmetrical flags, or a frame limiter cannot establish the product's performance KPI.
    paced = any(p[name]["conditions"].get("vsyncEnabled") is not False
                or p[name]["conditions"].get("framerateLimitSetting") != 260
                for p in pairs for name in ("facet", "celeritas") if name in p)
    verdict = ("NO_SPEED_VERDICT" if len(clean) < 3 or arm_only or paced or disturbed or not ratios
               else ("NOT_SLOWER" if ratio <= 1 else "SLOWER"))
    summary = {"metric": "frameIntervalWarmP50Ms", "windowWorldTicks": [400, 600], "pairs": pairs,
            "pairRatios": ratios, "medianPairRatio": ratio, "verdict": verdict,
            "scope": "fixture frame intervals; startup/build reported separately; includes simulation, GUI and limiter; "
                     "no automatic noise margin or significance claim"}
    # goal.md's performance condition, stated as data: every percentile below Celeritas in every clean pair, with the
    # medians below 1. It is reported beside the p50 verdict rather than folded into it, so the older verdict keeps
    # its meaning; a run that has no verdict cannot meet it.
    metric_ratios = {}
    for key in ("p50Ms", "p95Ms", "p99Ms"):
        values = [p["facet"][key] / p["celeritas"][key] for p in reference_pairs
                  if key in p["facet"] and key in p["celeritas"]]
        metric_ratios[key] = {"pairs": values, "median": statistics.median(values) if values else None}
    every_pair_faster = all(m["pairs"] and len(m["pairs"]) == len(reference_pairs) and max(m["pairs"]) < 1
                            for m in metric_ratios.values())
    summary["metricRatios"] = metric_ratios
    # The same ratios inside the two frame populations. A p99 that is at parity while the plain frames are 10 % ahead
    # is not a renderer that is slower at the tail - it is the tick frames' upper quartile, and the tick frames carry
    # the game's own client tick in both arms. Reported beside the all-frames ratios so the two cannot be confused.
    split_ratios = {}
    for key in ("tickP50Ms", "tickP90Ms", "tickP95Ms", "tickP99Ms",
                "plainP50Ms", "plainP95Ms", "plainP99Ms"):
        values = [p["facet"]["frameSplit"][key] / p["celeritas"]["frameSplit"][key]
                  for p in reference_pairs
                  if key in p["facet"].get("frameSplit", {}) and key in p["celeritas"].get("frameSplit", {})
                  and p["celeritas"]["frameSplit"][key]]
        if values:
            split_ratios[key] = {"pairs": values, "median": statistics.median(values)}
    if split_ratios:
        summary["frameSplitRatios"] = split_ratios
    summary["goalCondition"] = ("MET" if verdict != "NO_SPEED_VERDICT" and len(reference_pairs) >= 3
                                and every_pair_faster else "NOT_MET")
    summary["disturbedRepetitions"] = disturbed
    if disturbed:
        summary["scope"] += ("; repetitions " + str(disturbed) + " produced fewer than two thirds of their peers' "
                             "frames, so the arms did not run on the same machine - no verdict from them")
    if control_ratios:
        # Candidate against a control renderer measured in the same window: the same jar family, same arm, same legs -
        # so a machine that drifts between legs moves both and the ratio survives it. This is the number that can rank
        # two builds; the reference ratio answers a different question (how far from Celeritas are we).
        summary["controlRatios"] = control_ratios
        summary["medianControlRatio"] = statistics.median(control_ratios)
        summary["controlScope"] = ("candidate against the control build, interleaved in the same repetitions; "
                                  "cancels between-leg machine drift, does not compare against the reference")
    return summary


def cpu_snapshot() -> dict:
    """Machine-wide busy CPU seconds and this process's own and waited children's CPU seconds, at one instant."""
    with open("/proc/stat", encoding="ascii") as stat:
        fields = [int(value) for value in stat.readline().split()[1:]]
    # user nice system idle iowait irq softirq steal: everything but idle and iowait is busy.
    busy = sum(fields[:3]) + sum(fields[5:8])
    times = os.times()
    return {"busy": busy / os.sysconf("SC_CLK_TCK"), "own": times.user + times.system,
            "children": times.children_user + times.children_system, "wall": time.monotonic()}


PACK_COPY_DIRS = ("mods", "cache", "vintagefix", "saves", "resourcepacks")


def free_pack_copy(game: Path) -> None:
    """Drop a finished leg's copied pack once its report is read: ~0.9 GB a leg, and a 10-leg A/B pair filled the disk
    mid-run (l9bbatch, [Errno 28]). Logs, screenshots and the reports stay. FACET_KPI_KEEP_PACK=1 keeps it."""
    if os.environ.get("FACET_KPI_KEEP_PACK") == "1":
        return
    for name in PACK_COPY_DIRS:
        shutil.rmtree(game / name, ignore_errors=True)


def busy_cores(seconds: float) -> float:
    """The cores busy machine-wide over a sample of the given length."""
    start = cpu_snapshot()
    time.sleep(seconds)
    end = cpu_snapshot()
    return max(0.0, end["busy"] - start["busy"]) / max(end["wall"] - start["wall"], 1e-9)


def external_cores(start: dict, end: dict) -> float:
    """Average cores busy outside this run - the machine's busy time minus this process and the legs it waited for."""
    wall = end["wall"] - start["wall"]
    if wall <= 0:
        return 0.0
    ours = (end["own"] - start["own"]) + (end["children"] - start["children"])
    return max(0.0, (end["busy"] - start["busy"]) - ours) / wall


def main(argv: list[str]) -> int:
    if not argv:
        raise KpiError("usage: gv-kpi.sh TAG [SECONDS=240] [shared flags...] [-- facet-only flags...]")
    tag = argv[0]
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,39}", tag):
        raise KpiError("TAG must be 1-40 ASCII letters/digits/_/-, starting with a letter or digit")
    tail = argv[1:]
    duration = int(tail.pop(0)) if tail and tail[0].isdigit() else 240
    split = tail.index("--") if "--" in tail else len(tail)
    shared, arm_only = tail[:split], tail[split + 1:]
    reps = int(os.environ.get("FACET_KPI_REPS", "3"))
    if not 1 <= reps <= 20 or duration <= 0:
        raise KpiError("positive duration and 1..20 repetitions required")
    if not os.environ.get("FACET_KPI_JARS"):
        raise KpiError("set FACET_KPI_JARS to an explicit build stage")
    if not os.environ.get("FACET_KPI_REFERENCE") and not os.environ.get("FACET_KPI_SKIP_REFERENCE") == "1":
        raise KpiError("set FACET_KPI_REFERENCE to the reference jar, or FACET_KPI_SKIP_REFERENCE=1 with a control")
    # Optional third stage: a fixed build measured in the same repetitions as the candidate. Its ratio to the
    # candidate is same-arm and same-window, so machine drift between legs moves both legs and cancels - which the
    # reference ratio cannot do, because the reference is a different renderer with a different cost profile.
    control = Path(os.environ["FACET_KPI_CONTROL_JARS"]).resolve() if os.environ.get("FACET_KPI_CONTROL_JARS") else None
    # The reference arm answers "how far from Celeritas are we"; the control arm answers "is this build faster than
    # that build". Ranking a change only needs the second, and dropping the reference arm cuts a run from nine legs to
    # six - which matters when the machine is loaded and every leg is a chance to be starved.
    skip_reference = os.environ.get("FACET_KPI_SKIP_REFERENCE") == "1"
    if skip_reference and control is None:
        raise KpiError("FACET_KPI_SKIP_REFERENCE needs FACET_KPI_CONTROL_JARS: without either arm there is nothing "
                       "to compare")
    root = Path(__file__).resolve().parent.parent
    os.chdir(root)
    jars = Path(os.environ["FACET_KPI_JARS"]).resolve()
    reference = Path(os.environ["FACET_KPI_REFERENCE"]).resolve() if os.environ.get("FACET_KPI_REFERENCE") else None
    pinned = inputs(jars, None if skip_reference else reference, control)
    load_limit = float(os.environ.get("FACET_KPI_LOAD_LIMIT", "2"))
    external_limit = float(os.environ.get("FACET_KPI_EXTERNAL_LIMIT", "0.5"))
    # The starting guard measures the CPU actually busy over a short sample rather than the one-minute load average:
    # that average still carries the previous run's game for minutes, so a KPI started right after another one was
    # refused on a machine doing nothing (Intel after AMD: 2.08 > 2.0).
    load = busy_cores(10.0)
    start_load_average = os.getloadavg()[0]
    if os.environ.get("FACET_KPI_FORCE") != "1" and load > load_limit:
        raise KpiError(f"loaded machine ({load:.2f} busy cores > {load_limit}); wait, lower the limit only to record "
                       "it, or explicitly choose FACET_KPI_FORCE=1")
    scene, gpu = os.environ.get("FACET_KPI_SCENE", "world"), os.environ.get("FACET_KPI_GPU", "amd")
    common = ["-Dfacet.vulkan.validation=false", "-Dfacet.vulkan.presentReadback=false",
              "-Dfacet.vulkan.presentedDumpEvery=0"]
    # These come LAST: no scene option may accidentally restore the fixture's usual ~200-tick early finish.
    window = ["-Dfacet.validation.warmFromTick=400", "-Dfacet.validation.warmToTick=600",
              "-Dfacet.validation.holdUntilTick=620"]
    old_reference = os.environ.get("FACET_LEG_REFERENCE_RENDERER")
    plans = []
    try:
        for rep in range(1, reps + 1):
            pair = {}
            arms = ["facet"] + ([] if skip_reference else ["celeritas"]) + (["control"] if control is not None else [])
            for name in arms:
                if name == "celeritas":
                    os.environ["FACET_LEG_REFERENCE_RENDERER"] = str(reference)
                else:
                    os.environ.pop("FACET_LEG_REFERENCE_RENDERER", None)
                stage = control if name == "control" else jars
                pair[name] = gv_leg.make_plan(f"{tag}-{name}-r{rep}", stage, scene, gpu, duration,
                                             common + shared + (arm_only if name == "facet" else []) + window, root=root)
            plans.append(pair)
    finally:
        if old_reference is None: os.environ.pop("FACET_LEG_REFERENCE_RENDERER", None)
        else: os.environ["FACET_LEG_REFERENCE_RENDERER"] = old_reference
    evidence = root / ".gv-verify" / f"{tag}-kpi-input.json"
    with evidence.open("x") as out:
        json.dump({"inputs": pinned, "gpu": gpu, "mode": scene, "reps": reps, "duration": duration,
                   "sharedFlags": shared, "facetOnlyFlags": arm_only, "initialBusyCores": round(load, 3), "initialLoadAverage": start_load_average,
                   "loadLimit": load_limit, "loadGuardBypassed": os.environ.get("FACET_KPI_FORCE") == "1"},
                  out, indent=2)
    pairs = []
    cpu_start = cpu_snapshot()
    for rep, plans_for_pair in enumerate(plans, 1):
        pair = {"repetition": rep}
        # Alternate order to expose order/thermal/JIT drift rather than always giving one renderer the second run.
        order = ["facet"] + ([] if skip_reference else ["celeritas"]) + (["control"] if control is not None else [])
        if rep % 2 == 0:
            order.reverse()
        for name in order:
            plan = plans_for_pair[name]
            result = gv_leg.execute(plan)
            # The leg's own verdict first: a run that never reached the fixture leaves no report to parse, and reading
            # it anyway reported "Expecting value: line 1 column 1" instead of the harness's actual problem (a missing
            # validation-process.json on one control leg). A failed leg names itself now.
            if result.get("accepted") is not True or result.get("exitCode") != 0:
                raise KpiError(f"{plan.leg} was not accepted: {result.get('problems')}")
            report = object_at(plan.paths["game"] / "logs/facet-validation.json")
            process = object_at(plan.paths["game"] / "validation-process.json")
            metric = warm_metric(report, process, result, plan.manifest, pinned, name == "celeritas",
                                 "control" if name == "control" else None)
            metric["leg"] = plan.leg
            pair[name] = metric
            free_pack_copy(plan.paths["game"])
            print(f"{plan.leg}: warm p50={metric['p50Ms']:.3f}ms p95={metric['p95Ms']:.3f}ms p99={metric['p99Ms']:.3f}ms "
                  f"samples={metric['samples']} renderer={metric['rendererSha256']}", flush=True)
        if not arm_only and "celeritas" in pair:
            same_conditions(pair)
        pairs.append(pair)
    summary = summarize(pairs, arm_only)
    external = external_cores(cpu_start, cpu_snapshot())
    summary["environment"] = {"initialBusyCores": round(load, 3), "initialLoadAverage": start_load_average, "finalLoadAverage": os.getloadavg()[0],
                              "loadLimit": load_limit, "cpuCount": os.cpu_count(),
                              "externalCpuCores": round(external, 3), "externalLimit": external_limit,
                              "guardBypassed": os.environ.get("FACET_KPI_FORCE") == "1"}
    if load > load_limit or external > external_limit:
        # Persistent external load (the browser showing this session) is not a renderer property: the paired,
        # order-alternating design cancels it between arms, but the absolute milliseconds keep its floor. The final
        # load average is recorded but not judged: it is read right after the last game exits and is mostly that game.
        summary["scope"] += (f"; measured under external load (busy {load:.2f} cores at start, {external:.2f} outside "
                             f"the legs during the run; limits {load_limit:g}/{external_limit:g}, override recorded): "
                             "ratios only, not absolute frame times")
    if external > external_limit:
        # A run overtaken by something else (this session's own browser is the usual cause - the fbo-cache-c run went
        # 2.69 -> 7.34) compares different machines in its pairs, and a median across them is not a measurement of the
        # build. It is judged by the CPU the legs did not use, not by the load average at the end: that average is read
        # right after the last game exits and is mostly the game's own threads, so every run on a quiet machine
        # tripped it (AMD 1.23 -> 2.49, Intel 0.19 -> 2.33 with nothing else running).
        summary["verdict"] = "NO_SPEED_VERDICT"
        summary["scope"] += (f"; {external:.2f} cores of CPU outside the legs during the run (limit {external_limit:g}): "
                             "the pairs compare different machine states, so no verdict is safe")
    with (root / ".gv-verify" / f"{tag}-kpi-result.json").open("x") as out:
        json.dump({"inputs": pinned, **summary}, out, indent=2)
    if summary.get("medianPairRatio") is not None:
        print(f"median paired ratio={summary['medianPairRatio']:.3f}x verdict={summary['verdict']}")
        print("p50/p95/p99 median ratios=" + "/".join(f"{m['median']:.3f}" if m["median"] is not None else "-"
                                                      for m in summary["metricRatios"].values())
              + f" goalCondition={summary['goalCondition']}")
    else:
        print(f"no reference arm (ranking mode); verdict={summary['verdict']}")
    if "medianControlRatio" in summary:
        print(f"median control ratio={summary['medianControlRatio']:.3f}x "
              f"(candidate vs the control build, interleaved in the same repetitions)")
    return {"NOT_SLOWER": 0, "SLOWER": 1, "NO_SPEED_VERDICT": 2}[summary["verdict"]]


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (KpiError, gv_leg.LegError, OSError, ValueError, TypeError, KeyError) as error:
        print(f"KPI unusable (no speed verdict): {error}", file=sys.stderr)
        sys.exit(2)
