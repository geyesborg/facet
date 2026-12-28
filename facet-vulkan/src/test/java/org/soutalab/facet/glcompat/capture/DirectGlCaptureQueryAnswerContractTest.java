package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLSMQueries;
import org.soutalab.facet.glcompat.GLSMRasterizer;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.CaptureUploadContext;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.VulkanTextureRegistry;

/**
 * Contract for the direct-capture query answers: texture parameter queries must
 * return the recorded four-component border color and exact float state, boolean
 * and state pnames must answer their owners instead of zero, GL_POLYGON_MODE must
 * report both tracked faces, and alpha-test float queries must use the no-backend
 * attribute record.
 */
final class DirectGlCaptureQueryAnswerContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_BORDER_COLOR = 0x1004;
    private static final int GL_TEXTURE_LOD_BIAS = 0x8501;
    private static final int GL_DEPTH_WRITEMASK = 0x0B72;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    private static final int GL_LINE_SMOOTH = 0x0B20;
    private static final int GL_POLYGON_OFFSET_FILL = 0x8037;
    private static final int GL_POLYGON_OFFSET_LINE = 0x2A02;
    private static final int GL_POLYGON_OFFSET_POINT = 0x2A01;
    private static final int GL_POLYGON_MODE = 0x0B40;
    private static final int GL_FRONT = GL11.GL_FRONT;
    private static final int GL_BACK = GL11.GL_BACK;
    private static final int GL_FRONT_AND_BACK = GL11.GL_FRONT_AND_BACK;
    private static final int GL_LINE = GL11.GL_LINE;
    private static final int GL_POINT = GL11.GL_POINT;
    private static final int GL_FILL = GL11.GL_FILL;
    private static final int GL_ALPHA_TEST_FUNC = 0x0BC1;
    private static final int GL_ALPHA_TEST_REF = 0x0BC2;
    private static final int GL_READ_BUFFER = 0x0C02;
    private static final int GL_NEVER = GL11.GL_NEVER;
    private static final int GL_ALWAYS = GL11.GL_ALWAYS;

    private DirectGlCaptureEntry previousEntry;
    private DirectGlCaptureEntry stub;
    private Thread savedHolder;
    private boolean savedBypass;
    private int savedActiveUnit;
    private int savedUnit0Texture;

    private void dispatch(String name, long... callArgs) throws Exception {
        var dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(this.stub, DirectGlCaptureEntry.row(
                DirectGlCaptureEntry.ids().get(name)), args);
    }

    @BeforeEach
    void installEntryAndSnapshot() throws Exception {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        savedActiveUnit = NativeTextureBindings.current().activeUnit();
        savedUnit0Texture = NativeTextureBindings.current().texture2d(0);
        NativeTextureBindings.current().activeUnit(0);

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = (DirectGlCaptureEntry) installed.get(null);
        this.stub = ctor.newInstance();
        installed.set(null, this.stub);
    }

    @AfterEach
    void restore() throws Exception {
        int[] caps = {GL_DEPTH_TEST, GL_STENCIL_TEST, GL_BLEND, GL_CULL_FACE,
                GL_COLOR_LOGIC_OP, GL_LINE_SMOOTH, GL_POLYGON_OFFSET_FILL,
                GL_POLYGON_OFFSET_LINE, GL_POLYGON_OFFSET_POINT};
        for (int cap : caps) {
            DirectGlCaptureEntry.setCapability(cap, false);
        }
        DirectGlCaptureEntry.noteDepthMask(true);
        DirectGlCaptureEntry.noteAlphaFunc(GL_ALWAYS, 0.0f);
        GLSMRasterizer.glPolygonMode(GL_FRONT_AND_BACK, GL_FILL);

        NativeTextureBindings.current().activeUnit(0);
        NativeTextureBindings.current().noteBoundTexture(GL_TEXTURE_2D, savedUnit0Texture);
        NativeTextureBindings.current().activeUnit(savedActiveUnit);
        GLStateManager.BYPASS_CACHE = savedBypass;
        GLStateManager.setDrawableGLHolder(savedHolder);

        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
    }

    @Test
    void textureParameterQueryAnswersBorderColorAndExactFloatValues() throws Exception {
        int texture = 616161;
        NativeTextureBindings.current().noteBoundTexture(GL_TEXTURE_2D, texture);
        ByteBuffer out = MemoryUtil.memAlloc(16);
        try {
            long address = MemoryUtil.memAddress(out);
            MemoryUtil.memPutFloat(address, 0.25f);
            MemoryUtil.memPutFloat(address + 4L, 0.5f);
            MemoryUtil.memPutFloat(address + 8L, 0.75f);
            MemoryUtil.memPutFloat(address + 12L, 1.0f);
            dispatch("glTexParameterfv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            CaptureUploadContext.current().setTextureParameterFloat(
                    texture, GL_TEXTURE_LOD_BIAS, -0.5f, "contract");
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutFloat(address + (long) i * 4L, -777.0f);
            }
            dispatch("glGetTexParameterfv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals(0.25f, MemoryUtil.memGetFloat(address));
            assertEquals(0.5f, MemoryUtil.memGetFloat(address + 4L));
            assertEquals(0.75f, MemoryUtil.memGetFloat(address + 8L));
            assertEquals(1.0f, MemoryUtil.memGetFloat(address + 12L));

            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(address + (long) i * 4L, -777);
            }
            dispatch("glGetTexParameteriv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals((int) (0.25f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address));
            assertEquals((int) (0.5f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address + 4L));
            assertEquals((int) (0.75f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address + 8L));
            assertEquals(Integer.MAX_VALUE, MemoryUtil.memGetInt(address + 12L));

            MemoryUtil.memPutInt(address, 0);
            MemoryUtil.memPutInt(address + 4L, Integer.MAX_VALUE);
            MemoryUtil.memPutInt(address + 8L, 0);
            MemoryUtil.memPutInt(address + 12L, Integer.MAX_VALUE);
            dispatch("glTexParameteriv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(address + (long) i * 4L, -777);
            }
            dispatch("glGetTexParameterIiv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals(0, MemoryUtil.memGetInt(address));
            assertEquals(Integer.MAX_VALUE, MemoryUtil.memGetInt(address + 4L));
            assertEquals(0, MemoryUtil.memGetInt(address + 8L));
            assertEquals(Integer.MAX_VALUE, MemoryUtil.memGetInt(address + 12L));

            MemoryUtil.memPutInt(address, 0);
            MemoryUtil.memPutInt(address + 4L, 0xFFFFFFFF);
            MemoryUtil.memPutInt(address + 8L, 0);
            MemoryUtil.memPutInt(address + 12L, 0xFFFFFFFF);
            dispatch("glTexParameterIuiv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(address + (long) i * 4L, -777);
            }
            dispatch("glGetTexParameterIuiv", GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals(0, MemoryUtil.memGetInt(address));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(address + 4L));
            assertEquals(0, MemoryUtil.memGetInt(address + 8L));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(address + 12L));

            int namedTexture = 616163;
            MemoryUtil.memPutFloat(address, 0.25f);
            MemoryUtil.memPutFloat(address + 4L, 0.5f);
            MemoryUtil.memPutFloat(address + 8L, 0.75f);
            MemoryUtil.memPutFloat(address + 12L, 1.0f);
            dispatch("glTextureParameterfv", namedTexture, GL_TEXTURE_BORDER_COLOR, address);
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutFloat(address + (long) i * 4L, -777.0f);
            }
            dispatch("glGetTextureParameterfv", namedTexture, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals(0.25f, MemoryUtil.memGetFloat(address));
            assertEquals(0.5f, MemoryUtil.memGetFloat(address + 4L));
            assertEquals(0.75f, MemoryUtil.memGetFloat(address + 8L));
            assertEquals(1.0f, MemoryUtil.memGetFloat(address + 12L));

            MemoryUtil.memPutInt(address, 0);
            MemoryUtil.memPutInt(address + 4L, 0xFFFFFFFF);
            MemoryUtil.memPutInt(address + 8L, 0);
            MemoryUtil.memPutInt(address + 12L, 0xFFFFFFFF);
            dispatch("glTextureParameterIuiv", namedTexture, GL_TEXTURE_BORDER_COLOR, address);
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(address + (long) i * 4L, -777);
            }
            dispatch("glGetTextureParameterIuiv", namedTexture, GL_TEXTURE_BORDER_COLOR, address);
            assertEquals(0, MemoryUtil.memGetInt(address));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(address + 4L));
            assertEquals(0, MemoryUtil.memGetInt(address + 8L));
            assertEquals(0xFFFFFFFF, MemoryUtil.memGetInt(address + 12L));
            VulkanTextureRegistry.captureStore().parameters().forget(namedTexture);

            MemoryUtil.memPutFloat(address, -777.0f);
            DirectGlCaptureEntry.getTexParameter(
                    "glGetTexParameterfv", GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, address);
            assertEquals(-0.5f, MemoryUtil.memGetFloat(address),
                    "the float query reads the exact float record, not its rounded int seat");

            MemoryUtil.memPutInt(address, -777);
            DirectGlCaptureEntry.getTexParameter(
                    "glGetTexParameteriv", GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, address);
            assertEquals(0, MemoryUtil.memGetInt(address),
                    "the int spelling answers the recorded rounded value");
        } finally {
            VulkanTextureRegistry.captureStore().parameters().forget(texture);
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void integerQueryAnswersBooleanStateOwners() {
        int[] caps = {GL_STENCIL_TEST, GL_BLEND, GL_CULL_FACE, GL_COLOR_LOGIC_OP,
                GL_POLYGON_OFFSET_FILL, GL_POLYGON_OFFSET_LINE, GL_POLYGON_OFFSET_POINT,
                GL_LINE_SMOOTH};
        for (int cap : caps) {
            DirectGlCaptureEntry.setCapability(cap, true);
            assertEquals(1, DirectGlCaptureEntry.getInteger(cap),
                    "enabled 0x" + Integer.toHexString(cap));
            DirectGlCaptureEntry.setCapability(cap, false);
            assertEquals(0, DirectGlCaptureEntry.getInteger(cap),
                    "disabled 0x" + Integer.toHexString(cap));
        }

        DirectGlCaptureEntry.noteDepthMask(false);
        assertEquals(0, DirectGlCaptureEntry.getInteger(GL_DEPTH_WRITEMASK));
        DirectGlCaptureEntry.noteDepthMask(true);
        assertEquals(1, DirectGlCaptureEntry.getInteger(GL_DEPTH_WRITEMASK));
        org.soutalab.facet.vulkan.FacetBackend previousBackend =
                org.soutalab.facet.vulkan.FacetBackends.current();
        boolean[] backendMask = {true};
        org.soutalab.facet.vulkan.FacetBackends.install(
                new org.soutalab.facet.vulkan.FacetBackend() {
                    @Override
                    public String getName() {
                        return "depth-mask-contract";
                    }

                    @Override
                    public void updateTimings() {
                    }

                    @Override
                    public String getTransferQueueDebugString() {
                        return "";
                    }

                    @Override
                    public void delete() {
                    }

                    @Override
                    public void setDepthMask(boolean mask) {
                        backendMask[0] = mask;
                    }
                });
        try {
            dispatch("glDepthMask", 0L);
            assertEquals(0, DirectGlCaptureEntry.getInteger(GL_DEPTH_WRITEMASK),
                    "raw glDepthMask must feed the query fallback record");
            assertTrue(!backendMask[0], "raw glDepthMask must mirror the backend");
            dispatch("glDepthMask", 1L);
            assertEquals(1, DirectGlCaptureEntry.getInteger(GL_DEPTH_WRITEMASK));
            assertTrue(backendMask[0], "raw glDepthMask must mirror the backend");
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            org.soutalab.facet.vulkan.FacetBackends.install(previousBackend);
        }

        DirectGlCaptureEntry.setCapability(GL_COLOR_LOGIC_OP, true);
        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            long address = MemoryUtil.memAddress(out);
            MemoryUtil.memPutInt(address, -777);
            assertTrue(DirectGlCaptureEntry.getIntegers(GL_COLOR_LOGIC_OP, address));
            assertEquals(1, MemoryUtil.memGetInt(address));
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void booleanQueryAnswersColorLogicOpAndUnlistedCaps() {
        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            long address = MemoryUtil.memAddress(out);
            int[] caps = {GL_COLOR_LOGIC_OP, GL_LINE_SMOOTH};
            for (int cap : caps) {
                DirectGlCaptureEntry.setCapability(cap, true);
                MemoryUtil.memPutByte(address, (byte) 0);
                assertTrue(DirectGlCaptureEntry.getBooleans(cap, address));
                assertEquals(1, MemoryUtil.memGetByte(address),
                        "enabled 0x" + Integer.toHexString(cap));
                DirectGlCaptureEntry.setCapability(cap, false);
                MemoryUtil.memPutByte(address, (byte) 0);
                assertTrue(DirectGlCaptureEntry.getBooleans(cap, address));
                assertEquals(0, MemoryUtil.memGetByte(address),
                        "disabled 0x" + Integer.toHexString(cap));
            }
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void polygonModeQueryAnswersBothTrackedFaces() {
        GLSMRasterizer.glPolygonMode(GL_FRONT, GL_LINE);
        GLSMRasterizer.glPolygonMode(GL_BACK, GL_POINT);
        try {
            NativeRasterState raster = NativeRasterState.current();
            assertEquals(GL_LINE, raster.polygonModeFront());
            assertEquals(GL_POINT, raster.polygonModeBack(),
                    "a back-face write must survive the front-face owner update");
            assertEquals(GL_LINE, DirectGlCaptureEntry.getInteger(GL_POLYGON_MODE));

            ByteBuffer out = MemoryUtil.memAlloc(12);
            try {
                long address = MemoryUtil.memAddress(out);
                MemoryUtil.memPutInt(address, -777);
                MemoryUtil.memPutInt(address + 4L, -777);
                MemoryUtil.memPutInt(address + 8L, -777);
                assertTrue(DirectGlCaptureEntry.getIntegers(GL_POLYGON_MODE, address));
                assertEquals(GL_LINE, MemoryUtil.memGetInt(address));
                assertEquals(GL_POINT, MemoryUtil.memGetInt(address + 4L));
                assertEquals(-777, MemoryUtil.memGetInt(address + 8L),
                        "the two-component answer writes no third slot");
            } finally {
                MemoryUtil.memFree(out);
            }
        } finally {
            GLSMRasterizer.glPolygonMode(GL_FRONT_AND_BACK, GL_FILL);
        }
    }

    @Test
    void samplerBindingQueriesAnswerTheBoundSamplerOnTheActiveUnit() throws Exception {
        DirectGlExecutor.EXECUTOR.getError();
        int savedGlsmUnit = GLSMTextures.getActiveTextureUnit();
        int sampler = 0;
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            NativeTextureBindings.current().activeUnit(0);
            int savedSampler = GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING);
            try {
                sampler = GLSMTextures.glGenSamplers();
                GLSMTextures.glBindSampler(0, sampler);
                assertEquals(sampler, GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING),
                        "the GLSM integer query answers the sampler bound to the active unit");
                assertEquals(sampler, DirectGlCaptureEntry.getInteger(GL33.GL_SAMPLER_BINDING),
                        "the capture integer router answers the same bound sampler");

                ByteBuffer out = MemoryUtil.memAlloc(4);
                try {
                    long address = MemoryUtil.memAddress(out);
                    MemoryUtil.memPutInt(address, -777);
                    assertTrue(DirectGlCaptureEntry.getIntegers(GL33.GL_SAMPLER_BINDING, address));
                    assertEquals(sampler, MemoryUtil.memGetInt(address));
                    MemoryUtil.memPutInt(address, sampler);
                    dispatch("glDeleteSamplers", 1L, address);
                    assertEquals(0, GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING),
                            "raw sampler deletion unbinds the deleted sampler for GLSM queries");
                    assertEquals(0, DirectGlCaptureEntry.getInteger(GL33.GL_SAMPLER_BINDING),
                            "raw sampler deletion clears the capture query binding");
                    sampler = 0;
                } finally {
                    MemoryUtil.memFree(out);
                }

                GLSMTextures.glBindSampler(0, 0);
                assertEquals(0, GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING),
                        "unbinding clears the sampler binding answer");
                assertEquals(0, DirectGlCaptureEntry.getInteger(GL33.GL_SAMPLER_BINDING));
            } finally {
                GLSMTextures.glBindSampler(0, savedSampler);
            }
        } finally {
            if (sampler != 0) {
                GLSMTextures.glDeleteSamplers(sampler);
            }
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + savedGlsmUnit);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void readBufferQueriesAnswerTheCurrentReadSelection() {
        DirectGlExecutor.EXECUTOR.getError();
        int savedReadFbo = GLSMFramebuffer.getReadFramebuffer();
        int savedBoundMode = DirectGlCaptureEntry.getInteger(GL_READ_BUFFER);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        int savedDefaultMode = DirectGlCaptureEntry.getInteger(GL_READ_BUFFER);
        int framebuffer = 0;
        try {
            GLSMFramebuffer.glReadBuffer(0x0405); // GL_BACK
            assertEquals(0x0405, DirectGlCaptureEntry.getInteger(GL_READ_BUFFER),
                    "the capture router answers GL_BACK for the default framebuffer");
            ByteBuffer out = MemoryUtil.memAlloc(4);
            try {
                long address = MemoryUtil.memAddress(out);
                MemoryUtil.memPutInt(address, -777);
                assertTrue(DirectGlCaptureEntry.getIntegers(GL_READ_BUFFER, address));
                assertEquals(0x0405, MemoryUtil.memGetInt(address));
            } finally {
                MemoryUtil.memFree(out);
            }

            framebuffer = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
            assertEquals(0x8CE0, DirectGlCaptureEntry.getInteger(GL_READ_BUFFER),
                    "a newly bound framebuffer reads GL_COLOR_ATTACHMENT0 by default");
            GLSMFramebuffer.glReadBuffer(0x8CE2);
            assertEquals(0x8CE2, DirectGlCaptureEntry.getInteger(GL_READ_BUFFER),
                    "the framebuffer's selected attachment answers");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            GLSMFramebuffer.glReadBuffer(savedDefaultMode);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, savedReadFbo);
            if (savedReadFbo != 0) {
                GLSMFramebuffer.glReadBuffer(savedBoundMode);
            }
            if (framebuffer != 0) {
                GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void floatAlphaTestQueriesUseTheRecordedNoBackendFallback() {
        DirectGlCaptureEntry.noteAlphaFunc(GL_NEVER, 0.75f);
        ByteBuffer out = MemoryUtil.memAlloc(8);
        try {
            long address = MemoryUtil.memAddress(out);
            DirectGlCaptureEntry.getFloats(GL_ALPHA_TEST_FUNC, address, false);
            assertEquals((float) GL_NEVER, MemoryUtil.memGetFloat(address));
            DirectGlCaptureEntry.getFloats(GL_ALPHA_TEST_REF, address, false);
            assertEquals(0.75f, MemoryUtil.memGetFloat(address));
            DirectGlCaptureEntry.getFloats(GL_ALPHA_TEST_REF, address, true);
            assertEquals(0.75, MemoryUtil.memGetDouble(address));
            assertEquals((int) (0.75f * (double) Integer.MAX_VALUE),
                    DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_REF),
                    "the integer GL_ALPHA_TEST_REF query reports fixed-point, matching color queries");
        } finally {
            DirectGlCaptureEntry.noteAlphaFunc(GL_ALWAYS, 0.0f);
            MemoryUtil.memFree(out);
        }
    }
}
