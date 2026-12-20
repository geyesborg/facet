package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-2387: the gv validation gate (allowance 0) reported 11 warnings on the
 * RLCraft legs - 10x ShaderOutputNotConsumed from the masked clear's 8-output fragment
 * stage running in passes with fewer attachments, and 1x Shader-OutputNotConsumed from
 * the opaque immediate fragment stage not declaring the vertex stage's Loc8 output.
 * These tests pin the fix's shape: a per-attachment-count clear_mask variant declaring
 * exactly Loc0..Loc(N-1), selected by attachment count, and the Loc8 declaration in the
 * opaque fragment. They prove nothing about a live frame; the re-leg under the gv gate
 * is the acceptance evidence.
 */
class GvValidation2387ContractTest {

    @Test
    void everyAttachmentCountHasItsOwnVariantName() {
        for (int n = 1; n <= MaskedClearDraw.MAX_ATTACHMENTS; n++) {
            assertEquals("clear_mask_" + n + ".frag", MaskedClearDraw.fragmentVariantFor(n));
        }
        assertThrows(IllegalArgumentException.class, () -> MaskedClearDraw.fragmentVariantFor(0));
        assertThrows(IllegalArgumentException.class,
                () -> MaskedClearDraw.fragmentVariantFor(MaskedClearDraw.MAX_ATTACHMENTS + 1));
    }

    @Test
    void eachVariantDeclaresExactlyItsOwnOutputs() throws IOException {
        for (int n = 1; n <= MaskedClearDraw.MAX_ATTACHMENTS; n++) {
            String source = Files.readString(findShader("clear_mask_" + n + ".frag"));
            for (int loc = 0; loc < n; loc++) {
                assertTrue(source.contains("layout(location = " + loc + ") out vec4 o_Color" + loc + ";"),
                        "clear_mask_" + n + " must declare Loc" + loc);
                assertTrue(source.contains("o_Color" + loc + " = clearPush.color;"),
                        "clear_mask_" + n + " must write Loc" + loc);
            }
            assertFalse(source.contains("o_Color" + n),
                    "clear_mask_" + n + " must not declare or write Loc" + n);
        }
    }

    @Test
    void theOpaqueFragmentConsumesTheVertexLoc8Output() throws IOException {
        String opaque = Files.readString(findShader("immediate_position_tex_array_opaque.frag"));
        assertTrue(opaque.contains("layout(location = 8) flat in float v_AlphaFunc;"),
                "the opaque form must declare the Loc8 input its vertex stage emits");
        String litVertex = Files.readString(findShader("immediate_position_tex_normal_lit_array.vert"));
        assertTrue(litVertex.contains("layout(location = 8) flat out float v_AlphaFunc;"));
        String arrayVertex = Files.readString(findShader("immediate_position_tex_array.vert"));
        assertTrue(arrayVertex.contains("layout(location = 8) flat out float v_AlphaFunc;"));
    }

    @Test
    void maskedClearSelectsTheFragmentModuleByAttachmentCount() throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path sourcePath = null;
        for (int depth = 0; depth < 4 && dir != null; depth++) {
            Path candidate = dir.resolve(
                    "src/main/java/org/soutalab/facet/vulkan/MaskedClearDraw.java");
            if (Files.isRegularFile(candidate)) {
                sourcePath = candidate;
                break;
            }
            candidate = dir.resolve(
                    "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/MaskedClearDraw.java");
            if (Files.isRegularFile(candidate)) {
                sourcePath = candidate;
                break;
            }
            dir = dir.getParent();
        }
        if (sourcePath == null) {
            throw new IOException("MaskedClearDraw.java not found from " + System.getProperty("user.dir"));
        }
        String source = Files.readString(sourcePath);
        assertTrue(source.contains(".module(fragmentModule(attachmentCount))"),
                "buildPipeline must select the fragment module by attachmentCount");
        assertTrue(source.contains("SpirvShaders.clearMaskFragment(attachmentCount)"),
                "the per-count module must come from SpirvShaders.clearMaskFragment");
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
