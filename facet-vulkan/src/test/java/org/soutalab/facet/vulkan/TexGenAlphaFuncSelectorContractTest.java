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
 * Pins the texgen family's alpha test and combine to the state the game set (#1822 seat 29).
 * <p>
 * Every other immediate family evaluates the alpha-function selector at push/record offset
 * 100 and the combine's displaced reference at 104, but the texgen rows occupy 64..111, so
 * both slots are overwritten before the fragment stage could read them - and the texgen
 * fragment stages applied neither the alpha test nor the combine mix at all ("vanilla's
 * texgen users draw with the alpha test off"). A mod drawing texgen geometry under
 * {@code GL_ALPHA_TEST} or a texture-env combine therefore got no discard and no mix,
 * silently. The fix carries the selector and the displaced reference in the record pad at
 * 244/248 - free for this family, whose layout carries no normal, so the lit fog block that
 * owns 224..255 for normal-carrying layouts never writes there, and the unit-1 tint ends at
 * its 240 flag - written by the push writer for texgen groups, forwarded as flat varyings in
 * the records/array forms, and evaluated with the quantised {@code facetAlphaPass} plus the
 * combine branch in all three fragment forms. Selector 0 (test disabled, the vanilla end
 * portal/gateway case) discards nothing, so the common path is unchanged.
 * <p>
 * The comparison table is GLSL with no device-free Java seat, so this is a source contract
 * (code shape is the contract, per AGENTS.md): it extracts each {@code facetAlphaPass}
 * branch and evaluates it against the quantised GL truth table, pins the selector plumbing
 * and the writer slots, and compiles the shaders through the production compiler.
 */
class TexGenAlphaFuncSelectorContractTest {

    @Test
    void thePushFormEvaluatesThePadSelector() throws IOException {
        String vertex = Files.readString(findShader("immediate_texgen.vert"));
        assertTrue(vertex.contains("layout(offset = 244) float u_TexGenAlphaFunc;"),
                "the vertex stage declares offset 244 so both stages describe the same block");
        assertTrue(vertex.contains("layout(offset = 248) float u_TexGenCombineAlphaRef;"),
                "the vertex stage declares offset 248 so both stages describe the same block");
        String fragment = Files.readString(findShader("immediate_texgen.frag"));
        assertTrue(fragment.contains("layout(offset = 244) float u_TexGenAlphaFunc;"),
                "the fragment stage declares the selector at offset 244");
        assertTrue(fragment.contains("layout(offset = 248) float u_TexGenCombineAlphaRef;"),
                "the fragment stage declares the displaced reference at offset 248");
        assertTrue(fragment.contains("int alphaFunc = int(facet.u_TexGenAlphaFunc + 0.5);"),
                "the pushed float is rounded to the GL enum");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertTrue(fragment.contains(
                        "if (facet.u_TexGenCombineAlphaRef > 0.0 && colour.a <= facet.u_TexGenCombineAlphaRef)"),
                "the combine branch keeps its GREATER test on the displaced reference");
        assertTrue(fragment.contains(
                        "colour.rgb = mix(colour.rgb, vec3(facet.u_ColorR, facet.u_ColorG, facet.u_ColorB), -facet.u_AlphaRef);"),
                "the combine interpolate mixes toward the constant colour");
        assertFalse(fragment.contains("none is applied"),
                "the alpha-test-off assumption is gone");
        assertAlphaTruthTable(fragment);
    }

    @Test
    void theRecordsTwinForwardsAndEvaluatesThePadPair() throws IOException {
        assertRecordVertex("immediate_texgen_records.vert", 5, 6);
        assertRecordFragment("immediate_texgen_records.frag", 5, 6);
    }

    @Test
    void theArrayTwinForwardsAndEvaluatesThePadPair() throws IOException {
        assertRecordVertex("immediate_texgen_array.vert", 6, 7);
        assertRecordFragment("immediate_texgen_array.frag", 6, 7);
    }

    @Test
    void theWriterPutsThePairInThePadForTexgenGroups() throws IOException {
        String recorder = Files.readString(findSource(
                "src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java",
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"));
        assertTrue(recorder.contains("push.putFloat(244, alphaSelector);"),
                "the push writer puts the selector at record pad 244 for texgen groups");
        assertTrue(recorder.contains(
                        "push.putFloat(248, group.combineColor != null ? Float.intBitsToFloat(state[6]) : 0.0f);"),
                "the push writer puts the displaced combine reference at 248, 0 without a combine");
        int guard = recorder.indexOf("push.putFloat(244, alphaSelector);");
        assertTrue(recorder.lastIndexOf("if (texMat != null && texMat.length == 12)", guard) >= 0
                        && guard - recorder.lastIndexOf("if (texMat != null && texMat.length == 12)", guard) < 2000,
                "the pad writes sit under the texgen guard, after the fog/lit writes they must not fight");
    }

    @Test
    void theTexGenAlphaShadersCompile() throws IOException {
        compile("immediate_texgen.vert", true);
        compile("immediate_texgen.frag", false);
        compile("immediate_texgen_records.frag", false);
        compile("immediate_texgen_array.frag", false);
        assertTrue(hasLocation(compile("immediate_texgen_records.vert", true), 6),
                "records vertex SPIR-V decorates location 6");
        assertTrue(hasLocation(compile("immediate_texgen_array.vert", true), 7),
                "array vertex SPIR-V decorates location 7");
    }

    private static void assertRecordVertex(String vertexName, int colourLocation, int alphaLocation)
            throws IOException {
        String vertex = Files.readString(findShader(vertexName));
        assertTrue(vertex.contains("layout(location = " + colourLocation + ") flat out vec4 v_AlphaColour;"),
                vertexName + " emits the alpha colour at location " + colourLocation);
        assertTrue(vertex.contains("layout(location = " + alphaLocation + ") flat out vec2 v_TexGenAlpha;"),
                vertexName + " emits the alpha pair at location " + alphaLocation);
        assertTrue(vertex.contains("v_AlphaColour = record.u_AlphaColour;"),
                vertexName + ": the alpha reference/colour comes from record offset 112");
        assertTrue(vertex.contains("v_TexGenAlpha = record.u_RecordPad3.yz;"),
                vertexName + ": the selector/displaced pair comes from the record pad at 244/248");
    }

    private static void assertRecordFragment(String fragmentName, int colourLocation, int alphaLocation)
            throws IOException {
        String fragment = Files.readString(findShader(fragmentName));
        assertTrue(fragment.contains("layout(location = " + colourLocation + ") flat in vec4 v_AlphaColour;"),
                fragmentName + " consumes the alpha colour at location " + colourLocation);
        assertTrue(fragment.contains("layout(location = " + alphaLocation + ") flat in vec2 v_TexGenAlpha;"),
                fragmentName + " consumes the alpha pair at location " + alphaLocation);
        assertTrue(fragment.contains("int alphaFunc = int(v_TexGenAlpha.x + 0.5);"),
                "the forwarded float is rounded to the GL enum");
        assertTrue(fragment.contains(
                        "if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaColour.x))"),
                "0 (test disabled) skips the comparison; anything else is evaluated");
        assertTrue(fragment.contains("if (v_TexGenAlpha.y > 0.0 && colour.a <= v_TexGenAlpha.y)"),
                "the combine branch keeps its GREATER test on the displaced reference");
        assertTrue(fragment.contains("colour.rgb = mix(colour.rgb, v_AlphaColour.yzw, -v_AlphaColour.x);"),
                "the combine interpolate mixes toward the constant colour");
        assertFalse(fragment.contains("none is applied"),
                fragmentName + ": the alpha-test-off assumption is gone");
        assertAlphaTruthTable(fragment);
    }

    /** Evaluates the extracted GLSL branches against the quantised GL truth table. */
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
        float qa128 = 128.0f / 255.0f;
        // func, alpha, reference, expected pass - including the ref-0.5 boundary seats the
        // quantised form exists for (qa = qr = 128 passes EQUAL/LEQUAL/GEQUAL, fails GREATER).
        Object[][] cases = {
                {0x0200, 1.0f, 0.0f, false},
                {0x0201, qa128, 0.5f, false}, {0x0201, 127.0f / 255.0f, 0.5f, true},
                {0x0202, qa128, 0.5f, true}, {0x0202, 0.5f, 0.1f, false},
                {0x0203, qa128, 0.5f, true}, {0x0203, 129.0f / 255.0f, 0.5f, false},
                {0x0204, qa128, 0.5f, false}, {0x0204, 129.0f / 255.0f, 0.5f, true},
                {0x0204, 0.0f, 0.0f, false}, {0x0204, 0.5f, 0.0f, true},
                {0x0205, qa128, 0.5f, false}, {0x0205, 0.5f, 0.1f, true},
                {0x0206, qa128, 0.5f, true}, {0x0206, 127.0f / 255.0f, 0.5f, false},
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
        return findSource("src/main/shaders/" + name, "facet-vulkan/src/main/shaders/" + name);
    }

    private static Path findSource(String... relatives) throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && dir != null; depth++) {
            for (String relative : relatives) {
                Path candidate = dir.resolve(relative);
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
            dir = dir.getParent();
        }
        throw new IOException("source not found from " + System.getProperty("user.dir")
                + ": " + String.join(", ", relatives));
    }
}
