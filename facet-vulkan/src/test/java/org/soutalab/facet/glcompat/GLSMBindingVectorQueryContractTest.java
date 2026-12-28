package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.GlDeviceLimits;
import org.soutalab.facet.vulkan.GlsmBufferState;
import org.soutalab.facet.vulkan.GlsmClientArrayState;
import org.soutalab.facet.vulkan.NativeGeometryBuffer;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.PixelUnpackState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Binding mirrors and vector integer answers across the GLSM, capture and
 * executor query routes: a bind on one route must be visible to every owner
 * the queries read (and deletion must clear it), and multi-component integer
 * pnames must write every owned component.
 */
final class GLSMBindingVectorQueryContractTest {

    private static final int GL_TEXTURE0 = GL13.GL_TEXTURE0;
    private static final int GL_TEXTURE_1D = GL11.GL_TEXTURE_1D;
    private static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int GL_COPY_READ_BUFFER = 0x8F36;
    private static final int GL_COPY_WRITE_BUFFER = 0x8F37;
    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_UNIFORM_BUFFER_BINDING = 0x8A28;
    private static final int GL_SHADER_STORAGE_BUFFER_BINDING = 0x90D6;
    private static final int GL_COPY_READ_BUFFER_BINDING = 0x8F36;
    private static final int GL_COPY_WRITE_BUFFER_BINDING = 0x8F37;
    private static final int GL_ELEMENT_ARRAY_BUFFER_BINDING = 0x8895;
    private static final int GL_PIXEL_PACK_BUFFER_BINDING = 0x88ED;
    private static final int GL_PIXEL_UNPACK_BUFFER_BINDING = 0x88EF;
    private static final int GL_ARRAY_BUFFER_BINDING = 0x8894;
    private static final int GL_RENDERBUFFER = 0x8D41;
    private static final int GL_RENDERBUFFER_BINDING = 0x8CA7;
    private static final int GL_FRONT = GL11.GL_FRONT;
    private static final int GL_BACK = GL11.GL_BACK;
    private static final int GL_LINE = GL11.GL_LINE;
    private static final int GL_POINT = GL11.GL_POINT;
    private static final int GL_FILL = GL11.GL_FILL;
    private static final int GL_LINE_WIDTH_RANGE = 0x0B22;
    private static final int GL_POINT_SIZE_RANGE = 0x0B12;
    private static final int GL_DEPTH_RANGE = 0x0B70;
    private static final int GL_BLEND_COLOR = 0x8005;
    private static final int GL_COLOR_CLEAR_VALUE = 0x0C22;
    private static final int GL_POLYGON_MODE = 0x0B40;
    private static final int GL_SCISSOR_BOX = 0x0C10;
    private static final int GL_COLOR_WRITEMASK = 0x0C23;
    private static final int GL_ACTIVE_TEXTURE = 0x84E0;
    private static final int GL_TEXTURE_BINDING_2D = 0x8069;

    private Thread savedHolder;
    private boolean savedBypass;
    private DirectGlCaptureEntry previousEntry;
    private DirectGlCaptureEntry stub;

    @BeforeEach
    void installEntryAndContext() throws Exception {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        DirectGlExecutor.EXECUTOR.getError();
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = (DirectGlCaptureEntry) installed.get(null);
        stub = ctor.newInstance();
        installed.set(null, stub);
    }

    @AfterEach
    void restoreEntryAndContext() throws Exception {
        DirectGlExecutor.EXECUTOR.getError();
        GLStateManager.BYPASS_CACHE = savedBypass;
        GLStateManager.setDrawableGLHolder(savedHolder);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
    }

