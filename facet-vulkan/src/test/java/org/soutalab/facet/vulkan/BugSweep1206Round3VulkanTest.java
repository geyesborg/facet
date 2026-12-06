package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.shader.shaderpack.ProgramEnablement;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round3VulkanTest {

    @Test
    void vulkanCullStateUsesRealGlCwConstant() {
        assertEquals(GL11.GL_CW, VulkanCullState.GL_CW);
        int encoded = VulkanCullState.encode(true, VulkanCullState.GL_BACK, GL11.GL_CW);
        assertNotEquals(0, encoded & VulkanCullState.FRONT_FACE_CW);
        assertEquals(VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE, VulkanCullState.vkFrontFace(encoded));
    }

    @Test
    void directGlCompressedFormatsMapsBc6hSignedAndUnsignedCorrectly() throws Exception {
        Class<?> cls = Class.forName("org.soutalab.facet.glcompat.backend.DirectGlCompressedFormats");
        Method lookup = cls.getDeclaredMethod("lookup", int.class);
        lookup.setAccessible(true);
        Method vkFormat = Class.forName("org.soutalab.facet.glcompat.backend.DirectGlCompressedFormats$Format")
                .getDeclaredMethod("vkFormat");
        vkFormat.setAccessible(true);

        Object sfloat = lookup.invoke(null, 0x8E8E); // GL_COMPRESSED_RGB_BPTC_SIGNED_FLOAT
        Object ufloat = lookup.invoke(null, 0x8E8F); // GL_COMPRESSED_RGB_BPTC_UNSIGNED_FLOAT
        assertEquals(VK10.VK_FORMAT_BC6H_SFLOAT_BLOCK, vkFormat.invoke(sfloat));
        assertEquals(VK10.VK_FORMAT_BC6H_UFLOAT_BLOCK, vkFormat.invoke(ufloat));
    }

    @Test
    void programEnablementParsesLeadingDotDecimalLiterals() {
        MutableOptionValues values = new MutableOptionValues(OptionSet.builder().build(), Map.of());
        assertTrue(ProgramEnablement.evaluate(".5 > .25", values));
        assertTrue(ProgramEnablement.evaluate("-.5 < .5", values));
        assertTrue(ProgramEnablement.evaluate("+.5 == 0.5", values));
        assertFalse(ProgramEnablement.evaluate(".5 < .25", values));
    }

    @Test
    void centerDepthSmoothingIgnoresNonFiniteInputs() throws Exception {
        Class<?> cls = Class.forName("org.soutalab.facet.vulkan.pack.CenterDepthSmoothing");
        Constructor<?> ctor = cls.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object smoother = ctor.newInstance();
        Method update = cls.getDeclaredMethod("update", float.class, float.class, float.class);
        update.setAccessible(true);

        assertEquals(0.5f, (float) update.invoke(smoother, 0.5f, 0.016f, 1.0f));
        assertEquals(0.5f, (float) update.invoke(smoother, Float.POSITIVE_INFINITY, 0.016f, 1.0f));
        assertEquals(0.5f, (float) update.invoke(smoother, 0.9f, Float.NaN, 1.0f));
        assertEquals(0.8f, (float) update.invoke(smoother, 0.8f, 0.016f, Float.NaN));
    }

    @Test
    void spirvReflectionHandlesTruncatedWordCountSafely() {
        // 5-word SPIR-V header + 1 instruction claiming wordCount=99 when only 1 word remains
        int[] truncated = new int[]{0x07230203, 0x00010000, 0, 1, 0, (99 << 16) | 5};
        SpirvReflection.ModuleInfo info = SpirvReflection.reflect(truncated);
        assertTrue(info.descriptors().isEmpty());
        assertTrue(SpirvReflection.inputDetails(truncated).isEmpty());
    }
}
