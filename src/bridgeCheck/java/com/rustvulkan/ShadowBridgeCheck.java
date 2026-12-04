/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;

/**
 * Pure-Java shadow geometry checks: the captured BufferBuilder bytes, the appended
 * GL_CURRENT_NORMAL attribute, and the DynamicMesh change/retire record discipline.
 * No GL context is touched; mixin dispatch and suppression are not exercised here.
 */
final class ShadowBridgeCheck {

    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT;

    private ShadowBridgeCheck() { }

    /** Builds a real BufferBuilder without GLAllocation/GL: Unsafe allocation plus the
     * same fields its constructor would set — the byte layout is written by hand. */
    private static BufferBuilder quad(int alpha) throws Exception {
        BufferBuilder b = (BufferBuilder) unsafe().allocateInstance(BufferBuilder.class);
        java.nio.ByteBuffer data = java.nio.ByteBuffer.allocateDirect(96).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        float[][] p = {{-.5f, 0, -.5f}, {-.5f, 0, .5f}, {.5f, 0, .5f}, {.5f, 0, -.5f}};
        float[][] t = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
        for (int i = 0; i < 4; i++) {
            data.putFloat(p[i][0]).putFloat(p[i][1]).putFloat(p[i][2])
                    .putFloat(t[i][0]).putFloat(t[i][1])
                    .put((byte) 255).put((byte) 255).put((byte) 255).put((byte) alpha);
        }
        set(b, "byteBuffer", data);
        set(b, "vertexCount", 4);
        set(b, "drawMode", 7);
        set(b, "vertexFormat", DefaultVertexFormats.POSITION_TEX_COLOR);
        return b;
    }

