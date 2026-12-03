package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.vulkan.ClipControlState;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The execution families of the GL-less surface (fp2 acceptance leg rerun 10,
 * verdict record FP2-LEG-RERUN10-2026-12-01): fp2 issued glDispatchCompute,
 * glMemoryBarrier, glBindBufferBase, nglMultiDrawElementsIndirect and
 * glClipControl at production rates and every call was absorbed by the surface's
 * counted fallback, so the converter's seats for them (the sink dispatch of
 * bundle I, the state tracker's barrier, the clip control ledger) were never
 * reached and the backend's lane3Dispatches stayed 0 in all 142 windows.
 * <p>
 * The static half pins the rewrite: each native of the three families (compute
 * dispatch, memory barrier, indexed buffer binding, indirect draw, clip
 * control) routes to the hint entry of the same name and descriptor, and the
 * rewritten body carries no {@code noteUnrouted} call - the unrouted counter
 * for these families stays 0 when the calls are issued through the surface.
 * The dynamic half calls the hint entries themselves - the exact invokestatic
 * targets the rewrite emits - and reads the destination state back: the clip
 * ledger's accepted/refused counts and the indexed buffer bindings. The
 * converter-side half (routes to the sink, dispatch block resolution, indirect
 * assembly) is pinned in facet-vulkan's DirectGlSurfaceRouteContractTest.
 */
class FacetGllessSurfaceExecutionRouteTest {

    private static final String HINT = "org/soutalab/facet/core/FacetGllessHint.";
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_UNIFORM_BUFFER = 0x8A11;

    // ------------------------------------------------------------ static link

