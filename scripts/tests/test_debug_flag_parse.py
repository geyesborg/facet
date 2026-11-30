"""Source-shape guard for the one boolean switch grammar (FORGE-FLAG-PARSE-FIX).

Every celtium.* boolean -D switch must be read through DebugProps, whose grammar
accepts "1" and "true" alike. The JDK forms it replaces read "1" as false
(Boolean.getBoolean / Boolean.parseBoolean), and the parseBoolean-with-"true"-
default form read "=1" as an explicit OFF - both silent failures for legs that
pass the vulkan-instrument spelling. Deliberate exceptions stay outside this
guard by construction: the only-false-opts-out family (form D, pinned by
BoundTargetRouteDefaultTest), presence checks, value grammars, foreign
namespaces (angelica / actinium / org.lwjgl), and the harness source set's
master switch (release-21 classpath isolation, see celtium-core/build.gradle).
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SCAN_DIRS = (
    "celtium-vulkan/src/main",
    "forge122/src/main",
    "celtium-core/src/main",
)

# Retired celtium boolean reads, as regexes over whitespace-collapsed source.
# The \s* around the dots matters: the tree wraps calls as "Boolean\n.parseBoolean",
# which collapses to "Boolean .parseBoolean" and a plain substring pin misses it
# (three font-atlas switches survived the first migration pass exactly that way).
FORBIDDEN = tuple(re.compile(pattern) for pattern in (
    r'Boolean\s*\.\s*getBoolean\(\s*"celtium\.',
    r'Boolean\s*\.\s*parseBoolean\(\s*System\s*\.\s*getProperty\(\s*"celtium\.',
    r'"true"\s*\.\s*equalsIgnoreCase\(\s*System\s*\.\s*getProperty\(\s*"celtium\.',
    r'Boolean\s*\.\s*getBoolean\(\s*VulkanContext\s*\.\s*SWAPCHAIN_PROPERTY\s*\)',
    r'Boolean\s*\.\s*getBoolean\(\s*SWAPCHAIN_PROPERTY\s*\)',
    r'Boolean\s*\.\s*getBoolean\(\s*VulkanContext\s*\.\s*HIDE_FD_EXTENSIONS_PROPERTY\s*\)',
    r'Boolean\s*\.\s*getBoolean\(\s*CENSUS_PROPERTY\s*\)',
    r'Boolean\s*\.\s*getBoolean\(\s*PROPERTY\s*\)',
))


def collapsed_java_sources():
    for base in SCAN_DIRS:
        for path in sorted((ROOT / base).rglob("*.java")):
            if "test" in path.relative_to(ROOT).parts:
                continue
            text = path.read_text(encoding="utf-8")
            yield path.relative_to(ROOT).as_posix(), re.sub(r"\s+", " ", text)


class DebugFlagParseTests(unittest.TestCase):
    def test_no_retired_boolean_parse_remains_for_celtium_switches(self):
        offenders = []
        for rel, text in collapsed_java_sources():
            for pattern in FORBIDDEN:
                match = pattern.search(text)
                if match:
                    offenders.append(f"{rel}: {match.group()}")
        self.assertEqual(offenders, [])

    def test_shared_helper_carries_the_grammar(self):
        helper = (ROOT / "celtium-core/src/main/java/org/soutalab/celtium/core/DebugProps.java")
        self.assertTrue(helper.exists())
        text = helper.read_text(encoding="utf-8")
        for token in ('"1"', '"true"', '"0"', '"false"'):
            self.assertIn(token, text)

    def test_named_local_parsers_delegate_to_the_helper(self):
        delegations = {
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1SinkTrace.java":
                "DebugProps.parse(raw, false)",
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/SampledTexelCapture.java":
                "DebugProps.parse(raw, false)",
            "forge122/src/main/java/org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java":
                "DebugProps.parse(raw, false)",
        }
        for rel, needle in delegations.items():
            text = re.sub(r"\s+", " ", (ROOT / rel).read_text(encoding="utf-8"))
            self.assertIn(needle, text, rel)


if __name__ == "__main__":
    unittest.main()
