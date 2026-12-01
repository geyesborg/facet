package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

/**
 * Contract for the converter's multiple-render-target path at the capture boundary
 * (CONVERTER-GAPS-VERIFY-1 item 2): the sink framebuffer is built with every colour
 * attachment point the guest's framebuffer carries, in point order, and the recorded
 * drawBuffers state reaches the sink as a resolved routing - entry per fragment
 * output location, the attachment point it lands on, -1 for a discarded output.
 * The GL enums are resolved here; past this boundary the sink only sees points.
 */
class DirectGlMrtContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_COLOR_BUFFER_BIT = 0x00004000;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_NONE = 0;

    @Test
    void twoAttachmentsReachTheSinkFramebufferInPointOrder() {
        MrtSink sink = new MrtSink();
        DirectGlExecutor executor = executorWith(sink);
        int tex0 = textureWithStorage(executor, 64, 32);
        int tex1 = textureWithStorage(executor, 32, 16);
        int fbo = executor.genFramebuffers();
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0, tex0, 0);
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0 + 1, tex1, 0);
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);

        executor.clear(GL_COLOR_BUFFER_BIT);

        assertEquals(1, sink.creations.size(), "one sink framebuffer is created");
        long[] colors = sink.creations.get(0);
        assertEquals(2, colors.length, "both colour points are passed, not collapsed to [0]");
        assertNotEquals(0L, colors[0]);
        assertNotEquals(0L, colors[1]);
        assertNotEquals(colors[0], colors[1]);
        assertArrayEquals(new int[] {64, 32}, sink.textureSizes.get(colors[0]),
                "point 0 is the first texture attached");
        assertArrayEquals(new int[] {32, 16}, sink.textureSizes.get(colors[1]),
                "point 1 is the second texture attached");
    }

    @Test
    void drawBuffersSubsetsOrderAndDiscardsReachTheSinkAsRouting() {
        MrtSink sink = new MrtSink();
        DirectGlExecutor executor = executorWith(sink);
        int fbo = framebufferWithTwoAttachments(executor);

        // Creation pushes GL's default routing: the single entry for point 0.
        assertEquals(1, sink.routings.size());
        assertArrayEquals(new int[] {0}, sink.routings.get(0));

        executor.drawBuffers(IntBuffer.wrap(new int[] {
                GL_COLOR_ATTACHMENT0 + 1, GL_NONE, GL_COLOR_ATTACHMENT0}));
        assertArrayEquals(new int[] {1, -1, 0}, sink.routings.get(1),
                "subset, order and the GL_NONE discard survive resolution");

        executor.drawBuffer(GL_COLOR_ATTACHMENT0 + 1);
        assertArrayEquals(new int[] {1}, sink.routings.get(2));

        executor.namedFramebufferDrawBuffers(fbo, IntBuffer.wrap(new int[] {
                GL_COLOR_ATTACHMENT0 + 1, GL_COLOR_ATTACHMENT0}));
        assertArrayEquals(new int[] {1, 0}, sink.routings.get(3));
        assertEquals(4, sink.routings.size(), "every change re-pushes exactly once");
    }

    @Test
    void sparseAttachmentKeepsItsPointWithNoImage() {
        MrtSink sink = new MrtSink();
        DirectGlExecutor executor = executorWith(sink);
        int tex1 = textureWithStorage(executor, 32, 16);
        int fbo = executor.genFramebuffers();
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0 + 1, tex1, 0);
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);

        executor.clear(GL_COLOR_BUFFER_BIT);

        assertEquals(1, sink.creations.size());
        long[] colors = sink.creations.get(0);
        assertEquals(2, colors.length, "the array is sized by the highest attached point");
        assertEquals(0L, colors[0], "point 0 has no image - the sink refuses only if a routing names it");
        assertNotEquals(0L, colors[1]);
    }

    @Test
    void singleAttachmentCreationAndRoutingMatchTheLegacyShape() {
        MrtSink sink = new MrtSink();
        DirectGlExecutor executor = executorWith(sink);
        int tex0 = textureWithStorage(executor, 64, 32);
        int fbo = executor.genFramebuffers();
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0, tex0, 0);
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);

        executor.clear(GL_COLOR_BUFFER_BIT);

        assertEquals(1, sink.creations.size());
        long[] colors = sink.creations.get(0);
        assertEquals(1, colors.length, "a single-attachment framebuffer still passes a one-element list");
        assertNotEquals(0L, colors[0]);
        assertEquals(1, sink.routings.size());
        assertArrayEquals(new int[] {0}, sink.routings.get(0), "the default routing is the legacy [0]");
    }

    // -- helpers ----------------------------------------------------------------

    private static DirectGlExecutor executorWith(MrtSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static int textureWithStorage(DirectGlExecutor executor, int width, int height) {
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height);
        executor.bindTexture(GL_TEXTURE_2D, 0);
        return texture;
    }

    private static int framebufferWithTwoAttachments(DirectGlExecutor executor) {
        int tex0 = textureWithStorage(executor, 64, 32);
        int tex1 = textureWithStorage(executor, 32, 16);
        int fbo = executor.genFramebuffers();
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0, tex0, 0);
        executor.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0 + 1, tex1, 0);
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
        // Trigger sink creation (and with it the creation-time routing push).
        executor.clear(GL_COLOR_BUFFER_BIT);
        return fbo;
    }

    /** A sink that records framebuffer creations and routing pushes; everything else is inert. */
    static final class MrtSink implements DirectGlVulkanSink {
        private long nextTexture = 100L;
        private long nextFramebuffer = 300L;
        private long nextBuffer = 500L;
        private long nextProgram = 700L;

        final Map<Long, int[]> textureSizes = new HashMap<>();
        final List<long[]> creations = new ArrayList<>();
        final List<int[]> routings = new ArrayList<>();

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices,
                               DrawCommand draw) {
        }

        @Override
        public void dispatchCompute(ComputeProgramHandle program, int groupsX, int groupsY, int groupsZ) {
        }

        @Override
        public void setExtendedFixedState(ExtendedFixedState state) {
        }

        @Override
        public TextureOps textureOps() {
            return new TextureOps() {
                @Override
                public long createTexture2D(int width, int height, int format, int mipLevels) {
                    long id = nextTexture++;
                    textureSizes.put(id, new int[] {width, height});
                    return id;
                }

                @Override
                public void writeTexture(long textureId, int level, int x, int y, int width, int height,
                                         MemorySegment pixels) {
                }

                @Override
                public void destroyTexture(long textureId) {
                    textureSizes.remove(textureId);
                }
            };
        }

        @Override
        public BufferOps bufferOps() {
            return new BufferOps() {
                @Override
                public long createBuffer(long sizeBytes, int usageFlags) {
                    return nextBuffer++;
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
                    creations.add(colorTextureIds.clone());
                    return nextFramebuffer++;
                }

                @Override
                public void setDrawBuffers(long framebufferId, int[] attachmentPoints) {
                    routings.add(attachmentPoints.clone());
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
                    return nextProgram++;
                }

                @Override
                public ComputeProgramHandle createComputeProgram(SpirvModuleBundle bundle) {
                    return new ComputeProgramHandle(nextProgram++);
                }

                @Override
                public void destroyProgram(long programHandle) {
                }

                @Override
                public void registerProgramAttribs(long programHandle, AttribDesc[] attribs) {
                }
            };
        }
    }
}
