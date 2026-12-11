"""The menu top-band floor constants in the check script match the Java gate.

`scripts/cpu-contract/menu-region-floor-check.py` is the calibration for
`ValidationClient#facet$gateMenuStage`. The committed evidence pictures it
re-measured were removed with the docs cleanup (2026-12-11); what remains
pinned here is that the script's constants and the Java gate's constants
cannot drift apart.
"""
import importlib.util
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
CHECK = ROOT / "scripts" / "cpu-contract" / "menu-region-floor-check.py"


def load_check():
    spec = importlib.util.spec_from_file_location("menu_region_floor_check", CHECK)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class MenuRegionFloorTest(unittest.TestCase):
    def test_the_java_gate_carries_the_same_constants(self):
        check = load_check()
        constants = check.java_constants()
        self.assertEqual(check.X0, constants["MENU_TOP_X0"])
        self.assertEqual(check.Y1, constants["MENU_TOP_Y1"])
        self.assertEqual(check.MIN_MEAN_LUMA, constants["MENU_TOP_MIN_MEAN_LUMA"])
        self.assertEqual(check.MIN_NON_BLACK, constants["MENU_TOP_MIN_NON_BLACK"])


if __name__ == "__main__":
    unittest.main()
