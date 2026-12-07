package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMVertexInput;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;
import org.soutalab.facet.glcompat.recording.ImmediateModeRecorder;
import org.soutalab.facet.vulkan.FramebufferBindings;

/**
 * The recording-side contract for the address-form client arrays behind play item 21
 * (GVCR2 / Flan's invisible entities, 2026-12-07).
 * <p>
 * Both mods draw their display lists through LWJGL buffer-overload GL calls, which the
 * transformer routes to the long-pointer entry points, so every attribute arrives at the
 * VAO as a raw memory address: no ARRAY_BUFFER, no buffer object ({@code VAOManager.store}
 * keeps it as {@code clientAddress}). The live path reads that form through
 * {@code VAOManager.uploadClientArraysToVBO}; the display-list recorder read only the VBO
 * and ByteBuffer forms, skipped the attribute, built no position reader and dropped the
 * draw at compile time - the compiled list kept its state commands and replayed as
 * nothing, the same silent record-time loss the 0.3 line fixed twice (eeb6b1d0e for the
 * client-array lists, 14c9ee397 for list registration and the uploader hook).
 * <p>
 * This test drives the production pointer setters and the production recorder against one
 * interleaved allocation in the GVCLib Tessellator2 layout (stride 32: position float x3
 * at 0, UV float x2 at 12, colour ubyte x4 normalised at 20, normal byte x3 at 24,
 * lightmap short x2 at 28) and pins both halves of the fix: the draw is recorded with all
 * four lit attributes intact, and a draw with no position attribute is still dropped -
 * but now counted by the recorder's loss census instead of vanishing silently.
 */