    @Test
    void glsmBufferBindsMirrorToRawOwnersAndDeletionClearsThem() {
        GlsmBufferState buffers = GlsmBufferState.current();
        int savedArray = NativeGeometryBuffer.boundId();
        int savedPack = DirectGlCaptureEntry.pixelPackBuffer();
        int savedUnpack = PixelUnpackState.current().pixelUnpackBuffer();
        int[] targets = {GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, GL_UNIFORM_BUFFER,
                GL_SHADER_STORAGE_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER};
        int[] saved = new int[targets.length];
        for (int i = 0; i < targets.length; i++) saved[i] = buffers.bound(targets[i]);
        int savedUniformIndexed = GLSMQueries.glGetIntegeri(GL_UNIFORM_BUFFER_BINDING, 3);
        try {
            GLSMBuffers.glBindBuffer(GL_COPY_READ_BUFFER, 41);
            GLSMBuffers.glBindBuffer(GL_COPY_WRITE_BUFFER, 42);
            GLSMBuffers.glBindBuffer(GL_UNIFORM_BUFFER, 43);
            GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, 44);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 45);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 46);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 47);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 48);

            assertEquals(41, GLSMQueries.glGetInteger(GL_COPY_READ_BUFFER_BINDING));
            assertEquals(41, DirectGlCaptureEntry.getInteger(GL_COPY_READ_BUFFER_BINDING));
            assertEquals(41, DirectGlExecutor.EXECUTOR.getInteger(GL_COPY_READ_BUFFER_BINDING));
            assertEquals(41, buffers.bound(GL_COPY_READ_BUFFER));

            assertEquals(42, GLSMQueries.glGetInteger(GL_COPY_WRITE_BUFFER_BINDING));
            assertEquals(42, DirectGlCaptureEntry.getInteger(GL_COPY_WRITE_BUFFER_BINDING));
            assertEquals(42, DirectGlExecutor.EXECUTOR.getInteger(GL_COPY_WRITE_BUFFER_BINDING));

            assertEquals(43, GLSMQueries.glGetInteger(GL_UNIFORM_BUFFER_BINDING));
            assertEquals(43, DirectGlCaptureEntry.getInteger(GL_UNIFORM_BUFFER_BINDING));
            assertEquals(43, DirectGlExecutor.EXECUTOR.getInteger(GL_UNIFORM_BUFFER_BINDING));

            assertEquals(44, GLSMQueries.glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(44, DirectGlCaptureEntry.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(44, DirectGlExecutor.EXECUTOR.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));

            assertEquals(45, GLSMQueries.glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING));
            assertEquals(45, DirectGlCaptureEntry.getInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING));
            assertEquals(45, DirectGlExecutor.EXECUTOR.getInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING));

            assertEquals(46, GLSMQueries.glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(46, DirectGlCaptureEntry.getInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(46, DirectGlExecutor.EXECUTOR.getInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(46, DirectGlCaptureEntry.pixelPackBuffer());

            assertEquals(47, GLSMQueries.glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(47, DirectGlCaptureEntry.getInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(47, DirectGlExecutor.EXECUTOR.getInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(47, PixelUnpackState.current().pixelUnpackBuffer());

            assertEquals(48, GLSMQueries.glGetInteger(GL_ARRAY_BUFFER_BINDING));
            assertEquals(48, DirectGlCaptureEntry.getInteger(GL_ARRAY_BUFFER_BINDING));
            assertEquals(48, DirectGlExecutor.EXECUTOR.getInteger(GL_ARRAY_BUFFER_BINDING));
            assertEquals(48, NativeGeometryBuffer.boundId());

            GLSMBuffers.glBindBufferBase(GL_UNIFORM_BUFFER, 3, 43);
            int[] indexed = new int[1];
            GLSMQueries.glGetIntegeri_v(GL_UNIFORM_BUFFER_BINDING, 3, indexed);
            assertEquals(43, indexed[0]);
            assertEquals(43, DirectGlCaptureEntry.getIntegerIndexed(GL_UNIFORM_BUFFER_BINDING, 3));
            assertEquals(43, DirectGlExecutor.EXECUTOR.getIntegerIndexed(GL_UNIFORM_BUFFER_BINDING, 3));

            // Raw/hint bind route writes the same owners.
            DirectGlCaptureEntry.bindBufferRoute(GL_SHADER_STORAGE_BUFFER, 51);
            assertEquals(51, GLSMQueries.glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(51, DirectGlCaptureEntry.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));

            GLSMBuffers.glDeleteBuffers(51);
            assertEquals(0, GLSMQueries.glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(0, DirectGlCaptureEntry.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(0, DirectGlExecutor.EXECUTOR.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
        } finally {
            GLSMBuffers.glBindBufferBase(GL_UNIFORM_BUFFER, 3, savedUniformIndexed);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, savedArray);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, savedPack);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, savedUnpack);
            for (int i = 0; i < targets.length; i++) {
                GLSMBuffers.glBindBuffer(targets[i], saved[i]);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void renderbufferBindMirrorsToRawQueryOwners() {
        int savedClient = GlsmClientArrayState.current().boundRenderbuffer();
        int savedRaw = DirectGlExecutor.EXECUTOR.getInteger(GL_RENDERBUFFER_BINDING);
        int rbo = GLSMFramebuffer.glGenRenderbuffers();
        try {
            GLSMFramebuffer.glBindRenderbuffer(GL_RENDERBUFFER, rbo);
            assertEquals(rbo, GlsmClientArrayState.current().boundRenderbuffer());
            assertEquals(rbo, GLSMQueries.glGetInteger(GL_RENDERBUFFER_BINDING));
            assertEquals(rbo, DirectGlCaptureEntry.getInteger(GL_RENDERBUFFER_BINDING));
            assertEquals(rbo, DirectGlExecutor.EXECUTOR.getInteger(GL_RENDERBUFFER_BINDING));
            GLStateManager.BYPASS_CACHE = true;
            assertEquals(rbo, GLSMQueries.glGetInteger(GL_RENDERBUFFER_BINDING));
            GLStateManager.BYPASS_CACHE = false;
        } finally {
            GLSMFramebuffer.glBindRenderbuffer(GL_RENDERBUFFER, 0);
            GLSMFramebuffer.glDeleteRenderbuffers(rbo);
            GLSMFramebuffer.glBindRenderbuffer(GL_RENDERBUFFER, savedRaw);
            GlsmClientArrayState.current().bindRenderbuffer(savedClient);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void vectorIntegerQueriesWriteEveryTrackedComponent() {
        ByteBuffer captureOut = MemoryUtil.memAlloc(16);
        try {
            GLStateManager.glDepthRange(0.25, 0.75);
            GLStateManager.glBlendColor(0.25f, 0.5f, 0.75f, 1.0f);
            GLStateManager.glClearColor(0.1f, 0.2f, 0.3f, 0.4f);

            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;

                int[] range = {-777, -777};
                GLSMQueries.glGetInteger(GL_LINE_WIDTH_RANGE, range);
                assertEquals((int) Math.floor(GlDeviceLimits.lineWidthMin() + 0.5f), range[0]);
                assertEquals((int) Math.floor(GlDeviceLimits.lineWidthMax() + 0.5f), range[1]);
                IntBuffer buffer = BufferUtilsHelper.intBuffer(2, -777);
                GLSMQueries.glGetInteger(GL_POINT_SIZE_RANGE, buffer);
                assertEquals((int) Math.floor(GlDeviceLimits.pointSizeRangeMin() + 0.5f), buffer.get(0));
                assertEquals((int) Math.floor(GlDeviceLimits.pointSizeRangeMax() + 0.5f), buffer.get(1));

                int[] depth = {-777, -777};
                GLSMQueries.glGetInteger(GL_DEPTH_RANGE, depth);
                assertEquals(0, depth[0]);
                assertEquals(1, depth[1]);

                int[] blend = {-777, -777, -777, -777};
                GLSMQueries.glGetInteger(GL_BLEND_COLOR, blend);
                assertEquals((int) (0.25f * (double) Integer.MAX_VALUE), blend[0]);
                assertEquals((int) (0.5f * (double) Integer.MAX_VALUE), blend[1]);
                assertEquals((int) (0.75f * (double) Integer.MAX_VALUE), blend[2]);
                assertEquals(Integer.MAX_VALUE, blend[3]);

                int[] clear = {-777, -777, -777, -777};
                GLSMQueries.glGetInteger(GL_COLOR_CLEAR_VALUE, clear);
                assertEquals((int) (0.1f * (double) Integer.MAX_VALUE), clear[0]);
                assertEquals((int) (0.4f * (double) Integer.MAX_VALUE), clear[3]);
            }
            GLStateManager.BYPASS_CACHE = false;

            // Capture/hint vector route recognizes and writes each multi-component pname.
            long address = MemoryUtil.memAddress(captureOut);
            MemoryUtil.memPutInt(address, -777);
            MemoryUtil.memPutInt(address + 4L, -777);
            MemoryUtil.memPutInt(address + 8L, -777);
            MemoryUtil.memPutInt(address + 12L, -777);
            assertEquals(true, DirectGlCaptureEntry.getIntegers(GL_LINE_WIDTH_RANGE, address));
            assertEquals((int) Math.floor(GlDeviceLimits.lineWidthMin() + 0.5f), MemoryUtil.memGetInt(address));
            assertEquals((int) Math.floor(GlDeviceLimits.lineWidthMax() + 0.5f), MemoryUtil.memGetInt(address + 4L));

            assertEquals(true, DirectGlCaptureEntry.getIntegers(GL_DEPTH_RANGE, address));
            assertEquals(0, MemoryUtil.memGetInt(address));
            assertEquals(1, MemoryUtil.memGetInt(address + 4L));

            assertEquals(true, DirectGlCaptureEntry.getIntegers(GL_BLEND_COLOR, address));
            assertEquals((int) (0.25f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address));
            assertEquals(Integer.MAX_VALUE, MemoryUtil.memGetInt(address + 12L));

            assertEquals(true, DirectGlCaptureEntry.getIntegers(GL_COLOR_CLEAR_VALUE, address));
            assertEquals((int) (0.1f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address));
            assertEquals((int) (0.4f * (double) Integer.MAX_VALUE), MemoryUtil.memGetInt(address + 12L));

            // The bypassed tracker route writes polygon mode's back face and scissor/mask vectors.
            GLSMRasterizer.glPolygonMode(GL_FRONT, GL_LINE);
            GLSMRasterizer.glPolygonMode(GL_BACK, GL_POINT);
            GLSMRasterizer.glScissor(1, 2, 3, 4);
            GLStateManager.glColorMask(true, false, true, false);
            GLStateManager.BYPASS_CACHE = true;
            IntBuffer polygon = BufferUtilsHelper.intBuffer(3, -777);
            GLSMQueries.glGetInteger(GL_POLYGON_MODE, polygon);
            assertEquals(GL_LINE, polygon.get(0));
            assertEquals(GL_POINT, polygon.get(1));
            assertEquals(-777, polygon.get(2));
            IntBuffer scissor = BufferUtilsHelper.intBuffer(4, -777);
            GLSMQueries.glGetInteger(GL_SCISSOR_BOX, scissor);
            assertEquals(1, scissor.get(0));
            assertEquals(4, scissor.get(3));
            IntBuffer mask = BufferUtilsHelper.intBuffer(4, -777);
            GLSMQueries.glGetInteger(GL_COLOR_WRITEMASK, mask);
            assertEquals(1, mask.get(0));
            assertEquals(0, mask.get(1));
            assertEquals(1, mask.get(2));
            assertEquals(0, mask.get(3));
            GLStateManager.BYPASS_CACHE = false;
            GLStateManager.glColorMask(true, true, true, true);
        } finally {
            MemoryUtil.memFree(captureOut);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.glDepthRange(0.0, 1.0);
            GLStateManager.glBlendColor(0.0f, 0.0f, 0.0f, 0.0f);
            GLStateManager.glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL_FILL);
            GLSMRasterizer.glScissor(0, 0, 0, 0);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void glsmActiveUnitAndTextureBindMirrorToNativeLedger() {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        RenderStateTable table = RenderStateTable.current();
        int savedGlsmUnit = GLSMTextures.getActiveTextureUnit();
        int savedNativeUnit = ledger.activeUnit();
        int savedLastBound = ledger.lastBoundTexture();
        int savedTableUnit = table.activeTextureUnit();
        int[] savedLedgerBindings = new int[NativeTextureBindings.UNIT_COUNT];
        int[] savedTableBindings = new int[RenderStateTable.TEXTURE_UNITS];
        for (int unit = 0; unit < savedLedgerBindings.length; unit++) savedLedgerBindings[unit] = ledger.texture2d(unit);
        for (int unit = 0; unit < savedTableBindings.length; unit++) savedTableBindings[unit] = table.boundTextureId(unit);
        int savedGlsm1 = GLSMTextures.getBoundTextureForServerState(1);
        int tex = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + 1);
            assertEquals(1, NativeTextureBindings.current().activeUnit());
            assertEquals(1, table.activeTextureUnit());
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            assertEquals(tex, NativeTextureBindings.current().texture2d(1));
            assertEquals(GL_TEXTURE0 + 1, GLSMQueries.glGetInteger(GL_ACTIVE_TEXTURE));
            assertEquals(GL_TEXTURE0 + 1, DirectGlCaptureEntry.getInteger(GL_ACTIVE_TEXTURE));
            assertEquals(tex, GLSMQueries.glGetInteger(GL_TEXTURE_BINDING_2D));
            assertEquals(tex, DirectGlCaptureEntry.getInteger(GL_TEXTURE_BINDING_2D));
        } finally {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedGlsmUnit));
            GLSMTextures.glDeleteTextures(tex);
            GLSMTextureLifetime.resetForTesting();
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + 1);
            if (savedGlsm1 >= 0) GLSMTextures.glBindTexture(GL_TEXTURE_2D, savedGlsm1);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedGlsmUnit));
            ledger.noteBoundTexture(GL_TEXTURE_2D, savedLastBound);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) {
                ledger.activeUnit(unit);
                ledger.bindTexture2d(savedLedgerBindings[unit]);
            }
            ledger.activeUnit(savedNativeUnit);
            for (int unit = 0; unit < savedTableBindings.length; unit++) table.bindTexture(unit, savedTableBindings[unit]);
            table.setActiveTextureUnit(savedTableUnit);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedGlsmUnit));
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static final class BufferUtilsHelper {
        static IntBuffer intBuffer(int size, int fill) {
            IntBuffer buffer = org.lwjgl.BufferUtils.createIntBuffer(size);
            for (int i = 0; i < size; i++) buffer.put(i, fill);
            return buffer;
        }
    }
}
