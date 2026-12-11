package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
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
import org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason;

/**
 * q-1246 (successor to the e193 ruling): the clearTex / programBinary / specialize seats.
 * clearTexImage and clearTexSubImage were empty bodies (and the clearTexImage
 * caller dropped the fill texel), programBinary/getProgramBinary were empty
 * bodies that left stale link state standing, and specializeShader threw at
 * the guest. The contracts: a clear actually fills through the texture upload
 * seat with the guest's texel (zero when data is null), unservable shapes
 * refuse counted, and programBinary/specialize refuse counted with GL's
 * failed-load outcome instead of silence or a throw.
 */
final class DirectGlClearTexSeatContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_DEPTH_COMPONENT = 0x1902;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** A sink that records every texture write's shape and bytes. */
    static final class RecordingSink implements DirectGlVulkanSink {
        record Write(long id, int level, int x, int y, int width, int height, byte[] bytes) {
        }

        final List<Write> writes = new ArrayList<>();
        long nextTexture = 100;

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices,
                               IndexSpan indices, DrawCommand draw) {
        }

        @Override
        public void dispatchCompute(ComputeProgramHandle program, int x, int y, int z) {
        }

        @Override
        public void setExtendedFixedState(ExtendedFixedState state) {
        }

        @Override
        public TextureOps textureOps() {
            return new TextureOps() {
                @Override
                public long createTexture2D(int width, int height, int format, int mipLevels) {
                    return nextTexture++;
                }

                @Override
                public void writeTexture(long textureId, int level, int x, int y,
                                         int width, int height, MemorySegment pixels) {
                    writes.add(new Write(textureId, level, x, y, width, height,
                            pixels.toArray(java.lang.foreign.ValueLayout.JAVA_BYTE)));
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
                    return 1;
                }

                @Override
                public ComputeProgramHandle createComputeProgram(SpirvModuleBundle bundle) {
                    return new ComputeProgramHandle(1);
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

    private static DirectGlExecutor executorWithTexture(RecordingSink sink, int[] textureOut,
                                                        int internalFormat) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, internalFormat, 4, 2, 0,
                GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        textureOut[0] = texture;
        sink.writes.clear();
        return executor;
    }

    @Test
    void clearTexImageFillsTheWholeLevelWithTheGuestTexel() {
        RecordingSink sink = new RecordingSink();
        int[] texture = new int[1];
        DirectGlExecutor executor = executorWithTexture(sink, texture, GL_RGBA8);
        ByteBuffer texel = ByteBuffer.allocateDirect(4);
        texel.put(new byte[] {10, 20, 30, 40}).flip();

        executor.clearTexImage(texture[0], 0, GL_RGBA, GL_UNSIGNED_BYTE, texel);

        assertEquals(1, sink.writes.size(), "one band covers a 4x2 level");
        RecordingSink.Write write = sink.writes.get(0);
        assertEquals(0, write.x());
        assertEquals(0, write.y());
        assertEquals(4, write.width());
        assertEquals(2, write.height());
        assertEquals(4 * 2 * 4, write.bytes().length);
        for (int i = 0; i < write.bytes().length; i += 4) {
            assertEquals(10, write.bytes()[i]);
            assertEquals(20, write.bytes()[i + 1]);
            assertEquals(30, write.bytes()[i + 2]);
            assertEquals(40, write.bytes()[i + 3]);
        }
    }

    @Test
    void clearTexImageWithNullDataFillsZeroAndSubImageFillsItsRegion() {
        RecordingSink sink = new RecordingSink();
        int[] texture = new int[1];
        DirectGlExecutor executor = executorWithTexture(sink, texture, GL_RGBA8);

        executor.clearTexImage(texture[0], 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
        assertEquals(1, sink.writes.size());
        for (byte b : sink.writes.get(0).bytes()) {
            assertEquals(0, b, "null data is GL's zero fill");
        }

        sink.writes.clear();
        ByteBuffer texel = ByteBuffer.allocateDirect(4);
        texel.put(new byte[] {1, 2, 3, 4}).flip();
        executor.clearTexSubImage(texture[0], 0, 1, 1, 0, 2, 1, 1,
                GL_RGBA, GL_UNSIGNED_BYTE, texel);
        assertEquals(1, sink.writes.size());
        RecordingSink.Write write = sink.writes.get(0);
        assertEquals(1, write.x());
        assertEquals(1, write.y());
        assertEquals(2, write.width());
        assertEquals(1, write.height());
        assertEquals(1, write.bytes()[0]);
        assertEquals(4, write.bytes()[3]);
    }

    @Test
    void clearTexOfDepthTextureRefusesCounted() {
        RecordingSink sink = new RecordingSink();
        int[] texture = new int[1];
        DirectGlExecutor executor = executorWithTexture(sink, texture, GL_DEPTH_COMPONENT);
        long before = DirectGlRefusalCensus.count(Reason.TARGET_INCOMPATIBLE);

        assertDoesNotThrow(() -> executor.clearTexImage(texture[0], 0,
                GL_DEPTH_COMPONENT, GL_UNSIGNED_BYTE, null));

        assertEquals(0, sink.writes.size(), "no color write for a depth texture");
        assertEquals(before + 1, DirectGlRefusalCensus.count(Reason.TARGET_INCOMPATIBLE));
    }

    @Test
    void programBinaryRefusesCountedWithFailedLinkStatus() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int program = executor.createProgram();
        long before = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);

        assertDoesNotThrow(() -> executor.programBinary(program, 0x1234,
                ByteBuffer.allocateDirect(8)));
        assertEquals(0, executor.getProgrami(program, GL_LINK_STATUS),
                "a refused binary load is GL's failed load, not a stale link");
        assertEquals(before + 1, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE));

        IntBuffer length = IntBuffer.allocate(1);
        length.put(0, 99);
        assertDoesNotThrow(() -> executor.getProgramBinary(program, length,
                IntBuffer.allocate(1), ByteBuffer.allocateDirect(8)));
        assertEquals(0, length.get(0), "no binary is retrieved");
        assertEquals(before + 2, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE));
        assertFalse(executor.supportsProgramBinary());
    }

    @Test
    void specializeShaderRefusesCountedInsteadOfThrowing() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long before = DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE);

        assertDoesNotThrow(() -> executor.specializeShader(1, "main",
                IntBuffer.allocate(0), IntBuffer.allocate(0)));
        assertEquals(before + 1, DirectGlRefusalCensus.count(Reason.UNSUPPORTED_FEATURE));
    }
}
