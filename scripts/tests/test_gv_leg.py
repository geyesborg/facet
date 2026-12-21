"""Offline wrapper contracts: only fake subprocesses and temporary files, never a GPU/Java/build."""
import binascii
from contextlib import redirect_stdout
import importlib.util
import io
import json
import os
from pathlib import Path
import signal
import struct
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import gv_leg as runner


# Deliberately independent of the production harness and its dependencies.
FAKE_HARNESS = r'''
import argparse, binascii, hashlib, json, os
from pathlib import Path
import shutil, signal, struct, subprocess, sys, time, zlib
p = argparse.ArgumentParser()
p.add_argument('instance')
p.add_argument('--output', type=Path)
p.add_argument('--game-dir', type=Path)
p.add_argument('--mod', action='append', default=[], type=Path)
p.add_argument('--library', action='append', default=[], type=Path)
p.add_argument('--jvm-arg', action='append', default=[])
p.add_argument('--copy-pack-dir', action='append', default=[])
p.add_argument('--require-gpu')
a, unknown = p.parse_known_args()
game = a.game_dir
game.mkdir()
(game / 'mods').mkdir()
(game / 'test-libraries').mkdir()
(game / 'logs').mkdir()
(game / 'screenshots').mkdir()
scenario = os.environ.get('FAKE_SCENARIO', 'passed')
def digest(path): return hashlib.sha256(path.read_bytes()).hexdigest()
for source in a.mod:
    if scenario == 'missing_renderer' and source.name.startswith('facet-forge-'):
        continue
    shutil.copy2(source, game / 'mods' / source.name)
for source in a.library:
    shutil.copy2(source, game / 'test-libraries' / source.name)
carried = []
for name in a.copy_pack_dir:
    if scenario == 'pack_dirs_ignored':
        continue
    source = Path(a.instance) / 'minecraft' / name
    shutil.copytree(source, game / name)
    carried.append({'name': name, 'copied': True,
        'files': sum(1 for path in (game / name).rglob('*') if path.is_file())})
(game / 'argv.json').write_text(json.dumps({'argv': sys.argv[1:], 'jvmArgs': a.jvm_arg,
    'supplemental': a.copy_pack_dir, 'DRI_PRIME': os.environ.get('DRI_PRIME'),
    'MESA_VK_DEVICE_SELECT': os.environ.get('MESA_VK_DEVICE_SELECT'),
    'PYTHONPATH': os.environ.get('PYTHONPATH')}))
lock = {'sourceInstance': a.instance, 'isolatedGameDirectory': str(game),
    'effectiveConfig': {'runnerJvmArgs': a.jvm_arg, 'jvmArgs': a.jvm_arg},
    'testMods': [{'file': path.name, 'sha256': digest(path)} for path in (game / 'mods').glob('*.jar')],
    'extraTestLibraries': [{'file': path.name, 'sha256': digest(path)} for path in (game / 'test-libraries').glob('*.jar')]}
if carried:
    lock['supplementalPackDirs'] = carried
if scenario == 'wrong_lock_hash': lock['testMods'][0]['sha256'] = '0' * 64
if scenario != 'missing_lock': a.output.write_text(json.dumps(lock))
for role in ('renderer', 'fixture'):
    if scenario == role + '_hash_mismatch':
        pattern = 'facet-forge-*.jar' if role == 'renderer' else 'facet-validation-client-*.jar'
        target = next((game / 'mods').glob(pattern))
        target.write_bytes(target.read_bytes() + b'wrong')
    if scenario == role + '_count_mismatch':
        name = 'facet-forge-mc1.12.2-old.jar' if role == 'renderer' else 'facet-validation-client-old.jar'
        (game / 'mods' / name).write_bytes(b'duplicate')
if scenario in ('hang', 'orphan'):
    child = subprocess.Popen([sys.executable, '-c',
        'import signal,time; signal.signal(signal.SIGINT,signal.SIG_IGN); signal.signal(signal.SIGTERM,signal.SIG_IGN); time.sleep(60)'])
    (game / 'child.pid').write_text(str(child.pid))
    # Child gets time to install its handlers before readiness is published.
    time.sleep(.1)
    (game / 'ready').write_text('ready')
    if scenario == 'hang':
        while True: time.sleep(1)
def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', binascii.crc32(kind + data) & 0xffffffff)
png = (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 2, 2, 8, 6, 0, 0, 0))
       + chunk(b'IDAT', zlib.compress((b'\x00' + b'\xff\x00\x00\xff' * 2) * 2)) + chunk(b'IEND', b''))
if scenario == 'bad_png': png = png[:28]
(game / 'screenshots/picture.png').write_bytes(png)
name = 'Intel(R) UHD Graphics 630 (CFL GT2)' if 'UHD' in a.require_gpu else 'AMD Radeon RX 6400'
if scenario == 'wrong_gpu': name = 'AMD Radeon RX 6400' if 'UHD' in a.require_gpu else 'Intel(R) UHD Graphics 630 (CFL GT2)'
native_uuid = 'a' * 32
reference = scenario.startswith('gl_reference')
native = '[Facet] FACET_NATIVE_DEVICE name="' + name + '" uuid=' + native_uuid + ' matchedOpenGl=false\n'
# A completed native run's console carries the verification line with its loss aggregate; the
# loss-counter gate in postcheck reads it, so the fake harness prints a clean one like a real run.
verify = ('[Facet] FACET_VERIFY via=shutdown facet/device[passes=1] gpuStalled=false '
          'lossAggregate=[postAcceptDroppedGroups=0,orderingFlushFailures=0,orderingFlushDroppedBatches=0,'
          'stalledGeometryDrops=0,stalledGeometryDroppedBatches=0,unflushedTargetGroupsDropped=0,'
          'windowFlushFailures=0,staleGroupRefusals=0,total=0] logLimitSuppressed=0 '
          'packSelected=OFF packState=OFF packActivations=0 packCompileFailures=0 packFrameFailures=0 '
          'packRetries=0 packFailedTerminal=0 packFrames=0 finalSkipped=0 presentPack=0 presentNormal=0\n')
(game / 'validation-console.log').write_text('' if scenario == 'missing_device' or reference else native + verify)
(game / 'logs/latest.log').write_text('')
status = 'UNCALIBRATED_PRESENTED_IMAGE' if scenario.startswith('uncalibrated') else 'PASSED'
fixture = {'status': status, 'presentedImageVerdict': status, 'sceneGateCalibrated': True,
    'sceneGateFloorsEnforced': True, 'sceneCalibrationKeyMatches': True, 'sceneGuiStage': False,
    'pictureEvidenceSource': 'presented-dump', 'pictureFile_world': 'screenshots/picture.png'}
if reference:
    fixture.update(glRenderer=name, pictureEvidenceSource='gl-screenshot')
if scenario == 'missing_gate': fixture.pop('sceneGateFloorsEnforced')
if scenario == 'false_gate': fixture['sceneCalibrationKeyMatches'] = False
if scenario == 'missing_verdict': fixture.pop('presentedImageVerdict')
if scenario == 'escaped_picture': fixture['pictureFile_world'] = '../outside.png'
if scenario != 'missing_fixture':
    (game / 'logs/facet-validation.json').write_text('{' if scenario == 'malformed_fixture' else json.dumps(fixture))
code = 2 if scenario == 'uncalibrated_2' else 0
process = {'exitCode': 0, 'endedBy': 'process-exit', 'validationExitCode': code, 'fixtureStatus': status,
    'fixtureUncalibrated': status == 'UNCALIBRATED_PRESENTED_IMAGE', 'validationClean': True, 'validationMessageCount': 0, 'nativeDeviceName': name,
    'nativeDeviceUuid': native_uuid, 'gpuRequirementMet': True, 'gpuRequirementSource': 'nativeDeviceName',
    'pictureEvidenceSource': 'presented-dump', 'pictureStage': 'world',
    'pictureFile': fixture['pictureFile_world'], 'picturePresent': True}
if reference:
    process.update(nativeDeviceName=None, nativeDeviceUuid=None, gpuRequirementSource='glRendererPreflight',
                   glRendererPreflight=name, pictureEvidenceSource='gl-screenshot')
    if scenario == 'gl_reference_wrong_gpu': process['glRendererPreflight'] = 'wrong device'
if scenario == 'dirty': process.update(validationClean=False, validationMessageCount=1)
if scenario == 'missing_clean': process.pop('validationClean')
if scenario == 'preflight_gpu': process['gpuRequirementSource'] = 'glRendererPreflight'
if scenario == 'wrong_stage': process['pictureStage'] = 'gui'
if scenario != 'missing_process': (game / 'validation-process.json').write_text(json.dumps(process))
sys.exit(code)
'''


