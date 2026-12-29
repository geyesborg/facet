"""Contract tests for the #2525 release-jar probe baseline scan."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location(
    "check_release_probe_baseline", SCRIPTS / "check_release_probe_baseline.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

BASELINE_TEXT = (SCRIPTS / "release_probe_baseline.txt").read_text(encoding="utf-8")


def jar_entries_for(entries):
    return [name.replace(".", "/") + ".class" for name in entries]


class BaselineFileTests(unittest.TestCase):
    def test_checked_in_baseline_is_well_formed(self):
        entries, errors = module.read_baseline(BASELINE_TEXT)
        self.assertEqual(errors, [])
        self.assertEqual(len(entries), 23)

    def test_validation_probes_are_not_baselined(self):
        entries, _ = module.read_baseline(BASELINE_TEXT)
        self.assertFalse(any(".validation." in name for name in entries))

    def test_duplicate_and_unsorted_baseline_lines_fail(self):
        _, errors = module.read_baseline("b.BProbe\na.AProbe\nb.BProbe\n")
        self.assertEqual(len(errors), 2)


class ScanTests(unittest.TestCase):
    def setUp(self):
        self.entries, _ = module.read_baseline(BASELINE_TEXT)

    def test_exact_baseline_jar_passes(self):
        names = jar_entries_for(self.entries) + ["org/soutalab/facet/FacetMod.class"]
        self.assertEqual(module.scan_errors(names, self.entries), [])

    def test_inner_and_anonymous_classes_fold_to_top_level(self):
        names = jar_entries_for(self.entries)
        names += ["org/soutalab/facet/vulkan/Discrim1494Probe$Walk.class",
                  "org/soutalab/facet/vulkan/Discrim1494Probe$1.class"]
        self.assertEqual(module.scan_errors(names, self.entries), [])

    def test_new_probe_class_fails(self):
        names = jar_entries_for(self.entries) + ["org/soutalab/facet/vulkan/NewProbe.class"]
        errors = module.scan_errors(names, self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("org.soutalab.facet.vulkan.NewProbe", errors[0])

    def test_inner_class_of_unbaselined_probe_fails(self):
        names = jar_entries_for(self.entries) + ["org/soutalab/facet/vulkan/NewProbe$Inner.class"]
        errors = module.scan_errors(names, self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("org.soutalab.facet.vulkan.NewProbe", errors[0])

    def test_nested_probe_in_non_probe_outer_fails(self):
        # Outer lacks Probe, so folding to the top-level class before
        # matching hid Outer$FooProbe entirely (#7424).
        names = jar_entries_for(self.entries)
        names += ["org/soutalab/facet/vulkan/Outer$FooProbe.class"]
        errors = module.scan_errors(names, self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("org.soutalab.facet.vulkan.Outer$FooProbe", errors[0])

    def test_classes_nested_inside_a_nested_probe_fold_to_it(self):
        names = jar_entries_for(self.entries)
        nested = [name for name in self.entries if "$" in name]
        self.assertTrue(nested)
        for entry in nested:
            names.append(entry.replace(".", "/") + "$Inner.class")
            names.append(entry.replace(".", "/") + "$1.class")
        self.assertEqual(module.scan_errors(names, self.entries), [])

    def test_validation_probe_in_release_jar_fails(self):
        names = jar_entries_for(self.entries)
        names += ["org/soutalab/facet/validation/CameraEventProbe.class"]
        errors = module.scan_errors(names, self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("CameraEventProbe", errors[0])

    def test_stale_baseline_entry_fails_until_shrunk(self):
        names = jar_entries_for(self.entries[:-1])
        errors = module.scan_errors(names, self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn(self.entries[-1], errors[0])

    def test_non_probe_and_lowercase_lookalikes_pass(self):
        names = jar_entries_for(self.entries)
        names += ["org/soutalab/facet/vulkan/probeHelper.class",
                  "org/soutalab/facet/Probe/Thing.class",
                  "assets/facet/lang/en_us.lang"]
        # Lowercase "probe" does not match the case-sensitive *Probe* glob,
        # and "Probe" in a package segment is not a probe class name.
        self.assertEqual(module.scan_errors(names, self.entries), [])

    def test_empty_jar_refuses_to_pass(self):
        errors = module.scan_errors(["META-INF/MANIFEST.MF"], self.entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("no .class entries", errors[0])


class MainTests(unittest.TestCase):
    def write_jar(self, directory, names):
        jar_path = Path(directory) / "release.jar"
        with zipfile.ZipFile(jar_path, "w") as jar:
            for name in names:
                jar.writestr(name, b"")
        return str(jar_path)

    def test_main_passes_on_exact_baseline_jar(self):
        entries, _ = module.read_baseline(BASELINE_TEXT)
        with tempfile.TemporaryDirectory() as directory:
            jar = self.write_jar(directory, jar_entries_for(entries))
            self.assertEqual(module.main([jar]), 0)

    def test_main_fails_on_new_probe_and_on_missing_jar(self):
        entries, _ = module.read_baseline(BASELINE_TEXT)
        with tempfile.TemporaryDirectory() as directory:
            jar = self.write_jar(directory, jar_entries_for(entries)
                                 + ["org/soutalab/facet/vulkan/NewProbe.class"])
            self.assertEqual(module.main([jar]), 1)
            self.assertEqual(module.main([str(Path(directory) / "absent.jar")]), 1)


if __name__ == "__main__":
    unittest.main()
