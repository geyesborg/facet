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
 * Pins the POSITION family's alpha test to the function the game set (#1822).
 * <p>
 * The push form ({@code immediate_position.frag}) hard-coded {@code v_Color.a < u_AlphaRef} - GEQUAL with
 * no disabled guard, so even a disabled test discarded below the reference - and its records twin
 * ({@code immediate_position_records.frag}) did the same against {@code v_Matte.x}, although the push
 * writer already puts the GL selector at offset 100 for every group and the record store copies that
 * block whole. The fix declares the selector at push offset 100 and evaluates it in the push fragment,
 * and forwards the record's {@code u_TexPad.y} as a flat varying at location 5 from all three vertex
 * stages that pair with the records fragment (unlit records, lit records, lit bindless array). A
 * negative reference still skips the test, as the old comparison never discarded on one.
 * <p>
 * The comparison table is GLSL with no device-free Java seat, so this is a source contract (code shape
 * is the contract, per AGENTS.md): the test extracts each {@code facetAlphaPass} branch from the shipped
 * shaders and evaluates it against the GL truth table, pins the selector plumbing, and compiles the
 * six changed shaders through the production compiler.
 */
class PositionAlphaFuncSelectorContractTest {

    private static final String GUARD_PUSH = "if (facet.u_AlphaRef >= 0.0 && alphaFunc != 0"
            + " && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef))";
    private static final String GUARD_RECORDS = "if (v_Matte.x >= 0.0 && alphaFunc != 0"
            + " && !facetAlphaPass(alphaFunc, colour.a, v_Matte.x))";

    /** The three vertex stages VulkanImmediateTextureRecordsPipeline pairs with immediate_position_records.frag. */
    private static final String[] RECORDS_VERTICES = {
            "immediate_position_records.vert",
            "immediate_position_normal_lit_records.vert",
            "immediate_position_normal_lit_array.vert",
    };

    @Test
    void thePushFormEvaluatesTheSelectorAtOffset100() throws IOException {
        String fragment = Files.readString(findShader("immediate_position.frag"));
        assertTrue(fragment.contains("layout(offset = 100) float u_AlphaFunc;"),
                "the selector is declared at push offset 100");
        assertTrue(fragment.contains("int alphaFunc = int(facet.u_AlphaFunc + 0.5);"),
                "the selector comes from push offset 100");
        assertTrue(fragment.contains(GUARD_PUSH),
                "0 (test disabled) and a negative reference skip the comparison; anything else is evaluated");
        assertFalse(fragment.contains("v_Color.a < facet.u_AlphaRef"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void everyRecordsVertexForwardsTheRecordSelector() throws IOException {
        for (String name : RECORDS_VERTICES) {
            String vertex = Files.readString(findShader(name));
            assertTrue(vertex.contains("layout(location = 5) flat out float v_AlphaFunc;"),
                    name + " emits the selector at location 5");
            assertTrue(vertex.contains("v_AlphaFunc = record.u_TexPad.y;"),
                    name + " takes the selector from the record's u_TexPad.y (offset 100)");
            assertTrue(vertex.contains("layout(location = 2) flat out vec4 v_Matte;")
                            && vertex.contains("layout(location = 4) flat out vec4 v_FogParams;"),
                    name + " keeps the existing varyings at their locations");
        }
    }

    @Test
    void theRecordsTwinEvaluatesTheForwardedSelector() throws IOException {
        String fragment = Files.readString(findShader("immediate_position_records.frag"));
        assertTrue(fragment.contains("layout(location = 5) flat in float v_AlphaFunc;"),
                "the records fragment consumes the selector at location 5");
        assertTrue(fragment.contains("int alphaFunc = int(v_AlphaFunc + 0.5);"),
                "the records fragment decodes the forwarded selector");
        assertTrue(fragment.contains(GUARD_RECORDS),
                "0 (test disabled) and a negative reference skip the comparison; anything else is evaluated");
        assertFalse(fragment.contains("v_Color.a < v_Matte.x"),
                "the hard-coded GEQUAL discard is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void thePositionAlphaShadersCompile() throws IOException {
        compile("immediate_position.frag", false);
        int[] recordsFragment = compile("immediate_position_records.frag", false);
        assertTrue(hasLocation(recordsFragment, 5), "records fragment SPIR-V decorates location 5");
        // The opaque twin declares location 5 unused (no alpha test there) so the vertex output is
        // consumed; the compiler strips the unused input from SPIR-V, so pin the source declaration.
        String opaque = Files.readString(findShader("immediate_position_records_opaque.frag"));
        assertTrue(opaque.contains("layout(location = 5) flat in float v_AlphaFunc;"),
                "opaque fragment declares location 5 so the vertex output is consumed");
        compile("immediate_position_records_opaque.frag", false);
        for (String name : RECORDS_VERTICES) {
            int[] vertex = compile(name, true);
            assertTrue(hasLocation(vertex, 5), name + " SPIR-V decorates location 5");
        }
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