    @Test
    void computeAndIndirectNativesRouteToTheHint() {
        byte[] input = syntheticClass("org/lwjgl/opengl/GL43C",
                new String[] {"glDispatchCompute", "(III)V"},
                new String[] {"glDispatchComputeIndirect", "(J)V"},
                new String[] {"nglMultiDrawArraysIndirect", "(IJII)V"},
                new String[] {"nglMultiDrawElementsIndirect", "(IIJII)V"});
        List<String> calls = transformAndCollect("org.lwjgl.opengl.GL43C", input);
        if (calls == null) {
            return;
        }
        assertEquals(1, Collections.frequency(calls, HINT + "glDispatchCompute (III)V"),
                "glDispatchCompute routes to the hint's dispatch entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glDispatchComputeIndirect (J)V"),
                "glDispatchComputeIndirect routes to the hint's indirect dispatch entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glMultiDrawArraysIndirect (IJII)V"),
                "nglMultiDrawArraysIndirect routes to the hint's arrays-indirect entry");
        assertEquals(1, Collections.frequency(calls, HINT + "glMultiDrawElementsIndirect (IIJII)V"),
                "nglMultiDrawElementsIndirect routes to the hint's elements-indirect entry");
        assertNoUnrouted(calls);
    }

    @Test
    void barrierAndClipNativesRouteToTheHint() {
        List<String> barrier = transformAndCollect("org.lwjgl.opengl.GL42C",
                syntheticClass("org/lwjgl/opengl/GL42C",
                        new String[] {"glMemoryBarrier", "(I)V"}));
        if (barrier == null) {
            return;
        }
        assertEquals(1, Collections.frequency(barrier, HINT + "glMemoryBarrier (I)V"),
                "glMemoryBarrier routes to the hint's barrier entry");
        assertNoUnrouted(barrier);

        List<String> clip = transformAndCollect("org.lwjgl.opengl.GL45C",
                syntheticClass("org/lwjgl/opengl/GL45C",
                        new String[] {"glMemoryBarrierByRegion", "(I)V"},
                        new String[] {"glClipControl", "(II)V"}));
        if (clip == null) {
            return;
        }
        assertEquals(1, Collections.frequency(clip, HINT + "glMemoryBarrierByRegion (I)V"),
                "glMemoryBarrierByRegion routes to the hint's ByRegion entry");
        assertEquals(1, Collections.frequency(clip, HINT + "glClipControl (II)V"),
                "glClipControl routes to the hint's clip control entry");
        assertNoUnrouted(clip);

        List<String> texture = transformAndCollect("org.lwjgl.opengl.GL45C",
                syntheticClass("org/lwjgl/opengl/GL45C",
                        new String[] {"glTextureBarrier", "()V"}));
        if (texture == null) {
            return;
        }
        assertEquals(1, Collections.frequency(texture, HINT + "glTextureBarrier ()V"),
                "glTextureBarrier routes to the hint's texture barrier entry");
        assertNoUnrouted(texture);

        List<String> textureNv = transformAndCollect("org.lwjgl.opengl.NVTextureBarrier",
                syntheticClass("org/lwjgl/opengl/NVTextureBarrier",
                        new String[] {"glTextureBarrierNV", "()V"}));
        if (textureNv == null) {
            return;
        }
        assertEquals(1, Collections.frequency(textureNv, HINT + "glTextureBarrier ()V"),
                "glTextureBarrierNV routes to the same hint entry as the core spelling");
        assertNoUnrouted(textureNv);
    }

    @Test
    void vertexAttribDivisorRoutesToTheHint() {
        // fp2's (B2): the render index sets divisor 1 on its per-instance
        // position attribute through GL33.glVertexAttribDivisor, and the call
        // used to fall to the counted unrouted fallback, so the backend never
        // learned the attribute was per-instance and bounds-checked it as
        // per-vertex (FIX-FP2-B2-BINDING-2026-12-02).
        List<String> calls = transformAndCollect("org.lwjgl.opengl.GL33C",
                syntheticClass("org/lwjgl/opengl/GL33C",
                        new String[] {"glVertexAttribDivisor", "(II)V"}));
        if (calls == null) {
            return;
        }
        assertEquals(1, Collections.frequency(calls, HINT + "glVertexAttribDivisor (II)V"),
                "glVertexAttribDivisor routes to the hint's divisor entry");
        assertNoUnrouted(calls);
    }

    @Test
    void indexedBindingNativesRouteToTheHint() {
        List<String> base = transformAndCollect("org.lwjgl.opengl.GL30C",
                syntheticClass("org/lwjgl/opengl/GL30C",
                        new String[] {"glBindBufferBase", "(III)V"},
                        new String[] {"glBindBufferRange", "(IIIJJ)V"}));
        if (base == null) {
            return;
        }
        assertEquals(1, Collections.frequency(base, HINT + "glBindBufferBase (III)V"),
                "glBindBufferBase routes to the hint's base entry");
        assertEquals(1, Collections.frequency(base, HINT + "glBindBufferRange (IIIJJ)V"),
                "glBindBufferRange routes to the hint's range entry");
        assertNoUnrouted(base);

        List<String> plural = transformAndCollect("org.lwjgl.opengl.GL44C",
                syntheticClass("org/lwjgl/opengl/GL44C",
                        new String[] {"nglBindBuffersBase", "(IIIJ)V"},
                        new String[] {"nglBindBuffersRange", "(IIIJJJ)V"}));
        if (plural == null) {
            return;
        }
        assertEquals(1, Collections.frequency(plural, HINT + "glBindBuffersBase (IIIJ)V"),
                "nglBindBuffersBase routes to the hint's plural base entry");
        assertEquals(1, Collections.frequency(plural, HINT + "glBindBuffersRange (IIIJJJ)V"),
                "nglBindBuffersRange routes to the hint's plural range entry");
        assertNoUnrouted(plural);
    }

    @Test
    void singleAndCountIndirectNativesRouteToTheHint() {
        List<String> single = transformAndCollect("org.lwjgl.opengl.GL40C",
                syntheticClass("org/lwjgl/opengl/GL40C",
                        new String[] {"nglDrawArraysIndirect", "(IJ)V"},
                        new String[] {"nglDrawElementsIndirect", "(IIJ)V"}));
        if (single == null) {
            return;
        }
        assertEquals(1, Collections.frequency(single, HINT + "glDrawArraysIndirect (IJ)V"),
                "nglDrawArraysIndirect routes to the hint's single arrays-indirect entry");
        assertEquals(1, Collections.frequency(single, HINT + "glDrawElementsIndirect (IIJ)V"),
                "nglDrawElementsIndirect routes to the hint's single elements-indirect entry");
        assertNoUnrouted(single);

        List<String> count = transformAndCollect("org.lwjgl.opengl.GL46C",
                syntheticClass("org/lwjgl/opengl/GL46C",
                        new String[] {"nglMultiDrawArraysIndirectCount", "(IJJII)V"},
                        new String[] {"nglMultiDrawElementsIndirectCount", "(IIJJII)V"}));
        if (count == null) {
            return;
        }
        assertEquals(1, Collections.frequency(count, HINT + "glMultiDrawArraysIndirectCount (IJJII)V"),
                "nglMultiDrawArraysIndirectCount routes to the hint's count entry");
        assertEquals(1, Collections.frequency(count, HINT + "glMultiDrawElementsIndirectCount (IIJJII)V"),
                "nglMultiDrawElementsIndirectCount routes to the hint's count entry");
        assertNoUnrouted(count);
    }

    private static void assertNoUnrouted(List<String> calls) {
        assertEquals(0, Collections.frequency(calls, HINT + "noteUnrouted (I)V"),
                "a routed native's rewritten body carries no unrouted count: "
                        + "the surface census for these families stays 0");
    }

    // ------------------------------------------------------------ dynamic link

    @Test
    void hintClipControlReachesTheLedger() {
        ClipControlState state = ClipControlState.current();
        state.resetForTest();
        try {
            FacetGllessHint.glClipControl(ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE);
            assertEquals(1, state.acceptedCount(), "an honourable call is accepted by the ledger");
            assertEquals(ClipControlState.ZERO_TO_ONE, state.depthMode(),
                    "and the depth mode in force is the caller's");
            FacetGllessHint.glClipControl(ClipControlState.UPPER_LEFT, ClipControlState.ZERO_TO_ONE);
            assertEquals(1, state.refusedCount(),
                    "the origin the converter cannot honour is a counted refusal, not a no-op");
            assertEquals(ClipControlState.LOWER_LEFT, state.origin(),
                    "a refused call leaves the state in force untouched");
        } finally {
            state.resetForTest();
        }
    }

    @Test
    void hintIndexedBindingsReachTheConverterState() {
        FacetGllessHint.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 42);
        assertEquals(42, GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 3),
                "glBindBufferBase lands in the indexed binding state the executor resolves");
        FacetGllessHint.glBindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, 43, 16L, 32L);
        assertEquals(43, GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 4),
                "glBindBufferRange lands in the same state");
        FacetGllessHint.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 0);
        FacetGllessHint.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, 0);
    }

    @Test
    void hintPluralBindingsExpandPerElement() {
        IntBuffer buffers = MemoryUtil.memAllocInt(3);
        try {
            buffers.put(new int[] {11, 0, 13}).flip();
            long address = MemoryUtil.memAddress(buffers);
            FacetGllessHint.glBindBuffersBase(GL_UNIFORM_BUFFER, 1, 3, address);
            assertEquals(11, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 1),
                    "the plural form binds element 0 at first + 0");
            assertEquals(0, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 2),
                    "a zero element unbinds its slot");
            assertEquals(13, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3),
                    "the plural form binds element 2 at first + 2");
        } finally {
            MemoryUtil.memFree(buffers);
            FacetGllessHint.glBindBufferBase(GL_UNIFORM_BUFFER, 1, 0);
            FacetGllessHint.glBindBufferBase(GL_UNIFORM_BUFFER, 3, 0);
        }
    }

    @Test
    void rawMatrixPointerNativesRouteToTheHint() {
        byte[] input = syntheticClass("org/lwjgl/opengl/GL11",
                new String[] {"nglMultMatrixf", "(J)V"},
                new String[] {"nglMultMatrixd", "(J)V"},
                new String[] {"nglLoadMatrixf", "(J)V"},
                new String[] {"nglLoadMatrixd", "(J)V"});
        List<String> calls = transformAndCollect("org.lwjgl.opengl.GL11", input);
        if (calls == null) {
            return;
        }
        assertTrue(calls.contains(HINT + "glMultMatrixf (J)V"), "nglMultMatrixf routes to hint: " + calls);
        assertTrue(calls.contains(HINT + "glMultMatrixd (J)V"), "nglMultMatrixd routes to hint: " + calls);
        assertTrue(calls.contains(HINT + "glLoadMatrixf (J)V"), "nglLoadMatrixf routes to hint: " + calls);
        assertTrue(calls.contains(HINT + "glLoadMatrixd (J)V"), "nglLoadMatrixd routes to hint: " + calls);
        assertTrue(calls.stream().noneMatch(c -> c.contains("noteUnrouted")),
                "raw matrix pointer natives must not fall into noteUnrouted: " + calls);
    }

    @Test
    void rawMultMatrixfPropagatesOnlyUnderZeroToOneProjection() {
        ClipControlState.current().resetForTest();
        Lane2StateMirror mirror = Lane2StateMirror.current();
        mirror.setMatrixMode(0x1701); // GL_PROJECTION
        mirror.loadIdentity();

        // Infinite-far reversed-Z matrix (FP2 MatrixHelper.reversedZ shape: m[10]=0.0, m[11]=-1.0, m[14]=+0.05)
        float[] reversedZ = new float[] {
                0.8f, 0.0f, 0.0f, 0.0f,
                0.0f, 1.4f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, -1.0f,
                0.0f, 0.0f, 0.05f, 0.0f
        };
        FloatBuffer buf = MemoryUtil.memAllocFloat(16);
        try {
            buf.put(reversedZ).flip();
            long addr = MemoryUtil.memAddress(buf);

            // 1. In forward-Z (NEGATIVE_ONE_TO_ONE), raw glMultMatrixf must be a no-op on the mirror.
            FacetGllessHint.glMultMatrixf(addr);
            float[] projForward = mirror.immediate().matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
            assertEquals(1.0f, projForward[10], 1e-6f, "forward-Z mode must leave projection untouched");

            // 2. Enter ZERO_TO_ONE: inside GLU_PERSPECTIVE_ACTIVE it must still be a no-op.
            FacetGllessHint.glClipControl(ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE);
            Lane2StateMirror.GLU_PERSPECTIVE_ACTIVE.set(Boolean.TRUE);
            try {
                FacetGllessHint.glMultMatrixf(addr);
            } finally {
                Lane2StateMirror.GLU_PERSPECTIVE_ACTIVE.remove();
            }
            float[] projGuarded = mirror.immediate().matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
            assertEquals(1.0f, projGuarded[10], 1e-6f, "GLU_PERSPECTIVE_ACTIVE must guard against double-apply");

            // 3. Under ZERO_TO_ONE + GL_PROJECTION outside gluPerspective, it propagates to the mirror.
            FacetGllessHint.glMultMatrixf(addr);
            float[] projReversed = mirror.immediate().matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
            assertEquals(0.0f, projReversed[10], 1e-6f, "reversed-Z m[10] must reach Lane2StateMirror");
            assertEquals(-1.0f, projReversed[11], 1e-6f, "reversed-Z m[11] must reach Lane2StateMirror");
            assertEquals(0.05f, projReversed[14], 1e-6f, "reversed-Z m[14] must reach Lane2StateMirror");

            // 4. On GL_MODELVIEW, it must not touch MODELVIEW.
            mirror.setMatrixMode(0x1700);
            mirror.loadIdentity();
            FacetGllessHint.glMultMatrixf(addr);
            float[] mv = mirror.immediate().matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
            assertEquals(1.0f, mv[10], 1e-6f, "MODELVIEW must stay untouched by ZERO_TO_ONE projection route");
        } finally {
            MemoryUtil.memFree(buf);
            ClipControlState.current().resetForTest();
            mirror.setMatrixMode(0x1701);
            mirror.loadIdentity();
            mirror.setMatrixMode(0x1700);
            mirror.loadIdentity();
        }
    }

    @Test
    void clearStencilAndStencilStateNativesRouteToHintAndReachDirectGlStateTracker() {
        byte[] input = syntheticClass("org/lwjgl/opengl/GL11C",
                new String[]{"glClearStencil", "(I)V"},
                new String[]{"glStencilFunc", "(III)V"},
                new String[]{"glStencilOp", "(III)V"},
                new String[]{"glStencilMask", "(I)V"});
        List<String> calls = transformAndCollect("org.lwjgl.opengl.GL11C", input);
        if (calls == null) {
            return;
        }
        assertTrue(calls.contains("org/soutalab/facet/core/FacetGllessHint.glClearStencil (I)V"),
                "glClearStencil must route to FacetGllessHint.glClearStencil, got: " + calls);
        assertTrue(calls.contains("org/soutalab/facet/core/FacetGllessHint.glStencilFunc (III)V"),
                "glStencilFunc must route to FacetGllessHint.glStencilFunc, got: " + calls);
        assertTrue(calls.contains("org/soutalab/facet/core/FacetGllessHint.glStencilOp (III)V"),
                "glStencilOp must route to FacetGllessHint.glStencilOp, got: " + calls);
        assertTrue(calls.contains("org/soutalab/facet/core/FacetGllessHint.glStencilMask (I)V"),
                "glStencilMask must route to FacetGllessHint.glStencilMask, got: " + calls);

        var exec = org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
        int prevClear = exec.getInteger(0x0B91);
        try {
            FacetGllessHint.glClearStencil(127);
            assertEquals(127, exec.getInteger(0x0B91),
                    "FacetGllessHint.glClearStencil must reach DirectGlStateTracker.clearStencil");
            FacetGllessHint.glStencilFunc(0x0203, 2, 127); // GL_LEQUAL
            assertEquals(0x0203, exec.getInteger(0x0B92)); // GL_STENCIL_FUNC
            assertEquals(2, exec.getInteger(0x0B97));      // GL_STENCIL_REF
            assertEquals(127, exec.getInteger(0x0B93));    // GL_STENCIL_VALUE_MASK
            FacetGllessHint.glStencilOp(0x1E00, 0x1E00, 0x1E01); // KEEP, KEEP, REPLACE
            assertEquals(0x1E01, exec.getInteger(0x0B96)); // GL_STENCIL_PASS_DEPTH_PASS
            FacetGllessHint.glStencilMask(255);
            assertEquals(255, exec.getInteger(0x0B98));    // GL_STENCIL_WRITEMASK
        } finally {
            FacetGllessHint.glClearStencil(prevClear);
            FacetGllessHint.glStencilFunc(0x0207, 0, 0xFFFFFFFF);
            FacetGllessHint.glStencilOp(0x1E00, 0x1E00, 0x1E00);
            FacetGllessHint.glStencilMask(0xFFFFFFFF);
        }
    }

    // ------------------------------------------------------------ synthetic GL

    /**
     * Runs the transformer over the synthetic class and returns its method
     * calls, or null when this runtime's ASM cannot build ASM9 visitors (the
     * transformer must then fail open, which is asserted instead).
     */
    private static List<String> transformAndCollect(String className, byte[] input) {
        byte[] result = new FacetGllessNativeTransformer().transform(className, null, input);
        if (!asm9VisitorsSupported()) {
            assertSame(input, result,
                    "with no ASM9 support the native transformer must fail open");
            return null;
        }
        assertTrue(result != input, "the transformer rewrote the synthetic class");
        return methodCalls(result);
    }

    /** A minimal LWJGL3-shaped class holding the given natives, and nothing else. */
    private static byte[] syntheticClass(String internalName, String[]... natives) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null,
                "java/lang/Object", null);
        for (String[] nativeMethod : natives) {
            MethodVisitor method = writer.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE,
                    nativeMethod[0], nativeMethod[1], null, null);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** Whether this runtime's ASM accepts ASM9 visitors (see the create-program route test). */
    private static boolean asm9VisitorsSupported() {
        try {
            new ClassVisitor(9 << 16, null) {
            };
            return true;
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }

    /** Every method call in the class, as {@code owner.name descriptor}, in instruction order. */
    private static List<String> methodCalls(byte[] bytes) {
        List<String> calls = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM5) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String calledName,
                                                String calledDescriptor, boolean isInterface) {
                        calls.add(owner + "." + calledName + " " + calledDescriptor);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return calls;
    }
}
