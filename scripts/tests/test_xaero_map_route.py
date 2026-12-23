"""The xaeromap named-screen request reaches the reflective Xaero route, and only that request does.

`ValidationClient`'s namedScreen block opens screens by name. The `xaeromap` request is the one
route that is reflective (Xaero's GuiMap is a leg-instance mod class, not a validation
dependency), and the precondition for the #1880 item 2 and #3654 PREREG A legs is that this
request - and no other - is classified onto that route. The classification is a pure extraction
(`NamedScreenRoute`), so this test executes the production code itself, device-free, and judges
by its return values: the exact request and its case variants route to "xaeromap", every existing
request and the empty/unset forms stay on the direct route, so adding the branch cannot move an
existing leg. The reflective opener itself needs the game and the mod and is not exercised here;
what is pinned is the branch decision the opener is reached through.
"""
import os
import pathlib
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = pathlib.Path(__file__).resolve().parents[2]
ROUTE = ROOT / "validation/client/src/main/java/org/soutalab/facet/validation/NamedScreenRoute.java"
CLIENT = ROOT / "validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java"

JAVA_DRIVER = """
package org.soutalab.facet.validation;

public class NamedScreenRouteTestDriver {
    private static int failures;

    private static void check(boolean condition, String label) {
        if (!condition) {
            failures++;
            System.out.println("FAIL: " + label);
        }
    }

    public static void main(String[] args) {
        check("xaeromap".equals(NamedScreenRoute.routeKind("xaeromap")), "xaeromap routes to xaeromap");
        check("xaeromap".equals(NamedScreenRoute.routeKind("XaeroMap")), "case does not matter");
        check("xaeromap".equals(NamedScreenRoute.routeKind("XAEROMAP")), "upper case routes to xaeromap");
        check(NamedScreenRoute.isXaeroMap("xaeromap"), "isXaeroMap agrees for the request");
        for (String other : new String[] {"language", "resourcepacks", "mainmenu", "gamemenu",
                "creative", "tooltipmotion", "displaylist", "", "xaeromap2", "xaero"}) {
            check("direct".equals(NamedScreenRoute.routeKind(other)),
                    "existing/other request stays direct: '" + other + "'");
            check(!NamedScreenRoute.isXaeroMap(other), "isXaeroMap false for '" + other + "'");
        }
        check("direct".equals(NamedScreenRoute.routeKind(null)), "null stays direct");
        check(!NamedScreenRoute.isXaeroMap(null), "isXaeroMap false for null");
        if (failures > 0) {
            System.out.println("NamedScreenRouteTestDriver: " + failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("NamedScreenRouteTestDriver: all scenarios PASSED");
    }
}
"""


def find_jdk_tool(name):
    found = shutil.which(name)
    if found:
        return found
    candidates = []
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(Path(java_home) / "bin" / name)
    candidates.append(Path.home() / ".local/opt/jdk25/bin" / name)
    for candidate in candidates:
        if candidate.is_file():
            return str(candidate)
    return None


class TestNamedScreenRoute(unittest.TestCase):
    def test_java_route_scenarios(self):
        javac = find_jdk_tool("javac")
        java = find_jdk_tool("java")
        self.assertIsNotNone(javac, "javac is required to run NamedScreenRoute tests")
        self.assertIsNotNone(java, "java is required to run NamedScreenRoute tests")
        with tempfile.TemporaryDirectory(prefix="facet-xaero-map-route-") as tmp:
            pkg_dir = Path(tmp) / "org/soutalab/facet/validation"
            pkg_dir.mkdir(parents=True)
            shutil.copy2(ROUTE, pkg_dir / "NamedScreenRoute.java")
            driver = pkg_dir / "NamedScreenRouteTestDriver.java"
            driver.write_text(JAVA_DRIVER, encoding="utf-8")
            subprocess.run(
                [javac, "-d", tmp, str(pkg_dir / "NamedScreenRoute.java"), str(driver)],
                check=True,
            )
            result = subprocess.run(
                [java, "-cp", tmp, "org.soutalab.facet.validation.NamedScreenRouteTestDriver"],
                capture_output=True,
                text=True,
            )
            self.assertEqual(
                result.returncode, 0,
                f"Java test driver failed:\nSTDOUT:\n{result.stdout}\nSTDERR:\n{result.stderr}",
            )
            self.assertIn("all scenarios PASSED", result.stdout)

    def test_validation_client_wires_the_route_to_the_reflective_opener(self):
        src = CLIENT.read_text(encoding="utf-8")
        self.assertIn("NamedScreenRoute.isXaeroMap(screenRequest)", src)
        self.assertIn("requested = facet$openXaeroMap(mc);", src)
        self.assertIn('"xaeroMapOpenedVia"', src)
        # The opener must stay reflective: no hard Xaero type may enter the fixture's signatures,
        # or the fixture would fail to load in instances without the mod.
        for line in src.splitlines():
            stripped = line.strip()
            if stripped.startswith("*") or stripped.startswith("//") or "Class.forName" in stripped:
                continue
            self.assertNotIn("xaero.map.gui.GuiMap", stripped.replace(
                '"xaero.map.gui.GuiMap"', ""), f"hard GuiMap reference in: {stripped}")


if __name__ == "__main__":
    unittest.main()
