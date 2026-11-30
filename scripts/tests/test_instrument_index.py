import importlib.util
from pathlib import Path
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "instrument-index.py"
spec = importlib.util.spec_from_file_location("instrument_index", SCRIPT)
index = importlib.util.module_from_spec(spec)
spec.loader.exec_module(index)


class InstrumentIndexTests(unittest.TestCase):
    def collect(self, sources):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            paths = []
            for name, text in sources.items():
                path = root / name
                path.write_text(text, encoding="utf-8")
                paths.append(path)
            return index.collect(paths=paths, root=root)

    def test_actual_readers_only_and_multiline(self):
        props, _ = self.collect({"Example.java": '''
            text("celeritas.options.fake.name");
            System.setProperty("facet.writerOnly", "true");
            Boolean.getBoolean("facet.enabled");
            Integer.getInteger(
                "facet.count", 40);
            Long.getLong("facet.limit", -1L);
            System.getProperty("facet.mode", "safe");
            other.getBoolean("facet.notSystemProperty");
        '''})
        self.assertEqual(set(props), {"facet.enabled", "facet.count", "facet.limit", "facet.mode"})
        self.assertEqual(props["facet.count"][0], ("Example.java", 5, "Integer.getInteger"))

    def test_comments_and_reader_text_in_strings_are_not_code(self):
        props, markers = self.collect({"Example.java": r'''
            // System.getProperty("facet.comment"); "FACET_COMMENT"
            /* Boolean.getBoolean("facet.block"); */
            String fake = "System.getProperty(\"facet.string\")";
            String url = "https://example.invalid/";
            System.getProperty("facet.real");
            System.out.println("[Facet] FACET_NATIVE_DEVICE name=...");
        '''})
        self.assertEqual(set(props), {"facet.real"})
        self.assertEqual(set(markers), {"FACET_NATIVE_DEVICE"})

    def test_local_and_qualified_constants_not_unrelated_literal(self):
        props, _ = self.collect({
            "Settings.java": '''
                public static final String KEY = "facet.indirect";
                public static final String UNUSED = "facet.unused";
                Boolean.getBoolean(KEY);
            ''',
            "Consumer.java": 'System.getProperty(Settings.KEY, "false");',
            "Other.java": '''
                private static final String KEY = "facet.other";
                Boolean.getBoolean(KEY);
            ''',
        })
        self.assertEqual(set(props), {"facet.indirect", "facet.other"})
        self.assertEqual(len(props["facet.indirect"]), 2)

    def test_computed_keys_are_not_invented_exact_keys(self):
        props, _ = self.collect({"Example.java": '''
            System.getProperty("facet.dynamic." + name);
            System.getProperty(factory());
        '''})
        self.assertFalse(props)

    def test_prefixed_markers_and_stable_order(self):
        props, markers = self.collect({
            "Z.java": 'Boolean.getBoolean("facet.x"); log("prefix FACET_DRAW_SITE #1");',
            "A.java": 'Boolean.getBoolean("facet.x"); log("[Facet] FACET_DRAW_SITE #2");',
        })
        self.assertEqual([p[0] for p in props["facet.x"]], ["A.java", "Z.java"])
        self.assertEqual([p[0] for p in markers["FACET_DRAW_SITE"]], ["A.java", "Z.java"])
        self.assertEqual(index.render(props, markers), index.render(props, markers))
        self.assertNotIn("既定 |", index.render(props, markers))

    def test_bundle_resolution_links_known_and_keeps_readout_labels(self):
        props, markers = self.collect({
            "A.java": 'Boolean.getBoolean("facet.debug.thing"); log("[Facet] FACET_THING row");',
        })
        catalog = {"bundles": {
            "bundle-z": {"version": 3, "instruments": [
                "facet.debug.thing", "FACET_THING rows",
                "FACET_VERIFY terminal census"]},
            "bundle-a": {"version": 1, "instruments": []},
        }}
        bundles = index.resolve_bundles(catalog, props, markers)
        self.assertEqual([b["id"] for b in bundles], ["bundle-a", "bundle-z"])
        entries = bundles[1]["entries"]
        self.assertEqual(entries[0][0], "facet.debug.thing")
        self.assertEqual(entries[0][1], "プロパティ")
        self.assertEqual(entries[0][2], props["facet.debug.thing"])
        self.assertEqual(entries[1][1], "マーカー")
        self.assertEqual(entries[1][2], markers["FACET_THING"])
        self.assertEqual(entries[2][1], "読み出し")
        self.assertEqual(entries[2][2], [])
        text = index.render(props, markers, bundles)
        self.assertIn("## 計器バンドル（glprobe 場面カタログ）", text)
        self.assertIn("| `bundle-z` | 3 | `facet.debug.thing` | プロパティ |", text)
        self.assertIn("| `bundle-z` | 3 | `FACET_VERIFY terminal census` | 読み出し |  |", text)
        self.assertEqual(text, index.render(props, markers, bundles))
        # Without bundles the section is absent (pre-stage-3 form).
        self.assertNotIn("計器バンドル", index.render(props, markers))

    def test_real_catalog_bundles_resolve(self):
        props, markers = index.collect()
        bundles = index.load_bundles(props, markers)
        by_id = {b["id"]: b for b in bundles}
        self.assertIn("bundle-drawuv", by_id)
        drawuv = {entry: kind for entry, kind, _ in by_id["bundle-drawuv"]["entries"]}
        self.assertEqual(drawuv["facet.debug.glprobeDrawUv"], "プロパティ")
        verify = {entry: kind for entry, kind, _ in by_id["bundle-verify-core"]["entries"]}
        self.assertEqual(verify["facet-validation.json"], "読み出し")

    def test_real_index_contains_controls_and_markers_not_translation_keys(self):
        props, markers = index.collect()
        self.assertIn("facet.vulkan.paceToRefresh", props)
        # presentedDumpEvery moved into the harness file in the 2026-11-20 consolidation: neither its
        # renderer-side -D form nor the never-implemented validation-side name is a property read now.
        self.assertNotIn("facet.vulkan.presentedDumpEvery", props)
        self.assertNotIn("facet.validation.presentedDumpEvery", props)
        self.assertNotIn("celeritas.options.chunk_fade_in_duration.name", props)
        self.assertIn("FACET_NATIVE_DEVICE", markers)
        self.assertIn("FACET_DRAW_SITE", markers)
        self.assertIn("FACET_GROUP_BOUNDS", markers)


if __name__ == "__main__":
    unittest.main()
