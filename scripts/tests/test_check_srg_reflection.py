"""Contract tests for scripts/check_srg_reflection.py (#6284).

The code's shape is the contract here (a census of production reflection
name lookups), so these tests drive the checker over synthetic source
trees: each invalid fixture is the Dec 26, 2026 shipped-jar failure in
miniature - a vanilla member reflected by its MCP name only - and must
fail, while the paired/classified forms that resolve in both runtimes
must pass. One test pins the real tree.
"""
import importlib.util
from pathlib import Path
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "check_srg_reflection.py"
spec = importlib.util.spec_from_file_location("check_srg_reflection", SCRIPT)
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)

MAIN = "forge122/src/main/java/example"
FILE = MAIN + "/Probe.java"


def java(body):
    return "package example;\npublic class Probe {\n" + body + "\n}\n"


class SrgReflectionGuardTests(unittest.TestCase):
    def problems(self, files, classified=None):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for relative, text in files.items():
                path = root / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding="utf-8")
            problems, _summary = guard.analyze(root, classified={} if classified is None else classified)
            return problems

    def test_mcp_only_vanilla_field_lookup_fails(self):
        problems = self.problems({FILE: java(
            '    Object f() throws Exception { return MapColor.class.getDeclaredField("colorValue"); }')})
        self.assertEqual(len(problems), 1)
        self.assertIn("colorValue", problems[0])

    def test_mcp_only_vanilla_method_lookup_fails(self):
        problems = self.problems({FILE: java(
            '    Object m() throws Exception { return Particle.class.getMethod("getBrightnessForRender", float.class); }')})
        self.assertEqual(len(problems), 1)
        self.assertIn("getBrightnessForRender", problems[0])

    def test_paired_literal_lookups_pass_and_losing_srg_sibling_fails(self):
        body = ('    Object m(Class<?> type) throws Exception {\n'
                '        try { return type.getMethod("getBrightnessForRender", float.class); }\n'
                '        catch (NoSuchMethodException e) { return type.getMethod("func_189214_a", float.class); }\n'
                '    }')
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test pair",
            "literal": [("getMethod", "getBrightnessForRender"), ("getMethod", "func_189214_a")],
            "pairs": {"getBrightnessForRender": "func_189214_a"},
        }}
        self.assertEqual(self.problems({FILE: java(body)}, classified), [])
        unpaired = body.replace('"func_189214_a"', '"getBrightnessForRender"')
        problems = self.problems({FILE: java(unpaired)}, classified)
        self.assertTrue(any("lost its SRG sibling" in problem for problem in problems), problems)

    def test_variable_resolver_with_pinned_srg_census_passes_and_drift_fails(self):
        body = ('    Object f() throws Exception {\n'
                '        for (String name : new String[]{"quadList", "field_78254_i"}) {\n'
                '            try { return ModelBox.class.getDeclaredField(name); }\n'
                '            catch (NoSuchFieldException ignored) {}\n'
                '        }\n'
                '        return null;\n'
                '    }')
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test resolver",
            "variable": [("getDeclaredField", "name")],
            "srg_literals": ["field_78254_i"],
        }}
        self.assertEqual(self.problems({FILE: java(body)}, classified), [])
        drifted = body.replace(', "field_78254_i"', "")
        problems = self.problems({FILE: java(drifted)}, classified)
        self.assertTrue(any("SRG spelling census drifted" in problem for problem in problems), problems)

    def test_unclassified_variable_and_concatenated_lookups_fail(self):
        variable = self.problems({FILE: java(
            '    Object f(String name) throws Exception { return MapColor.class.getDeclaredField(name); }')})
        self.assertEqual(len(variable), 1)
        concatenated = self.problems({FILE: java(
            '    Object f() throws Exception { return MapColor.class.getDeclaredField("color" + "Value"); }')})
        self.assertEqual(len(concatenated), 1)

    def test_srg_only_classified_passes_but_srg_in_mod_file_fails(self):
        body = '    Object f() throws Exception { return MapColor.class.getDeclaredField("field_76291_p"); }'
        srg_only = {FILE: {"category": "srg-only", "reason": "shipped-jar probe",
                           "literal": [("getDeclaredField", "field_76291_p")]}}
        self.assertEqual(self.problems({FILE: java(body)}, srg_only), [])
        mod = {FILE: {"category": "mod", "reason": "wrong category",
                      "literal": [("getDeclaredField", "field_76291_p")]}}
        problems = self.problems({FILE: java(body)}, mod)
        self.assertTrue(any("reclassify" in problem for problem in problems), problems)

    def test_getname_literal_disguise_fails_and_classified_class_name_passes(self):
        body = ('    boolean f(java.lang.reflect.Field field) {\n'
                '        return field.getName().equals("colorValue");\n'
                '    }')
        self.assertEqual(len(self.problems({FILE: java(body)})), 1)
        class_name = body.replace('"colorValue"', '"team.chisel.ctm.client.model.ModelCTM"')
        classified = {FILE: {"category": "mod", "reason": "CTM class name",
                             "getname_literal": [("equals", "team.chisel.ctm.client.model.ModelCTM")]}}
        self.assertEqual(self.problems({FILE: java(class_name)}, classified), [])

    def test_name_agnostic_iteration_passes(self):
        body = ('    int f() { int n = 0;\n'
                '        for (java.lang.reflect.Field field : MapColor.class.getDeclaredFields()) { n++; }\n'
                '        return n;\n'
                '    }')
        self.assertEqual(self.problems({FILE: java(body)}), [])

    def test_handle_lookups_are_checked(self):
        body = ('    Object f(java.lang.invoke.MethodHandles.Lookup lookup) throws Exception {\n'
                '        return lookup.findGetter(MapColor.class, "colorValue", int.class);\n'
                '    }')
        self.assertEqual(len(self.problems({FILE: java(body)})), 1)
        var_handle = body.replace(
            'lookup.findGetter(MapColor.class, "colorValue", int.class)',
            'lookup.findStaticVarHandle(Config.class, "disableCTM", boolean.class)')
        classified = {FILE: {"category": "mod", "reason": "CTM config",
                             "literal": [("findStaticVarHandle", "disableCTM")]}}
        self.assertEqual(self.problems({FILE: java(var_handle)}, classified), [])

    def test_forname_does_not_excuse_mcp_only_member(self):
        body = ('    Object f() throws Exception {\n'
                '        return Class.forName("net.minecraft.block.material.MapColor")\n'
                '                .getDeclaredField("colorValue");\n'
                '    }')
        self.assertEqual(len(self.problems({FILE: java(body)})), 1)

    def test_asm_mixin_annotation_test_tree_and_mentions_are_not_sites(self):
        files = {
            FILE: java(
                '    // MapColor.class.getDeclaredField("colorValue") in a comment is prose.\n'
                '    String text = "call getDeclaredField(\\"colorValue\\") here";\n'
                '    void visit(Object mv) { mv.toString(); }\n'
                '    @Accessor("colorValue") abstract int colorValue();'),
            "forge122/src/test/java/example/ProbeTest.java": java(
                '    Object f() throws Exception { return MapColor.class.getDeclaredField("colorValue"); }'),
        }
        self.assertEqual(self.problems(files), [])

    def test_stale_census_entry_fails(self):
        classified = {FILE: {"category": "mod", "reason": "gone",
                             "literal": [("getField", "lights")]}}
        problems = self.problems({FILE: java("    int f() { return 1; }")}, classified)
        self.assertTrue(any("stale census" in problem for problem in problems), problems)

    def test_malformed_source_fails_loudly(self):
        problems = self.problems({FILE: java("    /* never closed")})
        self.assertTrue(any("unterminated block comment" in problem for problem in problems), problems)
        problems = self.problems({FILE: 'package example;\npublic class Probe { String s = "open; }\n'})
        self.assertTrue(any("unterminated string" in problem for problem in problems), problems)

    def test_real_tree_matches_classified_census(self):
        self.assertEqual(guard.check(), [])


if __name__ == "__main__":
    unittest.main()