class LegRunnerTests(unittest.TestCase):
    def test_child_exit_grace_waits_for_a_group_that_empties_and_gives_up_on_one_that_does_not(self):
        clock = [0.0]
        def advance(seconds):
            clock[0] += seconds
        # A pack helper that exits two seconds after the game: waited for, not reported.
        waited = runner.wait_group_empty(1, 60.0, exists=lambda pgid: clock[0] < 2.0, sleep=advance,
                                         clock=lambda: clock[0])
        self.assertEqual(waited, 2.0)
        clock[0] = 0.0
        # One that never exits: the wait stops at the grace and the caller still reports it.
        waited = runner.wait_group_empty(1, 3.0, exists=lambda pgid: True, sleep=advance, clock=lambda: clock[0])
        self.assertGreaterEqual(waited, 3.0)

    def setUp(self):
        self._grace = runner.CHILD_EXIT_GRACE
        runner.CHILD_EXIT_GRACE = 0.2
        self.addCleanup(setattr, runner, "CHILD_EXIT_GRACE", self._grace)
        self.temporary = tempfile.TemporaryDirectory(prefix="gv-leg-test-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        (self.root / "scripts").mkdir()
        (self.root / "scripts/prism_validation.py").write_text(FAKE_HARNESS)
        (self.root / "scripts/headless_wayland.py").write_text("# fake helper, never imported\n")
        (self.root / ".gv-verify/lib").mkdir(parents=True)
        (self.root / ".gv-verify/lib/lwjgl-vulkan-3.4.3.jar").write_bytes(b"test-library")
        self.jars = self.root / "jars with spaces"
        self.jars.mkdir()
        (self.jars / "facet-forge-mc1.12.2-test.jar").write_bytes(b"test-renderer")
        (self.jars / "facet-validation-client-test.jar").write_bytes(b"test-fixture")
        self.instance = self.root / "instance"
        (self.instance / "minecraft/mods").mkdir(parents=True)
        (self.instance / "mmc-pack.json").write_text("{}")
        (self.instance / "instance.cfg").write_text("[General]\nJavaPath=/not-used\n")
        self.environment = {"FACET_ROOT": str(self.root), "FACET_INSTANCE_COHORT": str(self.instance),
                            "FACET_INSTANCE_E2E": str(self.instance), "FACET_INSTANCE_RECIPE": str(self.instance),
                            "FAKE_SCENARIO": "passed", "E2E_EXCLUDE": "", "CLASH_DIR": "",
                            "FACET_LEG_REFERENCE_RENDERER": "", "FACET_LEG_EXCLUDE_INSTANCE_MODS": ""}
        self.environment["FACET_LEG_WINDOW_SYSTEM"] = "x11"
        self.environment["FACET_LEG_SEED_OPTIONS"] = ""
        self.environment["FACET_LEG_COPY_PACK_DIRS"] = ""
        self.env_patch = patch.dict(os.environ, self.environment)
        self.env_patch.start()
        self.addCleanup(self.env_patch.stop)

    def plan(self, leg="test", *, extras=None, mode="plain", gpu="amd", duration=1):
        return runner.make_plan(leg, self.jars, mode, gpu, duration, extras or [], root=self.root)

    def execute(self, scenario="passed", **kwargs):
        os.environ["FAKE_SCENARIO"] = scenario
        return runner.execute(self.plan(**kwargs), timeout=5, terminate_grace=.1)

    def test_window_system_is_explicit_and_wayland_keeps_its_socket(self):
        plan = self.plan()
        self.assertIn("--force-x11", plan.command)
        self.assertEqual(plan.environment["SDL_VIDEODRIVER"], "x11")
        os.environ["FACET_LEG_WINDOW_SYSTEM"] = "wayland"
        plan = self.plan()
        self.assertNotIn("--force-x11", plan.command)
        self.assertEqual(plan.environment["SDL_VIDEODRIVER"], "wayland")
        self.assertEqual(plan.manifest["windowSystemRequested"], "wayland")
        os.environ["FACET_LEG_WINDOW_SYSTEM"] = "typo"
        with self.assertRaises(runner.LegError):
            self.plan()

    def test_seeded_user_options_are_explicit_and_hash_pinned(self):
        options = self.root / "Japanese options.txt"
        options.write_text("lang:ja_jp\nrenderDistance:18\n")
        os.environ["FACET_LEG_SEED_OPTIONS"] = str(options)
        plan = self.plan()
        position = plan.command.index("--seed-options")
        self.assertEqual(plan.command[position + 1], str(options))
        self.assertEqual(plan.manifest["artifacts"]["seedOptions"]["sha256"], runner.sha256(options))

    def test_explicit_gl_reference_uses_its_real_gpu_and_screenshot_evidence(self):
        reference = self.root / "celeritas-reference.jar"
        reference.write_bytes(b"GL reference")
        os.environ["FACET_LEG_REFERENCE_RENDERER"] = str(reference)
        result = self.execute("gl_reference")
        self.assertTrue(result["accepted"], result)
        self.assertEqual(result["rendererKind"], "opengl-reference")
        self.assertEqual(result["referenceGlRenderer"], "AMD Radeon RX 6400")
        self.assertIsNone(result["nativeDeviceName"])

    def test_gl_evidence_never_substitutes_for_native_acceptance(self):
        result = self.execute("gl_reference")
        self.assertFalse(result["accepted"], result)

    def test_wrong_gpu_reference_is_not_accepted(self):
        reference = self.root / "celeritas-reference.jar"
        reference.write_bytes(b"GL reference")
        os.environ["FACET_LEG_REFERENCE_RENDERER"] = str(reference)
        result = self.execute("gl_reference_wrong_gpu")
        self.assertFalse(result["accepted"], result)

    def test_jfr_recording_option_is_allowed_and_bare_or_malformed_XX_is_not(self):
        # Profiling is the reason -XX: is allowed at all: a JFR recording cannot be started with -D/-X.
        self.plan(extras=["-XX:StartFlightRecording=filename=/tmp/x.jfr,settings=profile,dumponexit=true"])
        # The strict form also admits flags: -XX:+UnlockDiagnosticVMOptions is a legitimate companion of a recording.
        self.plan(extras=["-XX:+UnlockDiagnosticVMOptions"])
        for bad in ("-XX:", "-XX:Name", "-XX:=value", "-XX:StartFlightRecording", "-XX:Name="):
            with self.subTest(bad=bad):
                with self.assertRaises(runner.LegError):
                    self.plan(extras=[bad])

    def test_jfr_attach_spec_is_whole_and_refuses_to_overwrite_a_recording(self):
        # The attach is the only form that records the game JVM: -XX:StartFlightRecording reaches the launcher too,
        # and the launcher exits last and overwrites the game's file (measured on leg r45a-accept: 1031 samples, all
        # AWT-XAWT/process reaper, zero jdk.ExecutionSample). A malformed spec must fail before any artifact exists.
        target = self.root / "profile.jfr"
        os.environ["FACET_LEG_JFR"] = f"delay=120,duration=45,path={target}"
        plan = self.plan()
        self.assertEqual(plan.jfr, {"delay": 120, "duration": 45, "path": str(target)})
        self.assertEqual(plan.manifest["jfrAttach"], plan.jfr)
        # The recording is not a JVM argument: it is attached to the process that owns the run directory.
        self.assertFalse(any("StartFlightRecording" in arg for arg in plan.command))
        target.write_bytes(b"an earlier recording")
        with self.assertRaisesRegex(runner.LegError, "already exists"):
            self.plan(leg="second")
        target.unlink()
        for bad in ("delay=120,duration=45", "delay=0,duration=45,path=/tmp/x.jfr",
                    "delay=120,duration=45,path=relative.jfr", "delay=x,duration=45,path=/tmp/x.jfr",
                    "delay=120,duration=45,path=/tmp/x.jfr,extra=1", "delay=120,delay=1,duration=45,path=/tmp/x.jfr"):
            with self.subTest(bad=bad):
                os.environ["FACET_LEG_JFR"] = bad
                with self.assertRaises(runner.LegError):
                    self.plan(leg="third")
        os.environ.pop("FACET_LEG_JFR", None)
        self.assertIsNone(self.plan(leg="fourth").jfr)

    def test_leg_and_duration_rejected_before_output_creation(self):
        for leg in ("", "../escape", "x/../../escape", "a.b", "-dash", "x" * 65, "é"):
            with self.subTest(leg=leg), self.assertRaises(runner.LegError):
                self.plan(leg)
        for duration in (0, -1, True):
            with self.subTest(duration=duration), self.assertRaises(runner.LegError):
                self.plan(duration=duration)
        self.assertEqual(list((self.root / ".gv-verify").glob("*.out")), [])

    def test_missing_and_ambiguous_packaged_jars(self):
        extra = self.jars / "facet-forge-mc1.12.2-old.jar"
        extra.write_bytes(b"stale")
        with self.assertRaisesRegex(runner.LegError, "exactly one"):
            self.plan()
        # Moving/deleting is unnecessary: use a separate deliberately empty input directory.
        empty = self.root / "empty"
        empty.mkdir()
        with self.assertRaisesRegex(runner.LegError, "exactly one"):
            runner.make_plan("missing", empty, "plain", "amd", 1, [], root=self.root)

    def test_missing_helper_library_profile_and_mode_inputs_fail_prelaunch(self):
        for mode in ("cohort", "e2e", "recipe"):
            with self.subTest(mode=mode), self.assertRaisesRegex(runner.LegError, "missing directory"):
                self.plan(mode=mode)
        with patch.dict(os.environ, FACET_INSTANCE_COHORT=str(self.root / "absent")):
            with self.assertRaisesRegex(runner.LegError, "missing directory"):
                self.plan()
        # Real incomplete fixtures, not a mock that bypasses all file checks.
        for missing in ("headless_wayland.py", "lwjgl-vulkan-3.4.3.jar"):
            incomplete = self.root / missing
            (incomplete / "scripts").mkdir(parents=True)
            (incomplete / ".gv-verify/lib").mkdir(parents=True)
            (incomplete / "scripts/prism_validation.py").write_text(FAKE_HARNESS)
            if missing != "headless_wayland.py":
                (incomplete / "scripts/headless_wayland.py").write_text("# fake")
            if missing != "lwjgl-vulkan-3.4.3.jar":
                (incomplete / ".gv-verify/lib/lwjgl-vulkan-3.4.3.jar").write_bytes(b"fake")
            with self.subTest(missing=missing), self.assertRaisesRegex(runner.LegError, "missing file"):
                runner.make_plan("missing", self.jars, "plain", "amd", 1, [], root=incomplete)
        self.assertFalse((self.root / ".gv-verify/test.out").exists())

    def test_every_existing_artifact_is_preserved_and_no_reuse(self):
        for key in ("game", "output", "runtimeLock", "manifest", "result"):
            leg = key.lower()
            plan = self.plan(leg)
            target = plan.paths[key]
            if key == "game":
                target.mkdir()
                (target / "evidence.txt").write_text("preserve")
            else:
                target.write_text("preserve")
            with self.subTest(key=key), self.assertRaisesRegex(runner.LegError, "already exists"):
                self.plan(leg)
            self.assertEqual((target / "evidence.txt").read_text() if key == "game" else target.read_text(), "preserve")
        plan = self.plan("race")
        plan.paths["output"].write_text("other owner's output")
        with self.assertRaises(FileExistsError):
            runner.execute(plan)
        self.assertEqual(plan.paths["output"].read_text(), "other owner's output")

    def test_jvm_arguments_are_whole_and_device_environment_is_explicit(self):
        extras = ["-Dfacet.validation.screen=hello world * [literal]", "-Xmx3g", "-Dcustom=a=b"]
        with patch.dict(os.environ, PYTHONPATH="/untrusted/.gv-verify", DRI_PRIME="wrong", MESA_VK_DEVICE_SELECT="wrong"):
            result = self.execute(extras=extras, gpu="intel")
        self.assertTrue(result["accepted"], result)
        argv = json.loads((self.root / ".gv-verify/run-test/argv.json").read_text())
        self.assertEqual(argv["jvmArgs"][-2:], extras[1:])
        # The harness key in the extras is not a JVM argument any more: it was translated into the
        # harness file the runner seeded, with its value carried whole.
        harness = (self.root / ".gv-verify/test-harness.properties").read_text()
        self.assertIn("screen=hello world * [literal]", harness)
        self.assertEqual(argv["DRI_PRIME"], "pci-0000_00_02_0!")
        self.assertIsNone(argv["MESA_VK_DEVICE_SELECT"])
        self.assertIsNone(argv["PYTHONPATH"])
        self.assertFalse((self.root / ".facet-work/gpu.lock").exists())

    def test_cli_thin_shell_forwards_spaces_and_optional_duration(self):
        shell = Path(runner.__file__).with_name("gv-leg.sh")
        done = subprocess.run(["bash", str(shell), "cli", str(self.jars), "plain", "amd", "1", "-Dcustom=has spaces *"],
                              capture_output=True, text=True, timeout=10)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        argv = json.loads((self.root / ".gv-verify/run-cli/argv.json").read_text())
        self.assertEqual(argv["jvmArgs"][-1], "-Dcustom=has spaces *")
        # The default duration need not be waited out: the fake harness exits immediately.
        done = subprocess.run(["bash", str(shell), "default", str(self.jars), "plain", "amd"],
                              capture_output=True, text=True, timeout=10)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)

    def test_reject_unusable_extra_and_known_wrong_control(self):
        for extra in ("--game-dir=/escape", "argument", "-D", "-Dfacet.validation.presentedDumpEvery=0",
                      "-Dfacet.validation.dumpPresentedImage=false"):
            with self.subTest(extra=extra), self.assertRaises(runner.LegError):
                self.plan(extras=[extra])
        # The one control that may be turned off: the validation layer is the correctness arm's switch, and the
        # shipping configuration runs without it - measured at 6.6 ms of an 11.0 ms frame on the standard scene, so
        # a performance arm has to be able to say so. The plan keeps the two numbers apart: the opt-out is
        # recorded as a harness-file entry, not as a JVM argument the consolidated code no longer reads.
        for extra, entry in (("-Dfacet.vulkan.validation=false", "vulkanValidation=false"),
                             ("-Dfacet.vulkan.presentReadback=false", "presentReadback=false")):
            with self.subTest(extra=extra):
                plan = self.plan(extras=[extra])
                self.assertNotIn(f"--jvm-arg={extra}", plan.command)
                self.assertIn(entry, plan.harness_properties)
        with self.assertRaisesRegex(runner.LegError, "facet.vulkan.presentedDumpEvery"):
            self.plan(extras=["-Dfacet.validation.presentedDumpEvery=0"])

    def test_e2ee_pack_selects_its_staged_jars_and_exclusions_together(self):
        staged = self.root / ".facet-work/modpack-e2ee/staged/mods"
        staged.mkdir(parents=True)
        refused = ("SmoothFont-mc1.12.2-2.1.4.jar", "gnetum-1.4.3.jar", "`FermiumBooter-1.2.0.jar",
                   "!cleanroom-relauncher-1.1.4.jar", "CustomLoadingScreen-1.12.2-1.5.9.jar")
        for name in (*refused, "zenutils-1.28.8.jar"):
            (staged / name).write_bytes(name.encode())
        os.environ["FACET_E2E_PACK"] = "e2ee"
        self.addCleanup(os.environ.pop, "FACET_E2E_PACK", None)
        plan = self.plan(mode="e2e")
        supplied = {Path(dep["source"]).name for dep in plan.manifest["dependencies"]}
        self.assertIn("zenutils-1.28.8.jar", supplied)
        self.assertFalse(supplied & set(refused), supplied)
        self.assertIn("`FermiumBooter-*", plan.manifest["instanceModExclusions"])
        os.environ["FACET_E2E_PACK"] = "e2e-e"
        with self.assertRaisesRegex(runner.LegError, "FACET_E2E_PACK"):
            self.plan(mode="e2e")

    def test_susy_pack_excludes_the_refused_custom_loading_screen(self):
        # The susy staged pack still ships Custom Loading Screen 1.5.9, which Facet refuses at startup;
        # without the preset exclusion every susy leg dies on the refusal before reaching the world (item 634).
        staged = self.root / ".facet-work/modpack-susy/staged/mods"
        staged.mkdir(parents=True)
        for name in ("CustomLoadingScreen-1.12.2-1.5.9.jar", "content-mod.jar"):
            (staged / name).write_bytes(name.encode())
        os.environ["FACET_E2E_PACK"] = "susy"
        self.addCleanup(os.environ.pop, "FACET_E2E_PACK", None)
        plan = self.plan(mode="e2e")
        supplied = {Path(dep["source"]).name for dep in plan.manifest["dependencies"]}
        self.assertIn("content-mod.jar", supplied)
        self.assertNotIn("CustomLoadingScreen-1.12.2-1.5.9.jar", supplied)
        self.assertIn("CustomLoadingScreen-*", plan.manifest["instanceModExclusions"])

    def test_every_preset_names_its_three_parts(self):
        # A typo'd key is not a cosmetic defect: `exclude` misspelt makes gv_leg raise KeyError at plan time,
        # while `staged` misspelt silently reads a different .facet-work directory. Pin the key set of every
        # preset so a new pack cannot drift from the three-part shape (ITEM362-PLAN-2026-11-18.md §4.3).
        for name, pack in runner.E2E_PACKS.items():
            with self.subTest(preset=name):
                self.assertEqual(set(pack), {"instance", "staged", "exclude"})

    def test_e2e_replaced_renderers_are_excluded_from_both_pack_inputs(self):
        from prism_validation import copy_pack_into_game_dir
        staged = self.root / ".facet-work/modpack-p0/e2e-staged/mods"
        staged.mkdir(parents=True)
        replaced = ("Nothirium-test.jar", "nothirium-old.jar", "Naughthirium-test.jar", "naughthirium-old.jar")
        for name in (*replaced, "content-mod.jar"):
            (staged / name).write_bytes(name.encode())
            (self.instance / "minecraft/mods" / name).write_bytes(name.encode())
        plan = self.plan(mode="e2e")
        exclusions = [plan.command[i + 1] for i, arg in enumerate(plan.command[:-1])
                      if arg == "--exclude-instance-mod"]
        self.assertEqual(exclusions, plan.manifest["instanceModExclusions"])
        self.assertFalse(any(Path(dep["source"]).name in replaced for dep in plan.manifest["dependencies"]))
        # Exercise the real copy helper, not a fake launcher that never copies instance mods.
        isolated = self.root / "copy-helper-only"
        isolated.mkdir()
        copy_pack_into_game_dir(self.instance / "minecraft", isolated, [], exclusions)
        self.assertEqual([p.name for p in (isolated / "mods").iterdir()], ["content-mod.jar"])
        self.assertTrue(all((self.instance / "minecraft/mods" / name).is_file() for name in replaced))
        result = runner.execute(plan, timeout=5, terminate_grace=.1)
        self.assertTrue(result["accepted"], result)
        # A later unexpected/reintroduced copy must invalidate acceptance too.
        (plan.paths["game"] / "mods/Nothirium-unexpected.jar").write_bytes(b"bad input")
        rejected = runner.postcheck(plan, 0)
        self.assertFalse(rejected["accepted"], rejected)
        self.assertTrue(any("replaced renderer(s) remain" in p for p in rejected["problems"]))

    def test_a_leg_can_exclude_a_pack_mod_that_replaces_a_driven_screen(self):
        # Measured 2026-11-02: TipTheScales answers the Video Settings button with its own screen in the
        # Supersymmetry clone, so the videoSettings scene's own precondition ("the screen has to be a
        # GuiVideoSettings") failed before its capture and the calibrated GUI stage could not be judged at all.
        from prism_validation import copy_pack_into_game_dir
        replacement = "TipTheScales-1.12.2-1.0.4.jar"
        (self.instance / "minecraft/mods" / replacement).write_bytes(b"screen replacement")
        (self.instance / "minecraft/mods" / "content-mod.jar").write_bytes(b"content")
        os.environ["FACET_LEG_EXCLUDE_INSTANCE_MODS"] = "'TipTheScales-*' 'tipthescales-*.jar'"
        plan = self.plan()
        exclusions = [plan.command[i + 1] for i, arg in enumerate(plan.command[:-1])
                      if arg == "--exclude-instance-mod"]
        self.assertEqual(exclusions, plan.manifest["instanceModExclusions"])
        self.assertIn("TipTheScales-*", exclusions)
        # Exercise the real copy helper: the isolated game dir loses the replacement, the source instance keeps it.
        isolated = self.root / "plain-copy-helper"
        isolated.mkdir()
        copy_pack_into_game_dir(self.instance / "minecraft", isolated, [], exclusions)
        self.assertEqual([p.name for p in (isolated / "mods").iterdir()], ["content-mod.jar"])
        self.assertTrue((self.instance / "minecraft/mods" / replacement).is_file(),
                        "the exclusion is for the isolated copy; the source instance is not modified")

    def test_a_leg_can_carry_the_pack_content_dirs_a_scene_reads(self):
        # Measured 2026-11-02 (leg r10-gui3): the videoSettings frame on the Supersymmetry clone drew the
        # missing-texture checker over its whole background, because the CustomBackgrounds config names
        # `supersymmetry:menu_background/gui.png`, that file lives in the pack's `minecraft/resources` - a folder
        # the ResourceLoader mod serves as a resource pack - and only the recipe mode carried the folder. The run's
        # own log named the failed load. The frame was a fixture artifact, not a renderer refusal.
        background = self.instance / "minecraft/resources/supersymmetry/menu_background"
        background.mkdir(parents=True)
        (background / "gui.png").write_bytes(b"pack background")
        os.environ["FACET_LEG_COPY_PACK_DIRS"] = "resources"
        plan = self.plan()
        copies = [plan.command[i + 1] for i, arg in enumerate(plan.command[:-1]) if arg == "--copy-pack-dir"]
        self.assertEqual(copies, ["resources"])
        self.assertEqual(plan.manifest["copyPackDirs"], ["resources"])
        result = runner.execute(plan, timeout=5, terminate_grace=.1)
        self.assertTrue(result["accepted"], result)
        self.assertEqual(result["copyPackDirs"], [{"name": "resources", "files": 1}])
        game = self.root / ".gv-verify/run-test"
        self.assertEqual((game / "resources/supersymmetry/menu_background/gui.png").read_bytes(),
                         b"pack background")
        # A directory the request names but the source profile does not have, and a name the harness does not
        # accept, are refused before a run directory exists rather than silently left out.
        os.environ["FACET_LEG_COPY_PACK_DIRS"] = "scripts"
        with self.assertRaises(runner.LegError):
            self.plan(leg="missing-content")
        os.environ["FACET_LEG_COPY_PACK_DIRS"] = "assets"
        with self.assertRaises(runner.LegError):
            self.plan(leg="unknown-content")

    def test_the_isolated_copy_carries_the_shaderpacks_folder(self):
        # Measured 2026-12-21 (q-facet-v040-2438): the E2EE shader leg's config selected
        # ComplementaryReimagined_r5.10.1.zip - config is copied unconditionally, so the selection
        # reached the run - but the copy helper never carried `shaderpacks`, so the pack entry the
        # selection named did not exist in the game dir and the pack ended COMPILE_FAILED. The
        # selection and the folder it names must travel together, with no opt-in.
        from prism_validation import copy_pack_into_game_dir
        pack_dir = self.instance / "minecraft/shaderpacks"
        pack_dir.mkdir(parents=True)
        (pack_dir / "Pack_r1.zip").write_bytes(b"pack bytes")
        isolated = self.root / "shaderpack-copy"
        isolated.mkdir()
        copy_pack_into_game_dir(self.instance / "minecraft", isolated, [], [])
        self.assertEqual((isolated / "shaderpacks/Pack_r1.zip").read_bytes(), b"pack bytes")
        self.assertTrue((pack_dir / "Pack_r1.zip").is_file(),
                        "the copy is for the isolated dir; the source instance is not modified")

    def test_a_requested_pack_directory_the_run_did_not_carry_fails_the_leg(self):
        (self.instance / "minecraft/resources").mkdir()
        (self.instance / "minecraft/resources/pack.mcmeta").write_text("{}")
        os.environ["FACET_LEG_COPY_PACK_DIRS"] = "resources"
        os.environ["FAKE_SCENARIO"] = "pack_dirs_ignored"
        plan = self.plan()
        result = runner.execute(plan, timeout=5, terminate_grace=.1)
        self.assertFalse(result["accepted"], result)
        self.assertTrue(any("resources" in problem and "did not carry" in problem
                            for problem in result["problems"]), result)

    def test_copyable_pack_dirs_agree_with_the_launcher(self):
        from prism_validation import SUPPLEMENTAL_PACK_DIRS
        self.assertEqual(tuple(runner.COPYABLE_PACK_DIRS), tuple(SUPPLEMENTAL_PACK_DIRS))

    def test_recipe_copies_content_and_manifest_dependencies_have_sources(self):
        for name in ("resources", "structures", "scripts"):
            path = self.instance / "minecraft" / name
            path.mkdir()
            (path / "fixture.txt").write_text(name)
        result = self.execute(mode="recipe")
        self.assertEqual(result["exitCode"], 0, result)
        game = self.root / ".gv-verify/run-test"
        argv = json.loads((game / "argv.json").read_text())
        self.assertEqual(argv["supplemental"], ["resources", "structures", "scripts"])
        for name in argv["supplemental"]:
            self.assertEqual((game / name / "fixture.txt").read_text(), name)
        manifest = json.loads((self.root / ".gv-verify/test-manifest.json").read_text())
        self.assertEqual(set(manifest["artifacts"]), {"renderer", "fixture", "harness", "headless"})
        for dependency in manifest["dependencies"]:
            self.assertTrue(Path(dependency["source"]).is_absolute())
            self.assertEqual(runner.sha256(Path(dependency["source"])), dependency["sha256"])
            self.assertEqual(runner.sha256(game / dependency["path"]), dependency["sha256"])
        saved = json.loads((self.root / ".gv-verify/test-result.json").read_text())
        self.assertIs(saved["accepted"], True)
        self.assertEqual(saved["exitCode"], 0)

    def test_runner_provenance_is_consumable_by_conservative_pruner(self):
        result = self.execute()
        self.assertTrue(result["accepted"], result)
        script = Path(runner.__file__).with_name("gv-prune.py")
        spec = importlib.util.spec_from_file_location("gv_prune_integration", script)
        prune = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(prune)
        game = self.root / ".gv-verify/run-test"
        preserved = {str(p.relative_to(game)): p.read_bytes() for p in game.rglob("*")
                     if p.is_file() and p.parent.name not in ("mods", "test-libraries")}
        with redirect_stdout(io.StringIO()):
            code = prune.main(["--apply", "--keep", "0"], root=self.root)
        self.assertEqual(code, 0)
        self.assertEqual(list((game / "mods").glob("*.jar")), [])
        self.assertEqual(list((game / "test-libraries").glob("*.jar")), [])
        self.assertEqual(preserved, {str(p.relative_to(game)): p.read_bytes() for p in game.rglob("*")
                                     if p.is_file() and p.parent.name not in ("mods", "test-libraries")})
        self.assertEqual(len(list(self.jars.glob("*.jar"))), 2)

    def test_hash_count_and_runtime_hash_mismatches_are_fatal(self):
        scenarios = ("renderer_hash_mismatch", "fixture_hash_mismatch", "renderer_count_mismatch",
                     "fixture_count_mismatch", "missing_renderer", "wrong_lock_hash")
        for number, scenario in enumerate(scenarios):
            with self.subTest(scenario=scenario):
                result = self.execute(scenario, leg=f"bad-{number}")
                self.assertFalse(result["accepted"], result)
                self.assertNotEqual(result["exitCode"], 0, result)
                self.assertTrue(result["problems"], result)

    def test_missing_dirty_wrong_gpu_or_invalid_evidence_cannot_pass(self):
        scenarios = ("missing_lock", "missing_process", "missing_fixture", "malformed_fixture", "missing_gate",
                     "false_gate", "missing_verdict", "dirty", "missing_clean", "wrong_gpu", "missing_device",
                     "preflight_gpu", "wrong_stage", "bad_png", "escaped_picture")
        for number, scenario in enumerate(scenarios):
            with self.subTest(scenario=scenario):
                result = self.execute(scenario, leg=f"no-pass-{number}")
                self.assertFalse(result["accepted"], result)
                self.assertNotEqual(result["exitCode"], 0, result)
                self.assertTrue(result["problems"], result)

    def test_both_old_and_fixed_harness_uncalibrated_exit_are_inconclusive(self):
        for number, scenario in enumerate(("uncalibrated_0", "uncalibrated_2")):
            with self.subTest(scenario=scenario):
                result = self.execute(scenario, leg=f"uncal-{number}")
                self.assertEqual(result["verdict"], "INCONCLUSIVE", result)
                self.assertFalse(result["accepted"], result)
                self.assertEqual(result["exitCode"], 2, result)

    def wait_ready(self, process, game):
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            if (game / "ready").exists():
                return int((game / "child.pid").read_text())
            if process.poll() is not None:
                self.fail(f"fake harness runner exited before readiness: {process.communicate()}")
            time.sleep(.02)
        self.fail("fake harness never became ready")

    def test_cancellation_reaps_own_uncooperative_child_and_preserves_evidence(self):
        os.environ["FAKE_SCENARIO"] = "hang"
        command = [sys.executable, "-B", runner.__file__, "cancel", str(self.jars), "plain", "amd", "1"]
        process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        game = self.root / ".gv-verify/run-cancel"
        try:
            child = self.wait_ready(process, game)
            process.send_signal(signal.SIGTERM)
            stdout, stderr = process.communicate(timeout=10)
            self.assertEqual(process.returncode, 128 + signal.SIGTERM, stdout + stderr)
            self.assertFalse(Path(f"/proc/{child}").exists(), "owned child was not reaped")
            self.assertTrue((game / "argv.json").exists())
            result = json.loads((self.root / ".gv-verify/cancel-result.json").read_text())
            self.assertFalse(result["accepted"])
            self.assertEqual(result["verdict"], "CANCELLED")
        finally:
            if process.poll() is None:
                process.send_signal(signal.SIGTERM)
                process.communicate(timeout=10)

    def test_timeout_is_nonzero_and_successful_harness_cannot_leave_orphan(self):
        os.environ["FAKE_SCENARIO"] = "hang"
        result = runner.execute(self.plan("timeout"), timeout=.4, terminate_grace=.1)
        self.assertEqual(result["exitCode"], 124, result)
        child = int((self.root / ".gv-verify/run-timeout/child.pid").read_text())
        self.assertFalse(Path(f"/proc/{child}").exists())
        result = self.execute("orphan", leg="orphan")
        self.assertFalse(result["accepted"], result)
        self.assertNotEqual(result["exitCode"], 0, result)
        child = int((self.root / ".gv-verify/run-orphan/child.pid").read_text())
        self.assertFalse(Path(f"/proc/{child}").exists())

    def test_unmanaged_client_is_a_fail_fast_preflight_error(self):
        with patch.object(runner, "foundation_pids", return_value=[123]):
            with self.assertRaisesRegex(runner.LegError, "another Foundation"):
                self.plan()
        self.assertFalse((self.root / ".gv-verify/test.out").exists())


if __name__ == "__main__":
    unittest.main()


class LiveMemberStatesTest(unittest.TestCase):
    def test_zombies_do_not_count_as_running(self):
        self.assertFalse(runner.live_member_states(["Z", "Z+"]))
        self.assertFalse(runner.live_member_states([]))
        self.assertTrue(runner.live_member_states(["Z", "Sl"]))
        self.assertTrue(runner.live_member_states(["R+"]))

