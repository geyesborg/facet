package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The immediate-mode alpha test's fixed-point rounding policy (issue #1822).
 *
 * <p>GL 2.1 section 4.1.4 converts the alpha-test reference to the same representation as the
 * fragment's alpha; for a fixed-point alpha both sides are rounded to the nearest integer per
 * section 2.14.9 — {@code round(clamp(f) * 255)} for an 8-bit alpha. PR #1902 applied that to
 * the FFP generator and explicitly left the immediate-mode {@code facetAlphaPass} float
 * comparison as a separate seat. All 21 immediate fragment shaders carried a byte-identical
 * body comparing raw floats, which is off by one quantum at the boundary: with ref 0.5
 * (qr = 128) and fragment alpha 128/255 (qa = 128), LEQUAL and EQUAL must pass and GREATER
 * must fail, but {@code 128/255 <= 0.5} is false in raw floats.
 *
 * <p>The comparison table is GLSL with no device-free Java seat, so this is a source contract
 * (code shape is the contract, per AGENTS.md): it pins the quantised body in every one of the
 * 21 shaders, evaluates the extracted branches against the quantised truth table including the
 * boundary seats, and compiles each shader through the production compiler.
 */
class ImmediateAlphaQuantisedContractTest {

    private static final List<String> SHADERS = List.of(
            "immediate_block.frag",
            "immediate_block_array.frag",
            "immediate_block_records.frag",
            "immediate_color.frag",
            "immediate_color_fallback.frag",
            "immediate_combine4.frag",
            "immediate_combine4_array.frag",
            "immediate_combine4_records.frag",
            "immediate_particle_array.frag",
            "immediate_particle_records.frag",
            "immediate_position.frag",
            "immediate_position_records.frag",
            "immediate_position_tex.frag",
            "immediate_position_tex_array.frag",
            "immediate_position_tex_records.frag",
            "immediate_tex_color.frag",
            "immediate_tex_color_array.frag",
            "immediate_tex_color_array_fallback.frag",
            "immediate_tex_color_lit.frag",
            "immediate_tex_color_lit_array.frag",
            "immediate_tex_color_records.frag");

    @Test
    void everyImmediateShaderQuantisesBothSides() throws IOException {
        assertEquals(21, SHADERS.size(), "the immediate alpha family is 21 shaders");
        for (String name : SHADERS) {
            String fragment = Files.readString(findShader(name));
            assertTrue(fragment.contains(
                            "float qa = round(clamp(alpha, 0.0, 1.0) * 255.0);"),
                    name + " quantises the fragment alpha");
            assertTrue(fragment.contains(
                            "float qr = round(clamp(reference, 0.0, 1.0) * 255.0);"),
                    name + " quantises the reference");
            assertFalse(fragment.contains("alpha < reference")
                            || fragment.contains("alpha == reference")
                            || fragment.contains("alpha <= reference")
                            || fragment.contains("alpha > reference")
                            || fragment.contains("alpha != reference")
                            || fragment.contains("alpha >= reference"),
                    name + " has no raw-float alpha comparison left");
            assertQuantisedTruthTable(name, fragment);
        }
    }

    @Test
    void everyImmediateShaderCompiles() throws IOException {
        for (String name : SHADERS) {
            String source = Files.readString(findShader(name));
            byte[] spirv = org.soutalab.facet.vulkan.shader.ModShaderCompiler
                    .compile(source, false);
            assertTrue(spirv.length >= 20 && spirv.length % 4 == 0,
                    name + " compiles to a whole-word SPIR-V module");
            int magic = java.nio.ByteBuffer.wrap(spirv)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
            assertEquals(0x07230203, magic, name + " SPIR-V magic");
        }
    }

    /** Evaluates the extracted GLSL branches against the quantised GL truth table. */
    private static void assertQuantisedTruthTable(String name, String fragment) {
        Map<Integer, String> branches = new HashMap<>();
        Matcher matcher = Pattern.compile(
                "if \\(func == (0x[0-9A-Fa-f]+)\\) return ([^;]+);").matcher(fragment);
        while (matcher.find()) {
            branches.put(Integer.decode(matcher.group(1)), matcher.group(2).trim());
        }
        assertEquals(7, branches.size(),
                name + ": NEVER..GEQUAL each have a branch; ALWAYS is the fallthrough");
        float qa128 = 128.0f / 255.0f;
        // func, alpha, reference, expected pass. The ref-0.5 seats are the ones the raw-float
        // form got wrong: qa = qr = 128 must pass EQUAL/LEQUAL/GEQUAL and fail the rest.
        Object[][] cases = {
                {0x0200, 1.0f, 0.0f, false},
                {0x0201, qa128, 0.5f, false}, {0x0201, 127.0f / 255.0f, 0.5f, true},
                {0x0202, qa128, 0.5f, true}, {0x0202, 0.5f, 0.1f, false},
                {0x0203, qa128, 0.5f, true}, {0x0203, 129.0f / 255.0f, 0.5f, false},
                {0x0204, qa128, 0.5f, false}, {0x0204, 129.0f / 255.0f, 0.5f, true},
                {0x0205, qa128, 0.5f, false}, {0x0205, 0.5f, 0.1f, true},
                {0x0206, qa128, 0.5f, true}, {0x0206, 127.0f / 255.0f, 0.5f, false},
                // Clamping: out-of-range inputs saturate before quantising.
                {0x0202, 1.5f, 1.0f, true}, {0x0202, -0.5f, 0.0f, true},
                {0x0204, 0.5f, 0.0f, true}, {0x0204, 0.0f, 0.0f, false},
        };
        for (Object[] c : cases) {
            int func = (Integer) c[0];
            float alpha = (Float) c[1];
            float reference = (Float) c[2];
            boolean expected = (Boolean) c[3];
            assertEquals(expected, evaluate(branches.get(func), alpha, reference),
                    name + " func 0x" + Integer.toHexString(func)
                            + " alpha " + alpha + " ref " + reference);
        }
    }

    private static boolean evaluate(String expression, float alpha, float reference) {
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
        throw new IOException("shader not found from " + System.getProperty("user.dir")
                + ": " + name);
    }
}
