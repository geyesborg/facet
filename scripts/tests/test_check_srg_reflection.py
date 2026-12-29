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
            "paired_literals": ["quadList"],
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

    def test_getname_reversed_variable_and_objects_forms_fail(self):
        # Souta's three bypass spellings on #7099, plus the mirror of
        # the Objects.equals form: each is member matching by MCP name.
        bodies = [
            '    boolean f(java.lang.reflect.Field field) {'
            ' return "colorValue".equals(field.getName()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' String n = field.getName(); return n.equals("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return java.util.Objects.equals(field.getName(), "colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return java.util.Objects.equals("colorValue", field.getName()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' String n = field.getName(); return "colorValue".equals(n); }',
        ]
        for body in bodies:
            problems = self.problems({FILE: java(body)})
            self.assertEqual(len(problems), 1, body)
            self.assertIn("colorValue", problems[0])

    def test_uppercase_and_underscore_srg_names_are_recognised(self):
        # Real SRG suffixes carry uppercase and trailing underscores
        # (field_151447_Z, func_179094_E); they are SRG proof, and an
        # SRG lookup in a mod-classified file is still refused.
        body = ('    Object f() throws Exception {'
                ' return MapColor.class.getDeclaredField("field_151447_Z"); }')
        srg_only = {FILE: {"category": "srg-only", "reason": "shipped-jar probe",
                           "literal": [("getDeclaredField", "field_151447_Z")]}}
        self.assertEqual(self.problems({FILE: java(body)}, srg_only), [])
        mod = {FILE: {"category": "mod", "reason": "wrong category",
                      "literal": [("getDeclaredField", "field_151447_Z")]}}
        problems = self.problems({FILE: java(body)}, mod)
        self.assertTrue(any("reclassify" in problem for problem in problems), problems)

    def test_vanilla_paired_without_srg_proof_fails(self):
        body = ('    Object f() throws Exception {'
                ' return MapColor.class.getDeclaredField("colorValue"); }')
        classified = {FILE: {"category": "vanilla-paired", "reason": "no proof",
                             "literal": [("getDeclaredField", "colorValue")]}}
        problems = self.problems({FILE: java(body)}, classified)
        self.assertTrue(any("no SRG proof" in problem for problem in problems), problems)

    def test_srg_spelling_in_unrelated_string_is_not_proof(self):
        # The SRG spelling survives only in a log string while the
        # resolver pair lost it: tied census must drift, not pass.
        body = ('    Object f() throws Exception {\n'
                '        System.out.println("field_78254_i");\n'
                '        for (String name : new String[]{"quadList", "quadList"}) {\n'
                '            try { return ModelBox.class.getDeclaredField(name); }\n'
                '            catch (NoSuchFieldException ignored) {}\n'
                '        }\n'
                '        return null;\n'
                '    }')
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test resolver",
            "variable": [("getDeclaredField", "name")],
            "srg_literals": ["field_78254_i"],
            "paired_literals": ["quadList"],
        }}
        problems = self.problems({FILE: java(body)}, classified)
        self.assertTrue(any("census drifted" in problem for problem in problems), problems)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)

    def test_resolver_call_with_mcp_name_twice_fails(self):
        body = ('    Object f() throws Exception {'
                ' return findField(MapColor.class, "colorValue", "colorValue"); }'
                '    Object findField(Class<?> type, String srg, String mcp)'
                ' throws Exception { return type.getDeclaredField(srg); }')
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test resolver",
            "variable": [("getDeclaredField", "srg")],
            "srg_literals": ["field_76291_p"],
            "paired_literals": ["colorValue"],
        }}
        problems = self.problems({FILE: java(body)}, classified)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)

    def test_new_table_entry_without_srg_sibling_fails(self):
        body = ('    static final java.util.Map<String, java.util.List<String>> PARTS ='
                ' java.util.Map.ofEntries('
                ' java.util.Map.entry("bipedHead", java.util.List.of("field_78116_c")),'
                ' java.util.Map.entry("newPart", java.util.List.of("bipedTail")));'
                '    Object f(String name) throws Exception {'
                ' return ModelBiped.class.getDeclaredField(name); }')
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test table",
            "variable": [("getDeclaredField", "name")],
            "srg_literals": ["field_78116_c"],
            "paired_literals": ["bipedHead"],
        }}
        problems = self.problems({FILE: java(body)}, classified)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)

    def test_harness_tree_is_scanned(self):
        files = {
            FILE: java("    int f() { return 1; }"),
            "facet-core/src/harness/java/example/HarnessProbe.java": java(
                '    Object f() throws Exception {'
                ' return MapColor.class.getDeclaredField("colorValue"); }'),
        }
        problems = self.problems(files)
        self.assertEqual(len(problems), 1)
        self.assertIn("facet-core/src/harness", problems[0])

    def test_text_block_keeps_later_line_numbers_true(self):
        body = ('    String text = """\n'
                '        shader source\n'
                '        """;\n'
                '    Object f() throws Exception {'
                ' return MapColor.class.getDeclaredField("colorValue"); }')
        problems = self.problems({FILE: java(body)})
        self.assertEqual(len(problems), 1)
        # package(1) class(2) text-block lines(3-5) lookup(6)
        self.assertIn(":6:", problems[0])

    def test_constant_and_expression_receivers_fail(self):
        # Souta's delta-review bypasses on #7099: the compared spelling
        # hides behind a constant, a literal local, or a wider receiver
        # expression instead of a literal.
        bodies = [
            '    private static final String MCP = "colorValue";'
            '    boolean f(java.lang.reflect.Field field) {'
            ' return MCP.equals(field.getName()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' String mcp = "colorValue"; return mcp.equals(field.getName()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return ProgramId.Water.getSourceName().equals(field.getName()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return name.equals(field.getName()); }',
        ]
        for body in bodies:
            problems = self.problems({FILE: java(body)})
            self.assertEqual(len(problems), 1, body)
        self.assertIn("colorValue", self.problems({FILE: java(bodies[0])})[0])
        self.assertIn("colorValue", self.problems({FILE: java(bodies[1])})[0])
        self.assertIn("ProgramId.Water.getSourceName()",
                      self.problems({FILE: java(bodies[2])})[0])

    def test_constant_lookup_and_reassignment(self):
        body = ('    private static final String MCP = "colorValue";'
                '    Object f() throws Exception {'
                ' return MapColor.class.getDeclaredField(MCP); }')
        problems = self.problems({FILE: java(body)})
        self.assertEqual(len(problems), 1)
        self.assertIn("colorValue", problems[0])
        # A literal local reassigned from a non-literal no longer
        # resolves: the site is pinned by expression, not by value.
        reassigned = ('    boolean f(java.lang.reflect.Field field, String other) {'
                      ' String mcp = "colorValue"; mcp = other;'
                      ' return mcp.equals(field.getName()); }')
        problems = self.problems({FILE: java(reassigned)})
        self.assertEqual(len(problems), 1)
        self.assertIn("'mcp'", problems[0])

    def test_static_imported_and_method_reference_equals_fail(self):
        bodies = [
            '    boolean f(java.lang.reflect.Field field) {'
            ' return equals(field.getName(), "colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return equals("colorValue", field.getName()); }',
            '    Object f() { java.util.function.Predicate<String> p ='
            ' "colorValue"::equals; return p; }',
            '    private static final String MCP = "colorValue";'
            '    Object f() { java.util.function.Predicate<String> p ='
            ' MCP::equals; return p; }',
            '    Object f() { java.util.function.BiPredicate<String, String> p ='
            ' String::equals; return p; }',
            '    boolean f(java.lang.reflect.Field field,'
            ' java.util.List<String> names) {'
            ' return names.stream().anyMatch(field.getName()::equals); }',
        ]
        for body in bodies:
            problems = self.problems({FILE: java(body)})
            self.assertEqual(len(problems), 1, body)
        # A named type's ::equals cannot compare a member name.
        vector = ('    Object f() { java.util.function.BiPredicate<Object, Object> p ='
                  ' Vector2f::equals; return p; }')
        self.assertEqual(self.problems({FILE: java(vector)}), [])

    def _paired(self, body, **extra):
        classified = {FILE: {
            "category": "vanilla-paired", "reason": "test resolver",
            "variable": [("getDeclaredField", "name")],
            "srg_literals": ["field_78254_i"],
            "paired_literals": ["quadList"],
            **extra,
        }}
        return self.problems({FILE: java(body)}, classified)

    def test_single_literal_row_is_not_rescued_by_dead_pairing(self):
        # The live row carries only the MCP spelling; a dead
        # getString pair elsewhere in the file is neither a pairing
        # unit nor proof.
        body = ('    String dead() { return getString("quadList", "field_78254_i"); }'
                '    Object f() throws Exception {'
                ' for (String name : new String[]{"quadList"}) {'
                ' return ModelBox.class.getDeclaredField(name); } return null; }')
        problems = self._paired(body)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)

    def test_map_of_and_list_of_pairing_units(self):
        lookup = ('    Object f(String name) throws Exception {'
                  ' return ModelBox.class.getDeclaredField(name); }')
        self.assertEqual(self._paired(
            '    static final java.util.Map<String, String> PAIR ='
            ' java.util.Map.of("quadList", "field_78254_i");' + lookup), [])
        self.assertEqual(self._paired(
            '    static final java.util.List<String> PAIR ='
            ' java.util.List.of("quadList", "field_78254_i");' + lookup), [])
        # An SRG spelling in a later Map.of pair does not pair the first.
        problems = self._paired(
            '    static final java.util.Map<String, String> PAIRS ='
            ' java.util.Map.of("quadList", "quadList", "other", "field_78254_i");'
            + lookup)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)
        problems = self._paired(
            '    static final java.util.List<String> ROW ='
            ' java.util.List.of("quadList");' + lookup)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)

    def test_generic_two_string_calls_are_not_pairing_units(self):
        body = ('    String g(java.util.Properties properties,'
                ' java.util.Map<String, String> map) {'
                ' return properties.getProperty("facet.cem", "default")'
                ' + map.getOrDefault("k", "v"); }'
                '    Object f() throws Exception {'
                ' for (String name : new String[]{"quadList", "field_78254_i"}) {'
                ' return ModelBox.class.getDeclaredField(name); } return null; }')
        self.assertEqual(self._paired(body), [])

    def test_constant_row_and_nested_rows_are_units(self):
        lookup = ('    Object f(String name) throws Exception {'
                  ' return ModelBox.class.getDeclaredField(name); }')
        problems = self._paired(
            '    private static final String MCP = "quadList";'
            '    Object g() throws Exception {'
            ' for (String name : new String[]{MCP}) {'
            ' return ModelBox.class.getDeclaredField(name); } return null; }')
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)
        # An SRG spelling in one nested row does not pair its sibling.
        problems = self._paired(
            '    static final String[][] ROWS ='
            ' {{"quadList", "field_78254_i"}, {"displayList"}};' + lookup)
        self.assertTrue(any("displayList" in problem for problem in problems), problems)

    def test_allowed_unpaired_pin_and_stale_pin(self):
        body = ('    Object f() throws Exception {'
                ' for (String name : new String[]{"quadList", "field_78254_i"}) {'
                ' return ModelBox.class.getDeclaredField(name); } return null; }'
                '    static final String[] LABELS = {"default"};')
        self.assertEqual(self._paired(body, allowed_unpaired=[("default",)]), [])
        problems = self._paired(body)
        self.assertTrue(any("no SRG sibling" in problem for problem in problems), problems)
        problems = self._paired(body.replace('{"default"}', '{"other"}'),
                                allowed_unpaired=[("default",)])
        self.assertTrue(any("allowed_unpaired" in problem for problem in problems), problems)

    def test_chained_wrapped_and_concatenated_getname_receivers_fail(self):
        # Souta's chained-getName bypasses on #7424: the member name
        # reaches the comparison through a derived receiver or argument
        # expression, never as the direct f.getName().equals(...) chain.
        bodies = [
            '    boolean f(java.lang.reflect.Field field) {'
            ' return field.getName().trim().equals("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return String.valueOf(field.getName()).equals("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return ("pre" + field.getName()).endsWith("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return field.getName().toLowerCase().equalsIgnoreCase("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return (field.getName()).startsWith("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return "colorValue".equals(field.getName().trim()); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return java.util.Objects.equals(field.getName().trim(), "colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' String n = field.getName(); return n.trim().equals("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' String n = field.getName(); String m = n.trim();'
            ' return m.equals("colorValue"); }',
        ]
        for body in bodies:
            problems = self.problems({FILE: java(body)})
            self.assertEqual(len(problems), 1, body)
            self.assertIn("colorValue", problems[0], body)
        # A derived ::equals receiver is a site in its own right.
        method_ref = ('    Object f(java.lang.reflect.Field field,'
                      ' java.util.List<String> names) {'
                      ' return names.stream().anyMatch(field.getName().trim()::equals); }')
        problems = self.problems({FILE: java(method_ref)})
        self.assertEqual(len(problems), 1, problems)

    def test_identity_comparison_against_getname_fails(self):
        bodies = [
            '    boolean f(java.lang.reflect.Field field) {'
            ' return field.getName() == "colorValue"; }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return "colorValue" != field.getName().trim(); }',
            '    boolean f(java.lang.reflect.Field field, String other) {'
            ' String n = field.getName(); return n == other; }',
        ]
        for body in bodies:
            problems = self.problems({FILE: java(body)})
            self.assertEqual(len(problems), 1, body)
        self.assertIn("colorValue", self.problems({FILE: java(bodies[0])})[0])

    def test_unrelated_and_non_name_comparisons_are_not_sites(self):
        # Negative controls: no getName() result reaches these
        # comparisons, or it reaches them only as a null/length check,
        # so none is member matching by spelling.
        bodies = [
            '    boolean f(String label) { return label.equals("colorValue"); }',
            '    boolean f(Widget widget) {'
            ' return widget.getLabel().trim().equals("colorValue"); }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return field.getName() != null; }',
            '    boolean f(java.lang.reflect.Field field) {'
            ' return field.getName().length() == 10; }',
            '    boolean f(java.lang.reflect.Field field, int count) {'
            ' return field.getName().length() == count; }',
            '    boolean f(String label, String other) { return label == other; }',
        ]
        for body in bodies:
            self.assertEqual(self.problems({FILE: java(body)}), [], body)
        # A non-reflection getName() comparison is still recorded, but
        # classifies cleanly as not-reflection rather than failing.
        zip_entry = ('    boolean f(java.util.zip.ZipEntry entry) {'
                     ' return entry.getName().trim().endsWith("/"); }')
        classified = {FILE: {"category": "not-reflection",
                             "reason": "ZipEntry.getName comparison",
                             "getname_literal": [("endsWith", "/")]}}
        self.assertEqual(self.problems({FILE: java(zip_entry)}, classified), [])

    def test_real_tree_matches_classified_census(self):
        self.assertEqual(guard.check(), [])


if __name__ == "__main__":
    unittest.main()
