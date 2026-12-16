package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Pins the POSITION_TEX family's alpha test to the function the game set (#1822).
 * <p>
 * BH-03 wired the alpha-function selector (push offset 100, record {@code u_TexPad.y}) into
 * {@code immediate_tex_color}, but the POSITION_TEX fragment and its record twins kept hard-coding
 * {@code alphaRef > 0.0 && colour.a < alphaRef} on the non-combine branch - GEQUAL, with a disabled test
 * conflated with a reference of 0 - whatever {@code glAlphaFunc} said. The fix declares the selector at
 * offset 100 in both push stages, forwards it from the record in all four vertex stages that feed the
 * record fragments (records and normal-lit records at location 7, array and normal-lit array at location
 * 8), and evaluates it in the three fragment stages. The combine branch (negative reference) keeps its
 * GREATER test on the displaced reference.
 * <p>
 * The comparison table is GLSL with no device-free Java seat, so this is a source contract (code shape
 * is the contract, per AGENTS.md): the test extracts each {@code facetAlphaPass} branch from the shipped
 * shaders and evaluates it against the GL truth table, pins the selector plumbing, and compiles the
 * shaders through the production compiler.
 */
class PositionTexAlphaFuncSelectorContractTest {

    @Test
    void thePushFormEvaluatesThePushSelector() throws IOException {
        String vertex = Files.readString(findShader("immediate_position_tex.vert"));
        assertTrue(vertex.contains("layout(offset = 100) float u_AlphaFunc;"),
                "the vertex stage declares offset 100 so both stages describe the same block");
        String fragment = Files.readString(findShader("immediate_position_tex.frag"));
        assertTrue(fragment.contains("layout(offset = 100) float u_AlphaFunc;"),
                "the fragment stage declares the selector at offset 100");
        assertTrue(fragment.contains("int alphaFunc = int(facet.u_AlphaFunc + 0.5);"),
                "the pushed float is rounded to the GL enum");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertTrue(fragment.contains(
                        "if (facet.u_CombineAlphaRef > 0.0 && colour.a <= facet.u_CombineAlphaRef)"),
                "the combine branch keeps its GREATER test on the displaced reference");
        assertFalse(fragment.contains("colour.a < facet.u_AlphaRef"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void theRecordsTwinForwardsAndEvaluatesTheRecordSelector() throws IOException {
        assertRecordVertex("immediate_position_tex_records.vert", 7);
        assertRecordVertex("immediate_position_tex_normal_lit_records.vert", 7);
        assertRecordFragment("immediate_position_tex_records.frag", 7);
    }

    @Test
    void theArrayTwinForwardsAndEvaluatesTheRecordSelector() throws IOException {
        assertRecordVertex("immediate_position_tex_array.vert", 8);
        assertRecordVertex("immediate_position_tex_normal_lit_array.vert", 8);
        assertRecordFragment("immediate_position_tex_array.frag", 8);
    }

    @Test
    void thePositionTexAlphaShadersCompile() throws IOException {
        compile("immediate_position_tex.vert", true);
        compile("immediate_position_tex.frag", false);
        compile("immediate_position_tex_records.frag", false);
        compile("immediate_position_tex_array.frag", false);
        compile("immediate_position_tex_array_opaque.frag", false);
        assertTrue(hasLocation(compile("immediate_position_tex_records.vert", true), 7),
                "records vertex SPIR-V decorates location 7");
        assertTrue(hasLocation(compile("immediate_position_tex_normal_lit_records.vert", true), 7),
                "normal-lit records vertex SPIR-V decorates location 7");
        assertTrue(hasLocation(compile("immediate_position_tex_array.vert", true), 8),
                "array vertex SPIR-V decorates location 8");
        assertTrue(hasLocation(compile("immediate_position_tex_normal_lit_array.vert", true), 8),
                "normal-lit array vertex SPIR-V decorates location 8");
    }

    private static void assertRecordVertex(String vertexName, int location) throws IOException {
        String vertex = Files.readString(findShader(vertexName));
        assertTrue(vertex.contains("layout(location = " + location + ") flat out float v_AlphaFunc;"),
                vertexName + " emits the selector at location " + location);
        assertTrue(vertex.contains("v_AlphaFunc = record.u_TexPad.y;"),
                vertexName + ": the selector comes from the record's u_TexPad.y (offset 100)");
    }

    private static void assertRecordFragment(String fragmentName, int location) throws IOException {
        String fragment = Files.readString(findShader(fragmentName));
        assertTrue(fragment.contains("layout(location = " + location + ") flat in float v_AlphaFunc;"),
                fragmentName + " consumes the selector at location " + location);
        assertTrue(fragment.contains("int alphaFunc = int(v_AlphaFunc + 0.5);"),
                "the forwarded float is rounded to the GL enum");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_Matte.x))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertTrue(fragment.contains("if (v_CombineAlphaRef > 0.0 && colour.a <= v_CombineAlphaRef)"),
                "the combine branch keeps its GREATER test on the displaced reference");
        assertFalse(fragment.contains("colour.a < v_Matte.x"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    /** Evaluates the extracted GLSL branches against GL's alpha-function truth table. */
    private static void assertAlphaTruthTable(String fragment) {
        Map<Integer, String> branches = new HashMap<>();
        Matcher matcher = Pattern.compile(
                "if \\(func == (0x[0-9A-Fa-f]+)\\) return ([^;]+);").matcher(fragment);
        while (matcher.find()) {
            branches.put(Integer.decode(matcher.group(1)), matcher.group(2).trim());
        }
        assertEquals(7, branches.size(), "NEVER..GEQUAL each have a branch; ALWAYS is the fallthrough");
        assertTrue(fragment.contains("return true;                                    // GL_ALWAYS"),
                "ALWAYS (and any unknown enum) passes");
        // func, alpha, reference, expected pass - including the seats the GEQUAL hard-code got wrong:
        // GREATER at the reference, and GREATER with reference 0 at alpha 0.
        Object[][] cases = {
                {0x0200, 0.5f, 0.1f, false}, {0x0200, 0.0f, 0.0f, false},
                {0x0201, 0.05f, 0.1f, true}, {0x0201, 0.1f, 0.1f, false},
                {0x0202, 0.1f, 0.1f, true}, {0x0202, 0.5f, 0.1f, false},
                {0x0203, 0.1f, 0.1f, true}, {0x0203, 0.5f, 0.1f, false},
                {0x0204, 0.1f, 0.1f, false}, {0x0204, 0.5f, 0.1f, true},
                {0x0204, 0.0f, 0.0f, false}, {0x0204, 0.5f, 0.0f, true},
                {0x0205, 0.5f, 0.1f, true}, {0x0205, 0.1f, 0.1f, false},
                {0x0206, 0.1f, 0.1f, true}, {0x0206, 0.05f, 0.1f, false},
        };
        for (Object[] c : cases) {
            int func = (Integer) c[0];
            float alpha = (Float) c[1];
            float reference = (Float) c[2];
            boolean expected = (Boolean) c[3];
            assertEquals(expected, evaluate(branches.get(func), alpha, reference),
                    "func 0x" + Integer.toHexString(func) + " alpha " + alpha + " ref " + reference);
        }
    }

    private static boolean evaluate(String expression, float alpha, float reference) {
        // Spec-exact RGBA8 form (#1822): both sides quantise round(clamp(f) * 255).
        float qa = Math.round(Math.max(0.0f, Math.min(1.0f, alpha)) * 255.0f);
        float qr = Math.round(Math.max(0.0f, Math.min(1.0f, reference)) * 255.0f);
        return switch (expression) {
            case "false" -> false;
            case "qa < qr" -> qa < qr;
            case "qa == qr" -> qa == qr;
            case "qa <= qr" -> qa <= qr;
            case "qa > qr" -> qa > qr;
            case "qa != qr" -> qa != qr;
            case "qa >= qr" -> qa >= qr;
            default -> throw new AssertionError("unrecognised GLSL branch: " + expression);
        };
    }

    /** Compiles one shipped shader through the production compiler and checks the module shape. */
    private static int[] compile(String name, boolean vertex) throws IOException {
        String source = Files.readString(findShader(name));
        byte[] spirv = org.soutalab.facet.vulkan.shader.ModShaderCompiler.compile(source, vertex);
        assertTrue(spirv.length >= 20 && spirv.length % 4 == 0,
                name + " compiles to a whole-word SPIR-V module");
        int[] words = new int[spirv.length / 4];
        java.nio.ByteBuffer.wrap(spirv).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .asIntBuffer().get(words);
        assertEquals(0x07230203, words[0], name + " SPIR-V magic");
        return words;
    }

    /** {@return whether the module carries an OpDecorate Location decoration of {@code location}}. */
    private static boolean hasLocation(int[] words, int location) {
        int pos = 5;
        while (pos < words.length) {
            int count = (words[pos] >>> 16) & 0xFFFF;
            int opcode = words[pos] & 0xFFFF;
            if (count == 0) {
                return false;
            }
            if (opcode == 71 && count >= 4 && words[pos + 2] == 30 && words[pos + 3] == location) {
                return true;
            }
            pos += count;
        }
        return false;
    }

    private static Path findShader(String name) throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && dir != null; depth++) {
            Path candidate = dir.resolve("src/main/shaders").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            candidate = dir.resolve("facet-vulkan/src/main/shaders").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IOException("shader not found from " + System.getProperty("user.dir") + ": " + name);
    }
}