    static void run(FeedBuffer feed, MemorySegment buffer) throws Exception {
        BufferBuilder b = quad(128);
        int pos = b.getByteBuffer().position();
        int limit = b.getByteBuffer().limit();
        EntityCapture.CapturedDraw draw = EntityCapture.captureGeometry(b, new float[] {0, 1, 0});
        check(draw != null, "POSITION_TEX_COLOR quad captures");
        check(b.getByteBuffer().position() == pos && b.getByteBuffer().limit() == limit,
                "capture leaves source position/limit untouched");
        check(draw.vertices() == 4 && draw.stride() == 36, "stride 24 + appended normal3");
        check(draw.elements().length == 16 && draw.elements()[12] == 1 && draw.elements()[14] == 3
                && draw.elements()[15] == 24, "normal element appended at old stride");
        // Original 24-byte vertex bytes are byte-identical; normals land at offset 24.
        java.nio.ByteBuffer src = b.getByteBuffer().duplicate();
        byte[] expected = new byte[96];
        src.position(0);
        src.get(expected);
        for (int v = 0; v < 4; v++) {
            for (int i = 0; i < 24; i++) {
                check(draw.bytes()[v * 36 + i] == expected[v * 24 + i], "vertex bytes preserved");
            }
            check(Float.intBitsToFloat(readInt(draw.bytes(), v * 36 + 24)) == 0f
                    && Float.intBitsToFloat(readInt(draw.bytes(), v * 36 + 28)) == 1f
                    && Float.intBitsToFloat(readInt(draw.bytes(), v * 36 + 32)) == 0f,
                    "current normal appended per vertex");
        }
        feed.discard();
        EntityCapture.DynamicMesh mesh = new EntityCapture.DynamicMesh(9001);
        check(mesh.update(feed, draw), "first update writes geometry");
        check((long) field(FeedBuffer.class, "position", feed) == 252,
                "RESET(12) + GL_LIST(32 + 64 + 144)");
        check(buffer.get(I32, 0) == FeedBuffer.TAG_GL_LIST_RESET && buffer.get(I32, 8) == 9001
                && buffer.get(I32, 12) == FeedBuffer.TAG_GL_LIST && buffer.get(I32, 20) == 9001,
                "reset then list under the stable handle");
        Files.write(Path.of("build", "bridge-check", "shadow-geometry.bin"),
                buffer.asSlice(0, 252).toArray(ValueLayout.JAVA_BYTE));
        check(mesh.update(feed, draw) && (long) field(FeedBuffer.class, "position", feed) == 252,
                "identical geometry emits nothing");
        EntityCapture.CapturedDraw replaced = EntityCapture.captureGeometry(quad(64), new float[] {0, 1, 0});
        check(replaced != null && mesh.update(feed, replaced)
                && (long) field(FeedBuffer.class, "position", feed) == 504, "new alpha rewrites");
        mesh.retire(feed);
        check((long) field(FeedBuffer.class, "position", feed) == 516, "retire emits RESET once");
        mesh.retire(feed);
        check((long) field(FeedBuffer.class, "position", feed) == 516, "second retire is silent");
        // Rejections: wrong draw mode, nonfinite normal, unsupported format.
        BufferBuilder tri = (BufferBuilder) unsafe().allocateInstance(BufferBuilder.class);
        set(tri, "byteBuffer", java.nio.ByteBuffer.allocateDirect(24).order(java.nio.ByteOrder.LITTLE_ENDIAN));
        set(tri, "vertexCount", 1);
        set(tri, "drawMode", 4);
        set(tri, "vertexFormat", DefaultVertexFormats.POSITION_TEX_COLOR);
        check(EntityCapture.captureGeometry(tri, new float[] {0, 1, 0}) == null, "incomplete triangle rejected");
        check(EntityCapture.captureGeometry(quad(1), new float[] {0, Float.NaN, 0}) == null, "nonfinite normal rejected");
        BufferBuilder wrong = (BufferBuilder) unsafe().allocateInstance(BufferBuilder.class);
        set(wrong, "byteBuffer", java.nio.ByteBuffer.allocateDirect(96).order(java.nio.ByteOrder.LITTLE_ENDIAN));
        set(wrong, "vertexCount", 4);
        set(wrong, "drawMode", 7);
        set(wrong, "vertexFormat", DefaultVertexFormats.POSITION_COLOR);
        check(EntityCapture.captureGeometry(wrong, new float[] {0, 1, 0}) == null, "missing UV rejected");
        // Rejection on a shorter-limit source and nonfinite positions: null, no feed writes.
        BufferBuilder shortSrc = quad(128);
        shortSrc.getByteBuffer().limit(48);
        check(EntityCapture.captureGeometry(shortSrc, new float[] {0, 1, 0}) == null, "short-limit source rejected");
        java.nio.ByteBuffer bad = shortSrc.getByteBuffer().duplicate();
        bad.putFloat(4, Float.NaN); // corrupts vertex 0's y position
        check(EntityCapture.captureGeometry(shortSrc, new float[] {0, 1, 0}) == null, "short-limit still rejected");
        BufferBuilder nan = quad(128);
        nan.getByteBuffer().putFloat(4, Float.NaN);
        check(EntityCapture.captureGeometry(nan, new float[] {0, 1, 0}) == null, "nonfinite position rejected");
        feed.discard();
        check(EntityCapture.captureGeometry(nan, new float[] {0, 1, 0}) == null
                && (long) field(FeedBuffer.class, "position", feed) == 0, "rejections never emit partial records");

        // Pure suppression lifecycle — reflection-seeded state, no GL calls.
        var pending = ShadowCapture.class.getDeclaredField("pendingSkip");
        pending.setAccessible(true);
        var depthF = ShadowCapture.class.getDeclaredField("depth");
        depthF.setAccessible(true);
        var meshes = (Map<Integer, EntityCapture.DynamicMesh>) field(ShadowCapture.class, "MESHES", null);
        var seen = (Set<Integer>) field(ShadowCapture.class, "SEEN", null);
        pending.setBoolean(null, true);
        check(ShadowCapture.consumeSuppression() && !ShadowCapture.consumeSuppression(), "pending consumed exactly once");
        pending.setBoolean(null, true);
        ShadowCapture.afterDraw();
        check(!ShadowCapture.consumeSuppression(), "afterDraw clears pending");
        pending.setBoolean(null, true);
        ShadowCapture.begin(42, true);
        ShadowCapture.end();
        check(!ShadowCapture.consumeSuppression(), "end clears pending at outer scope");
        pending.setBoolean(null, true);
        ShadowCapture.clearScope();
        check(!ShadowCapture.consumeSuppression() && depthF.getInt(null) == 0, "clearScope clears pending and depth");
        ShadowCapture.begin(7, true);
        ShadowCapture.begin(8, true); // nested scope
        ShadowCapture.onDraw(null);
        check(!ShadowCapture.consumeSuppression(), "nested depth falls back, no suppression");
        ShadowCapture.end();
        ShadowCapture.end();
        // finishFrame retires an unseen mesh once, keeps a seen one.
        var entityId = ShadowCapture.class.getDeclaredField("currentEntity");
        entityId.setAccessible(true);
        EntityCapture.DynamicMesh kept = new EntityCapture.DynamicMesh(9101);
        EntityCapture.DynamicMesh gone = new EntityCapture.DynamicMesh(9102);
        EntityCapture.CapturedDraw seed = EntityCapture.captureGeometry(quad(128), new float[] {0, 1, 0});
        kept.update(feed, seed);
        gone.update(feed, seed);
        long before = (long) field(FeedBuffer.class, "position", feed);
        meshes.put(1, kept);
        meshes.put(2, gone);
        seen.add(1);
        ShadowCapture.finishFrame();
        check(!meshes.containsKey(2) && meshes.containsKey(1), "unseen mesh retired and removed");
        check((long) field(FeedBuffer.class, "position", feed) == before + 12, "retire emitted exactly one RESET");
        seen.clear();
        ShadowCapture.reset();
        check(meshes.isEmpty() && seen.isEmpty() && !ShadowCapture.consumeSuppression(), "reset clears cache without records");
        // Material.opaque fog flag: default on, explicit off honoured.
        check(EntityModels.Material.opaque(7, 0).flags() == 54 + EntityDrawState.FOG, "opaque defaults FOG on");
        check(EntityModels.Material.opaque(7, 0, false).flags() == 54, "explicit fog-off is honoured");
        feed.discard();
    }

    private static sun.misc.Unsafe unsafe() throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static int readInt(byte[] data, int offset) {
        return data[offset] & 255 | (data[offset + 1] & 255) << 8 | (data[offset + 2] & 255) << 16 | (data[offset + 3] & 255) << 24;
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Class<?> owner, String name, Object instance) throws Exception {
        var f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(instance);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new IllegalStateException("shadow bridge check: " + what);
        }
    }
}
