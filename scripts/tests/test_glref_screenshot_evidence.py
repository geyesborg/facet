#!/usr/bin/env python3
"""Contract tests for GL reference (gl-screenshot) picture evidence path in ValidationClient."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
CLIENT = ROOT / "validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java"


def method_body(text: str, signature: str) -> str:
    start = text.find(signature)
    if start < 0:
        raise AssertionError(f"Method not found: {signature}")
    brace = text.find("{", start)
    depth = 0
    for idx in range(brace, len(text)):
        if text[idx] == "{":
            depth += 1
        elif text[idx] == "}":
            depth -= 1
            if depth == 0:
                return text[brace : idx + 1]
    raise AssertionError(f"Unbalanced braces for {signature}")


class GlRefScreenshotEvidenceContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.source = CLIENT.read_text(encoding="utf-8")

    def test_take_world_stage_evidence_skips_presented_dump_when_not_glless(self) -> None:
        body = method_body(self.source, "private void facet$takeWorldStageEvidence(Minecraft mc)")
        guard_pos = body.find("if (!facet$glLessInstalled())")
        dump_pos = body.find('facet$requestPresentedDump(mc, "world")')
        self.assertGreater(guard_pos, 0, "facet$takeWorldStageEvidence must guard presented dump on facet$glLessInstalled()")
        self.assertGreater(dump_pos, guard_pos, "presented dump request must occur only after the !facet$glLessInstalled() early return")

    def test_capture_handles_missing_facet_world_renderer_for_gl_reference(self) -> None:
        anchor = "Class<?> rendererClass = null;"
        start = self.source.find(anchor)
        self.assertGreater(start, 0, "capture handler must guard facet$worldRendererClass() lookup")
        snippet = self.source[start : start + 900]
        self.assertIn("rendererClass = facet$worldRendererClass();", snippet)
        self.assertIn("catch (ClassNotFoundException | LinkageError absent)", snippet)
        self.assertIn('if (HarnessConfig.bool("expectVulkanTerrain", false))', snippet)
        self.assertIn("throw absent;", snippet)
        self.assertIn("if (rendererClass != null)", snippet)

    def test_gl_reference_verdict_does_not_defer_waiting_for_presented_dump(self) -> None:
        marker = 'facet$judgePictures(mc, "at the capture");'
        pos = self.source.find(marker)
        self.assertGreater(pos, 0)
        window = self.source[pos - 900 : pos + len(marker)]
        self.assertIn("if (facet$glLessInstalled())", window)
        self.assertIn('PictureEvidence worldNow = facet$evidence.get("world");', window)

    def test_gui_stages_guard_presented_dump_on_glless(self) -> None:
        occurrences = self.source.count('if (facet$glLessInstalled() && HarnessConfig.bool("dumpPresentedImage", true))')
        self.assertGreaterEqual(occurrences, 2, "GUI stages must only request presented dumps when GL-less is installed")

    def test_gv_leg_and_prism_validation_wire_reference_renderer_flag(self) -> None:
        gv_leg = (ROOT / "scripts/gv_leg.py").read_text(encoding="utf-8")
        prism = (ROOT / "scripts/prism_validation.py").read_text(encoding="utf-8")
        self.assertIn('if reference_renderer:\n        command.append("--reference-renderer")', gv_leg)
        self.assertIn('parser.add_argument("--reference-renderer"', prism)
        self.assertIn("if gate_text and not getattr(args, \"reference_renderer\", False):", prism)


if __name__ == "__main__":
    unittest.main()
