package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for issue #1129: {@link VulkanImmediateFormats#POSITION_NORMAL} (and
 * {@link VulkanImmediateFormats#POSITION_TEX_NORMAL_FLOAT}) carry no per-vertex colour attribute and must
 * capture and track {@code glColor4f} as group state, rather than falling back to opaque white (1, 1, 1, 1).
 * Also verifies the lit {@code POSITION_NORMAL} vertex shaders forward {@code record.u_AlphaColour} (which
 * carries {@code alphaRef} in {@code .x}) to {@code v_Matte} instead of {@code record.u_TexPad} (which carries
 * {@code base.a} in {@code .x}).
 */
class ImmediateCurrentColorFormatContractTest {

    @Test
    void colorlessAndItemFormatsUseCurrentColor() {
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.ITEM));
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_TEX));
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION));
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_TEX_NORMAL));
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_NORMAL));
        assertTrue(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_TEX_NORMAL_FLOAT));
    }

    @Test
    void perVertexColoredFormatsDoNotUseCurrentColor() {
        assertFalse(VulkanImmediateFormats.usesCurrentColor(0));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_COLOR));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_TEX_COLOR));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.BLOCK));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.PARTICLE));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_TEX_COLOR_NORMAL));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.POSITION_COLOR_TEXGEN));
        assertFalse(VulkanImmediateFormats.usesCurrentColor(VulkanImmediateFormats.COMBINE4));
    }

    @Test
    void litPositionNormalShadersForwardAlphaColourToMatte() throws IOException {
        Path base = Paths.get("src/main/shaders");
        if (!Files.isDirectory(base)) {
            base = Paths.get("facet-vulkan/src/main/shaders");
        }
        for (String name : new String[]{
                "immediate_position_normal_lit_records.vert",
                "immediate_position_normal_lit_array.vert"
        }) {
            String src = new String(Files.readAllBytes(base.resolve(name)), StandardCharsets.UTF_8);
            assertTrue(src.contains("v_Matte = record.u_AlphaColour;"),
                    name + " must forward record.u_AlphaColour (alphaRef in .x) to v_Matte");
            assertFalse(src.contains("v_Matte = vec4(record.u_TexPad"),
                    name + " must not put record.u_TexPad (base.a in .x) into v_Matte");
        }
    }
}
