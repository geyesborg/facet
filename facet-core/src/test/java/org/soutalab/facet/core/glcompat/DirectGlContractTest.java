package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ClearSpec;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.FramebufferOps;

import org.soutalab.facet.core.state.RenderStateKey;

/**
 * The value types of interface 3's sink surface: span arithmetic and validation, draw command
 * shapes, and handle validity.
 */
class DirectGlContractTest {

    @Test
    void spansValidateAndMeasure() {
        VertexBindingSpan vertices = new VertexBindingSpan(9L, 64L, 32, 100);
        assertEquals(3200L, vertices.byteLength());
        assertThrows(IllegalArgumentException.class, () -> new VertexBindingSpan(0L, 0L, 32, 1));
        assertThrows(IllegalArgumentException.class, () -> new VertexBindingSpan(9L, 0L, 0, 1));
        IndexSpan indices = new IndexSpan(9L, 0L, 36, IndexSpan.IndexType.UINT32);
        assertEquals(144L, indices.byteLength());
        assertEquals(2, IndexSpan.IndexType.UINT16.byteSize());
    }

    @Test
    void drawCommandFactoriesZeroTheUnusedHalf() {
        DrawCommand draw = DrawCommand.draw(24, 3);
        assertFalse(draw.indexed());
        assertEquals(24, draw.vertexCount());
        assertEquals(0, draw.indexCount());
        assertEquals(1, draw.instanceCount());
        DrawCommand indexed = DrawCommand.drawIndexed(36, 6, 2);
        assertTrue(indexed.indexed());
        assertEquals(36, indexed.indexCount());
        assertEquals(0, indexed.vertexCount());
        assertThrows(IllegalArgumentException.class, () -> DrawCommand.drawIndexed(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> DrawCommand.draw(0, 0));
    }

    @Test
    void drawStateAndHandlesCarryTheirInvariants() {
        DirectGlDrawState state = new DirectGlDrawState(
                RenderStateKey.DEFAULT, 5L, PrimitiveTopology.TRIANGLES, 0);
        assertEquals(PrimitiveTopology.TRIANGLES, state.topology());
        assertThrows(IllegalArgumentException.class, () -> new DirectGlDrawState(
                RenderStateKey.DEFAULT, 5L, PrimitiveTopology.TRIANGLES, -1));
        assertFalse(ComputeProgramHandle.NONE.isValid());
        assertTrue(new ComputeProgramHandle(3L).isValid());
    }

    @Test
    void shaderOpsReceivesThePackedBlockAndRetainsItsOwnSnapshot() {
        class ShaderSeat implements DirectGlVulkanSink.ShaderOps {
            long program;
            byte[] snapshot;

            @Override
            public long createProgram(org.soutalab.facet.core.shader.SpirvModuleBundle bundle) { return 42; }

            @Override
            public ComputeProgramHandle createComputeProgram(org.soutalab.facet.core.shader.SpirvModuleBundle bundle) {
                return ComputeProgramHandle.NONE;
            }

            @Override
            public void uploadUniforms(long handle, java.lang.foreign.MemorySegment values) {
                program = handle;
                snapshot = values.toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
            }

            @Override
            public void destroyProgram(long handle) {}

            @Override
            public void registerProgramAttribs(long handle, DirectGlVulkanSink.AttribDesc[] attribs) {}
        }
        var sink = new ShaderSeat();
        byte[] block = new byte[32];
        block[16] = 9;
        sink.uploadUniforms(42, java.lang.foreign.MemorySegment.ofArray(block));
        block[16] = 12;
        assertEquals(42, sink.program);
        assertEquals(32, sink.snapshot.length);
        assertEquals(9, sink.snapshot[16]);
    }

    @Test
    void programDeclarationsAndExtendedStateRideTheContract() {
        // Stage 0 of the DirectGl split: the former side channel's operations are contract
        // surface now. The two resource declarations stay default (a sink without sampler
        // programs accepts and drops them); the attrib declaration is abstract.
        class DeclarationSeat implements DirectGlVulkanSink.ShaderOps {
            DirectGlVulkanSink.AttribDesc[] attribs;
            int samplerCount = -1;
            long[] samplerTextures;

            @Override
            public long createProgram(org.soutalab.facet.core.shader.SpirvModuleBundle bundle) { return 7; }

            @Override
            public ComputeProgramHandle createComputeProgram(org.soutalab.facet.core.shader.SpirvModuleBundle bundle) {
                return ComputeProgramHandle.NONE;
            }

            @Override
            public void destroyProgram(long handle) {}

            @Override
            public void registerProgramAttribs(long handle, DirectGlVulkanSink.AttribDesc[] declared) {
                attribs = declared;
            }

            @Override
            public void registerProgramResources(long handle, int samplers, int fragmentOutputs) {
                samplerCount = samplers;
            }

            @Override
            public void setProgramSamplerTextures(long handle, long[] textures) {
                samplerTextures = textures;
            }
        }
        var seat = new DeclarationSeat();
        var declared = new DirectGlVulkanSink.AttribDesc[] {
                new DirectGlVulkanSink.AttribDesc(0, 100), new DirectGlVulkanSink.AttribDesc(1, 103)};
        seat.registerProgramAttribs(7, declared);
        seat.registerProgramResources(7, 2, 1);
        seat.setProgramSamplerTextures(7, new long[] {11L, 12L});
        assertEquals(declared, seat.attribs);
        assertEquals(2, seat.samplerCount);
        assertEquals(12L, seat.samplerTextures[1]);

        var state = DirectGlVulkanSink.ExtendedFixedState.of(
                1, 0, 1, 0, 0, 0, 0.0f, 0.0f, 0.0f, 0.0f, 1, 3, 7, 0, -1, -1, 0, 0, 0,
                7, 0, -1, -1, 0, 0, 0,
                true, false, 0.0f, 0.0f, 0, 0, 0, 0, false, 0, 0, -1, -1, 1.0f, 0.0f, 1.0f, 1.0f);
        assertEquals(DirectGlVulkanSink.ExtendedFixedState.DEFAULT, state);
        // The point size (R-239 A-6) rides the state - a change must re-push the state to the
        // sink, so the records differ - but stays out of the pipeline hash, so the pipeline
        // cache never rebuilds over a glPointSize call.
        var sized = DirectGlVulkanSink.ExtendedFixedState.of(
                1, 0, 1, 0, 0, 0, 0.0f, 0.0f, 0.0f, 0.0f, 1, 3, 7, 0, -1, -1, 0, 0, 0,
                7, 0, -1, -1, 0, 0, 0,
                true, false, 0.0f, 0.0f, 0, 0, 0, 0, false, 0, 0, -1, -1, 1.0f, 0.0f, 1.0f, 4.0f);
        assertEquals(state.hash(), sized.hash());
        assertNotEquals(state, sized);
        assertEquals(4.0f, sized.pointSize());
        assertEquals(4.0f, sized.withDynamic(4, 5, 640, 480, 0, 0, 640, 480, 2.0f, 0.25f, 0.75f).pointSize(),
                "withDynamic replaces the dynamic rects, not the point size");
        // R-136: DEFAULT is documented as GL's defaults translated, so its depth compare is
        // VK_COMPARE_OP_LESS (1) - it carried LESS_OR_EQUAL (3) against its own javadoc.
        assertEquals(1, DirectGlVulkanSink.ExtendedFixedState.DEFAULT.depthFunc());
        var moved = state.withDynamic(4, 5, 640, 480, 0, 0, 640, 480, 2.0f, 0.25f, 0.75f);
        assertEquals(state.hash(), moved.hash());
        assertEquals(640, moved.viewportWidth());
        // The per-attachment blend form is pipeline state: a deviating buffer must
        // separate both the record and the pipeline hash from the uniform form, and
        // withDynamic must carry it through untouched.
        assertTrue(state.perAttachmentBlend().isEmpty());
        var perBuffer = DirectGlVulkanSink.ExtendedFixedState.of(
                1, 0, 1, 0, 0, 0, 0.0f, 0.0f, 0.0f, 0.0f, 1, 3, 7, 0, -1, -1, 0, 0, 0,
                7, 0, -1, -1, 0, 0, 0,
                true, false, 0.0f, 0.0f, 0, 0, 0, 0, false, 0, 0, -1, -1, 1.0f, 0.0f, 1.0f, 1.0f,
                List.of(new DirectGlVulkanSink.ExtendedFixedState.AttachmentBlend(
                        true, 1, 0, 1, 0, 0, 0, 0xF),
                        new DirectGlVulkanSink.ExtendedFixedState.AttachmentBlend(
                                false, 6, 7, 1, 0, 0, 0, 0x5)));
        assertNotEquals(state, perBuffer);
        assertNotEquals(state.hash(), perBuffer.hash());
        assertEquals(perBuffer.perAttachmentBlend(),
                perBuffer.withDynamic(4, 5, 640, 480, 0, 0, 640, 480, 2.0f, 0.25f, 0.75f)
                        .perAttachmentBlend());
        assertEquals(0x5, perBuffer.perAttachmentBlend().get(1).colorWriteMask(),
                "the per-buffer glColorMaski bits ride the attachment form (q-1224)");
    }

    @Test
    void framebufferOpsCarryClearAndBlitValuesToBothTargets() {
        record Clear(long target, ClearSpec spec) {}
        record Blit(long source, long destination, BlitRegion region) {}
        List<Clear> clears = new ArrayList<>();
        List<Blit> blits = new ArrayList<>();
        FramebufferOps sink = new FramebufferOps() {
            @Override
            public long createFramebuffer(long[] colors, long depth, int width, int height) {
                return 42L;
            }

            @Override
            public void destroyFramebuffer(long framebufferId) {
            }

            @Override
            public void clearFramebuffer(long framebufferId, ClearSpec spec) {
                clears.add(new Clear(framebufferId, spec));
            }

            @Override
            public void blitFramebuffer(long srcFramebufferId, long dstFramebufferId, BlitRegion region) {
                blits.add(new Blit(srcFramebufferId, dstFramebufferId, region));
            }
        };

        long custom = sink.createFramebuffer(new long[] {1L}, 2L, 32, 16);
        var depth = new ClearSpec(DirectGlVulkanSink.DEPTH_ASPECT, 0, 0, 0, 0, 0.5f, 0, false, 0, 0, 0, 0);
        var color = new ClearSpec(DirectGlVulkanSink.COLOR_ASPECT, 1, 0.5f, 0, 1, 1, 0, true, -2, 3, 12, 8);
        sink.clearFramebuffer(0, depth);
        sink.clearFramebuffer(custom, color);

        var scale = new BlitRegion(2, 4, 10, 8, 31, 0, 1, 16, DirectGlVulkanSink.COLOR_ASPECT, true);
        var copy = new BlitRegion(0, 0, 32, 16, 0, 0, 32, 16,
                DirectGlVulkanSink.DEPTH_ASPECT | DirectGlVulkanSink.STENCIL_ASPECT, false);
        sink.blitFramebuffer(0, custom, scale);
        sink.blitFramebuffer(custom, 0, copy);

        assertEquals(List.of(new Clear(0, depth), new Clear(42, color)), clears);
        assertEquals(List.of(new Blit(0, 42, scale), new Blit(42, 0, copy)), blits);
    }
}
