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
 * Pins the particle family's alpha test to the function the game set.
 * <p>
 * BH-03 wired the alpha-function selector (push offset 100, record {@code u_TexPad.y}) into
 * {@code immediate_tex_color}, but the particle twins kept hard-coding
 * {@code v_AlphaRef > 0.0 && colour.a < v_AlphaRef} - GEQUAL, with a disabled test conflated with a
 * reference of 0 - whatever {@code glAlphaFunc} said: GREATER kept fragments exactly at the reference, a
 * reference of 0 kept alpha-0 fragments, and NEVER/LESS/EQUAL/LEQUAL/NOTEQUAL were all drawn as GEQUAL.
 * The fix forwards the selector from the record in both vertex stages (records location 4, bindless-array
 * location 6) and evaluates it in both fragment stages.
 * <p>
 * The comparison table is GLSL with no device-free Java seat, so this is a source contract (code shape
 * is the contract, per AGENTS.md): the test extracts each {@code facetAlphaPass} branch from the shipped
 * shaders and evaluates it against the GL truth table, pins the selector plumbing, and compiles the
 * four shaders through the production compiler.
 */
class ParticleAlphaFuncSelectorContractTest {

    @Test
    void theParticleRecordsTwinForwardsAndEvaluatesTheRecordSelector() throws IOException {
        String vertex = Files.readString(findShader("immediate_particle_records.vert"));
        assertTrue(vertex.contains("layout(location = 4) flat out float v_AlphaFunc;"),
                "the records vertex emits the selector at location 4");
        assertTrue(vertex.contains("v_AlphaFunc = record.u_TexPad.y;"),
                "the selector comes from the record's u_TexPad.y (offset 100)");
        String fragment = Files.readString(findShader("immediate_particle_records.frag"));
        assertTrue(fragment.contains("layout(location = 4) flat in float v_AlphaFunc;"),
                "the records fragment consumes the selector at location 4");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaRef))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertFalse(fragment.contains("colour.a < v_AlphaRef"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void theParticleArrayTwinForwardsAndEvaluatesTheRecordSelector() throws IOException {
        String vertex = Files.readString(findShader("immediate_particle_array.vert"));
        assertTrue(vertex.contains("layout(location = 6) flat out float v_AlphaFunc;"),
                "the array vertex emits the selector at location 6");
        assertTrue(vertex.contains("v_AlphaFunc = record.u_TexPad.y;"),
                "the selector comes from the record's u_TexPad.y (offset 100)");
        String fragment = Files.readString(findShader("immediate_particle_array.frag"));
        assertTrue(fragment.contains("layout(location = 6) flat in float v_AlphaFunc;"),
                "the array fragment consumes the selector at location 6");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaRef))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertFalse(fragment.contains("colour.a < v_AlphaRef"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void theParticleAlphaShadersCompile() throws IOException {
        compile("immediate_particle_records.frag", false);
        compile("immediate_particle_array.frag", false);
        int[] recordsVertex = compile("immediate_particle_records.vert", true);
        assertTrue(hasLocation(recordsVertex, 4), "records vertex SPIR-V decorates location 4");
        int[] arrayVertex = compile("immediate_particle_array.vert", true);
        assertTrue(hasLocation(arrayVertex, 6), "array vertex SPIR-V decorates location 6");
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
