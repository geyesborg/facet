package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.VulkanTextureRegistry;

/**
 * Contract for the transformer's pointer texture-parameter route: a float
 * {@code GL_TEXTURE_BORDER_COLOR} vector must be stored as all four components
 * against the bound texture so the raw query answers them back.
 */
final class FacetGllessHintBorderColorContractTest {

    private static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int GL_TEXTURE_BORDER_COLOR = 0x1004;

    @Test
    void borderColorPointerStoresAllFourComponentsAndQueriesThemBack() {
        int texture = 616162;
        int savedUnit = NativeTextureBindings.current().activeUnit();
        int savedBound = NativeTextureBindings.current().texture2d(0);
        long values = MemoryUtil.nmemAlloc(16);
        long out = MemoryUtil.nmemAlloc(16);
        try {
            NativeTextureBindings.current().activeUnit(0);
            NativeTextureBindings.current().noteBoundTexture(GL_TEXTURE_2D, texture);
            MemoryUtil.memPutFloat(values, 0.125f);
            MemoryUtil.memPutFloat(values + 4L, 0.25f);
            MemoryUtil.memPutFloat(values + 8L, 0.5f);
            MemoryUtil.memPutFloat(values + 12L, 1.0f);
            FacetGllessHint.glTexParameterPointer(GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, values, true);
            DirectGlCaptureEntry.getTexParameter(
                    "glGetTexParameterfv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, out);
            assertEquals(0.125f, MemoryUtil.memGetFloat(out));
            assertEquals(0.25f, MemoryUtil.memGetFloat(out + 4L));
            assertEquals(0.5f, MemoryUtil.memGetFloat(out + 8L));
            assertEquals(1.0f, MemoryUtil.memGetFloat(out + 12L));

            MemoryUtil.memPutInt(values, 0);
            MemoryUtil.memPutInt(values + 4L, 0xFFFFFFFF);
            MemoryUtil.memPutInt(values + 8L, 0);
            MemoryUtil.memPutInt(values + 12L, 0xFFFFFFFF);
            FacetGllessHint.glTexParameterIuivPointer(GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, values);
            DirectGlCaptureEntry.getTexParameter(
                    "glGetTexParameterIuiv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, out);
            assertEquals(0, MemoryUtil.memGetInt(out));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(out + 4L));
            assertEquals(0, MemoryUtil.memGetInt(out + 8L));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(out + 12L));

            int namedTexture = 616163;
            MemoryUtil.memPutFloat(values, 0.25f);
            MemoryUtil.memPutFloat(values + 4L, 0.5f);
            MemoryUtil.memPutFloat(values + 8L, 0.75f);
            MemoryUtil.memPutFloat(values + 12L, 1.0f);
            FacetGllessHint.glTextureParameterPointer(namedTexture, GL_TEXTURE_BORDER_COLOR, values, true);
            FacetGllessHint.glGetTextureParameterNamed(namedTexture, GL_TEXTURE_BORDER_COLOR, out, true);
            assertEquals(0.25f, MemoryUtil.memGetFloat(out));
            assertEquals(0.5f, MemoryUtil.memGetFloat(out + 4L));
            assertEquals(0.75f, MemoryUtil.memGetFloat(out + 8L));
            assertEquals(1.0f, MemoryUtil.memGetFloat(out + 12L));

            MemoryUtil.memPutInt(values, 0);
            MemoryUtil.memPutInt(values + 4L, 0xFFFFFFFF);
            MemoryUtil.memPutInt(values + 8L, 0);
            MemoryUtil.memPutInt(values + 12L, 0xFFFFFFFF);
            FacetGllessHint.glTextureParameterIuivPointer(namedTexture, GL_TEXTURE_BORDER_COLOR, values);
            FacetGllessHint.glGetTextureParameterIuivNamed(namedTexture, GL_TEXTURE_BORDER_COLOR, out);
            assertEquals(0, MemoryUtil.memGetInt(out));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(out + 4L));
            assertEquals(0, MemoryUtil.memGetInt(out + 8L));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(out + 12L));
            VulkanTextureRegistry.captureStore().parameters().forget(namedTexture);
        } finally {
            VulkanTextureRegistry.captureStore().parameters().forget(texture);
            NativeTextureBindings.current().noteBoundTexture(GL_TEXTURE_2D, savedBound);
            NativeTextureBindings.current().activeUnit(savedUnit);
            MemoryUtil.nmemFree(values);
            MemoryUtil.nmemFree(out);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