final class ClientArrayListRecordContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_BYTE = 0x1400;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_SHORT = 0x1402;
    private static final int GL_VERTEX_ARRAY = 0x8074;
    private static final int GL_COLOR_ARRAY = 0x8076;
    private static final int GL_NORMAL_ARRAY = 0x8075;
    private static final int GL_TEXTURE_COORD_ARRAY = 0x8078;
    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_TEXTURE1 = 0x84C1;

    /** Interleaved vertex stride of the GVCLib Tessellator2 layout. */
    private static final int STRIDE = 32;

    private DirectGlExecutorTest.FakeSink sink;
    private ByteBuffer vertices;

    @BeforeEach
    void connectProductionSink() {
        FramebufferBindings.current().reset();
        this.sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor.EXECUTOR.setSink(this.sink);
        GLContextState ctx = GLStateManager.ctx();
        if (!ctx.vaos.isInitialized()) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
        // No ARRAY_BUFFER bound: the pointer arguments below are memory addresses,
        // which is what puts the attributes in the address form this contract is about.
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    @AfterEach
    void disconnect() {
        GLStateManager.glClientActiveTexture(GL_TEXTURE1);
        GLStateManager.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        GLStateManager.glClientActiveTexture(GL_TEXTURE0);
        GLStateManager.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        GLStateManager.glDisableClientState(GL_NORMAL_ARRAY);
        GLStateManager.glDisableClientState(GL_COLOR_ARRAY);
        GLStateManager.glDisableClientState(GL_VERTEX_ARRAY);
        if (this.vertices != null) {
            MemoryUtil.memFree(this.vertices);
            this.vertices = null;
        }
        DirectGlExecutor.EXECUTOR.setSink(null);
        FramebufferBindings.current().reset();
    }

    @Test
    void addressFormInterleavedDrawIsRecordedWithAllLitAttributes() {
        this.vertices = interleavedTriangle();
        long base = MemoryUtil.memAddress(this.vertices);

        GLStateManager.glEnableClientState(GL_VERTEX_ARRAY);
        GLStateManager.glEnableClientState(GL_COLOR_ARRAY);
        GLStateManager.glEnableClientState(GL_NORMAL_ARRAY);
        GLStateManager.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glVertexPointer(3, GL_FLOAT, STRIDE, base);
        GLSMVertexInput.glTexCoordPointer(2, GL_FLOAT, STRIDE, base + 12);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, STRIDE, base + 20);
        GLSMVertexInput.glNormalPointer(GL_BYTE, STRIDE, base + 24);
        GLStateManager.glClientActiveTexture(GL_TEXTURE1);
        GLStateManager.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glTexCoordPointer(2, GL_SHORT, STRIDE, base + 28);
        GLStateManager.glClientActiveTexture(GL_TEXTURE0);

        int callsBefore = ImmediateModeRecorder.dlrecProcessCalls();
        int addressBefore = ImmediateModeRecorder.dlrecAddressAttribsRead();
        int noPositionBefore = ImmediateModeRecorder.dlrecNullNoPosition();
        int emptyBefore = ImmediateModeRecorder.dlrecNullEmpty();

        DirectTessellator result = ImmediateModeRecorder.processDrawArraysFromAttribs(GL_TRIANGLES, 0, 3);

        assertNotNull(result, "an address-form client-array draw must be recorded, not dropped");
        assertEquals(3, result.getVertexCount(), "all three vertices are recorded");
        assertTrue(result.hasTexture(), "UV0 was read");
        assertTrue(result.hasColor(), "the colour attribute was read");
        assertTrue(result.hasNormals(), "the normal attribute was read");
        assertTrue(result.hasBrightness(), "the lightmap attribute was read");

        ByteBuffer packed = result.allocateBufferCopy();
        int vertexSize = result.getVertexFormat().getVertexSize();
        float[][] positions = {{1f, 2f, 3f}, {4f, 5f, 6f}, {7f, 8f, 9f}};
        for (int i = 0; i < 3; i++) {
            assertEquals(positions[i][0], packed.getFloat(i * vertexSize), 0.0f, "vertex " + i + " x");
            assertEquals(positions[i][1], packed.getFloat(i * vertexSize + 4), 0.0f, "vertex " + i + " y");
            assertEquals(positions[i][2], packed.getFloat(i * vertexSize + 8), 0.0f, "vertex " + i + " z");
        }
        // The tessellator's current attributes after the draw are the last vertex's.
        assertEquals(0.25, result.getLastTextureU(), 0.0, "last vertex U");
        assertEquals(0.75, result.getLastTextureV(), 0.0, "last vertex V");
        assertEquals(0xFFFF0000, result.getPackedColor(), "last vertex colour (0, 0, 255, 255)");
        assertEquals(127 << 16, result.getPackedNormal(), "last vertex normal (0, 0, 1)");
        assertEquals((180 << 16) | 200, result.getPackedBrightness(), "last vertex lightmap (200, 180)");

        assertEquals(callsBefore + 1, ImmediateModeRecorder.dlrecProcessCalls());
        assertEquals(addressBefore + 5, ImmediateModeRecorder.dlrecAddressAttribsRead(),
                "all five attributes were read through the address form");
        assertEquals(noPositionBefore, ImmediateModeRecorder.dlrecNullNoPosition());
        assertEquals(emptyBefore, ImmediateModeRecorder.dlrecNullEmpty());
    }

    @Test
    void drawWithoutPositionAttributeIsDroppedButCounted() {
        this.vertices = interleavedTriangle();
        long base = MemoryUtil.memAddress(this.vertices);

        GLStateManager.glDisableClientState(GL_VERTEX_ARRAY);
        GLStateManager.glEnableClientState(GL_COLOR_ARRAY);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, STRIDE, base + 20);

        int callsBefore = ImmediateModeRecorder.dlrecProcessCalls();
        int noPositionBefore = ImmediateModeRecorder.dlrecNullNoPosition();

        DirectTessellator result = ImmediateModeRecorder.processDrawArraysFromAttribs(GL_TRIANGLES, 0, 3);

        assertNull(result, "a draw with no position attribute still produces nothing");
        assertEquals(callsBefore + 1, ImmediateModeRecorder.dlrecProcessCalls());
        assertEquals(noPositionBefore + 1, ImmediateModeRecorder.dlrecNullNoPosition(),
                "and the loss is counted by the census instead of staying silent");
    }

    /** One triangle in the interleaved layout described in the class comment. */
    private static ByteBuffer interleavedTriangle() {
        ByteBuffer data = MemoryUtil.memAlloc(3 * STRIDE);
        float[][] positions = {{1f, 2f, 3f}, {4f, 5f, 6f}, {7f, 8f, 9f}};
        float[][] uvs = {{0f, 0f}, {0.5f, 0.5f}, {0.25f, 0.75f}};
        int[][] colours = {{255, 0, 0, 255}, {0, 255, 0, 255}, {0, 0, 255, 255}};
        int[][] lightmaps = {{0, 0}, {100, 120}, {200, 180}};
        for (int i = 0; i < 3; i++) {
            int at = i * STRIDE;
            data.putFloat(at, positions[i][0]);
            data.putFloat(at + 4, positions[i][1]);
            data.putFloat(at + 8, positions[i][2]);
            data.putFloat(at + 12, uvs[i][0]);
            data.putFloat(at + 16, uvs[i][1]);
            for (int c = 0; c < 4; c++) {
                data.put(at + 20 + c, (byte) colours[i][c]);
            }
            data.put(at + 24, (byte) 0);
            data.put(at + 25, (byte) 0);
            data.put(at + 26, (byte) 127);
            data.putShort(at + 28, (short) lightmaps[i][0]);
            data.putShort(at + 30, (short) lightmaps[i][1]);
        }
        return data;
    }
}
