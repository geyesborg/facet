package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

/**
 * The bug-hunt-2 fix contracts (BUG-HUNT-2-2026-12-01.md).
 *
 * <p>BH2-1: the extended-state change signature folded only the viewport size,
 * the scissor width and the line width, so an origin-only viewport move and a
 * scissor origin or height change never reached the sink, which kept drawing
 * with the stale rectangles it reads from the last pushed state. The signature
 * must see every dynamic component.
 *
 * <p>BH2-3: a successful relink overwrote the record's sink handle without
 * destroying the previous link's sink program, orphaning its shader modules in
 * the sink until shutdown - one orphan per relink. A successful relink retires
 * exactly the replaced handle; a relink that fails after its sink program was
 * created destroys the half-registered newcomer and keeps the old handle.
 */
class BugHunt2FixContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** A recording sink: program handles are sequential, destroys are logged. */
    static final class RecordingSink implements DirectGlVulkanSink {
        long nextProgram = 1000;
        final List<Long> createdPrograms = new ArrayList<>();
        final List<Long> destroyedPrograms = new ArrayList<>();
        final List<ExtendedFixedState> extendedStates = new ArrayList<>();
        boolean failAttribs;

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices,
                               DrawCommand draw) {
        }

        @Override
        public void dispatchCompute(ComputeProgramHandle program, int x, int y, int z) {
        }

        @Override
        public TextureOps textureOps() {
            return new TextureOps() {
                @Override
                public long createTexture2D(int width, int height, int format, int mipLevels) {
                    return 1;
                }

                @Override
                public void writeTexture(long textureId, int level, int x, int y, int width, int height,
                                         MemorySegment pixels) {
                }

                @Override
                public void destroyTexture(long textureId) {
                }
            };
        }

        @Override
        public BufferOps bufferOps() {
            return new BufferOps() {
                @Override
                public long createBuffer(long sizeBytes, int usageFlags) {
                    return 1;
                }

                @Override
                public void writeBuffer(long bufferId, long offsetBytes, MemorySegment data) {
                }

                @Override
                public void destroyBuffer(long bufferId) {
                }
            };
        }

        @Override
        public FramebufferOps framebufferOps() {
            return new FramebufferOps() {
                @Override
                public long createFramebuffer(long[] colorTextureIds, long depthTextureId,
                                              int width, int height) {
                    return 1;
                }

                @Override
                public void destroyFramebuffer(long framebufferId) {
                }

                @Override
                public void clearFramebuffer(long framebufferId, ClearSpec spec) {
                }

                @Override
                public void blitFramebuffer(long source, long destination, BlitRegion region) {
                }
            };
        }

        @Override
        public ShaderOps shaderOps() {
            return new ShaderOps() {
                @Override
                public long createProgram(SpirvModuleBundle bundle) {
                    long handle = nextProgram++;
                    createdPrograms.add(handle);
                    return handle;
                }

                @Override
                public ComputeProgramHandle createComputeProgram(SpirvModuleBundle bundle) {
                    return new ComputeProgramHandle(nextProgram++);
                }

                @Override
                public void destroyProgram(long programHandle) {
                    destroyedPrograms.add(programHandle);
                }

                @Override
                public void registerProgramAttribs(long programHandle, AttribDesc[] attribs) {
                    if (failAttribs) {
                        throw new IllegalStateException("injected register failure");
                    }
                }
            };
        }

        @Override
        public void setExtendedFixedState(ExtendedFixedState state) {
            extendedStates.add(state);
        }
    }

    // -- BH2-1: the dynamic-rect change signature ------------------------------

    @Test
    void originOnlyViewportMoveReachesTheSink() {
        RecordingSink sink = new RecordingSink();
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.setSink(sink);
        DirectGlStateTracker tracker = runtime.stateTracker;
        tracker.viewport(0, 0, 854, 480);
        tracker.scissor(0, 0, 854, 480);
        tracker.pushExtendedState();
        assertEquals(1, sink.extendedStates.size());
        tracker.pushExtendedState();
        assertEquals(1, sink.extendedStates.size(), "an unchanged state is not pushed twice");

        tracker.viewport(427, 0, 854, 480);
        tracker.pushExtendedState();
        assertEquals(2, sink.extendedStates.size(),
                "a viewport move with an unchanged size must be pushed");
        assertEquals(427, sink.extendedStates.get(1).viewportX());
        assertEquals(0, sink.extendedStates.get(1).viewportY());

        tracker.viewport(427, 12, 854, 480);
        tracker.pushExtendedState();
        assertEquals(3, sink.extendedStates.size(),
                "a viewport y-only move must be pushed");
        assertEquals(12, sink.extendedStates.get(2).viewportY());
    }

    @Test
    void scissorOriginAndHeightChangesReachTheSink() {
        RecordingSink sink = new RecordingSink();
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.setSink(sink);
        DirectGlStateTracker tracker = runtime.stateTracker;
        tracker.viewport(0, 0, 854, 480);
        tracker.scissor(0, 0, 100, 50);
        tracker.pushExtendedState();
        assertEquals(1, sink.extendedStates.size());

        tracker.scissor(10, 0, 100, 50);
        tracker.pushExtendedState();
        assertEquals(2, sink.extendedStates.size(), "a scissor x-only move must be pushed");
        assertEquals(10, sink.extendedStates.get(1).scissorX());

        tracker.scissor(10, 5, 100, 50);
        tracker.pushExtendedState();
        assertEquals(3, sink.extendedStates.size(), "a scissor y-only move must be pushed");
        assertEquals(5, sink.extendedStates.get(2).scissorY());

        tracker.scissor(10, 5, 100, 60);
        tracker.pushExtendedState();
        assertEquals(4, sink.extendedStates.size(), "a scissor height-only change must be pushed");
        assertEquals(60, sink.extendedStates.get(3).scissorHeight());

        tracker.scissor(10, 5, 120, 60);
        tracker.pushExtendedState();
        assertEquals(5, sink.extendedStates.size(), "a scissor width change still pushes");
        assertEquals(120, sink.extendedStates.get(4).scissorWidth());
    }

    // -- BH2-3: relink retirement ----------------------------------------------

    private static int[] linkSimpleProgramWithFs(DirectGlRuntime runtime) {
        DirectGlProgramStore store = runtime.programStore;
        int program = store.createProgram();
        int vs = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        store.attachShader(program, vs);
        int fs = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(1.0); }
                """);
        store.attachShader(program, fs);
        store.linkProgram(program);
        return new int[] { program, fs };
    }

    @Test
    void relinkRetiresThePreviousSinkProgram() {
        RecordingSink sink = new RecordingSink();
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.setSink(sink);
        int[] linked = linkSimpleProgramWithFs(runtime);
        int program = linked[0];
        int fs = linked[1];
        assertEquals(1, runtime.programStore.getProgrami(program, GL_LINK_STATUS));
        long first = runtime.programStore.programs.get(program).sinkHandle;
        assertNotEquals(0L, first);
        assertTrue(sink.destroyedPrograms.isEmpty(), "the first link retires nothing");

        runtime.programStore.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(0.5); }
                """);
        runtime.programStore.linkProgram(program);
        assertEquals(1, runtime.programStore.getProgrami(program, GL_LINK_STATUS));
        long second = runtime.programStore.programs.get(program).sinkHandle;
        assertNotEquals(first, second);
        assertEquals(List.of(first), sink.destroyedPrograms,
                "a relink retires exactly the replaced handle");

        runtime.programStore.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(0.25); }
                """);
        runtime.programStore.linkProgram(program);
        long third = runtime.programStore.programs.get(program).sinkHandle;
        assertNotEquals(second, third);
        assertEquals(List.of(first, second), sink.destroyedPrograms,
                "each relink retires its own replaced handle, once");

        runtime.programStore.deleteProgram(program);
        assertEquals(List.of(first, second, third), sink.destroyedPrograms,
                "deleteProgram destroys only the live handle, with no double destroy");
    }

    @Test
    void failedRelinkKeepsTheOldHandleAndDestroysTheNewcomer() {
        RecordingSink sink = new RecordingSink();
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.setSink(sink);
        int[] linked = linkSimpleProgramWithFs(runtime);
        int program = linked[0];
        int fs = linked[1];
        assertEquals(1, runtime.programStore.getProgrami(program, GL_LINK_STATUS));
        long first = runtime.programStore.programs.get(program).sinkHandle;

        sink.failAttribs = true;
        runtime.programStore.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(0.5); }
                """);
        runtime.programStore.linkProgram(program);
        assertEquals(0, runtime.programStore.getProgrami(program, GL_LINK_STATUS),
                "the injected register failure fails the link");
        assertEquals(first, runtime.programStore.programs.get(program).sinkHandle,
                "a failed relink keeps the previous link's handle");
        assertEquals(2, sink.createdPrograms.size());
        long newcomer = sink.createdPrograms.get(1);
        assertNotEquals(first, newcomer);
        assertEquals(List.of(newcomer), sink.destroyedPrograms,
                "the half-registered newcomer is destroyed; the old handle is not");
    }
}
