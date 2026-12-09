package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * S7 glGet inventory (2026-12-09): the query forms whose state was already
 * recorded somewhere in the converter but whose answer fell to a blanket 0
 * (or had no entrance at all). Each test pins one repaired family against
 * the record that supplies it; pnames with no supplying record are not
 * pinned here and stay 0 by design (see S7-GLGET-2026-12-09.md).
 */
class GlGetResidualS7ContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_TEXTURE_CUBE_MAP = 0x8513;
    private static final int GL_TEXTURE_BINDING_2D = 0x8069;
    private static final int GL_TEXTURE_BINDING_3D = 0x806A;
    private static final int GL_TEXTURE_BINDING_CUBE_MAP = 0x8514;
    private static final int GL_TEXTURE_DEPTH = 0x8071;

    private static final int GL_ACTIVE_UNIFORM_MAX_LENGTH = 0x8B87;
    private static final int GL_ACTIVE_ATTRIBUTE_MAX_LENGTH = 0x8B8A;

    private static final int GL_RENDERBUFFER = 0x8D41;
    private static final int GL_RENDERBUFFER_WIDTH = 0x8D42;
    private static final int GL_RENDERBUFFER_HEIGHT = 0x8D43;
    private static final int GL_RENDERBUFFER_INTERNAL_FORMAT = 0x8D44;
    private static final int GL_RENDERBUFFER_SAMPLES = 0x8CAB;
    private static final int GL_RGBA8 = 0x8058;

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_BUFFER_ACCESS = 0x88BB;
    private static final int GL_BUFFER_MAPPED = 0x88BC;
    private static final int GL_BUFFER_MAP_OFFSET = 0x88BD;
    private static final int GL_BUFFER_MAP_LENGTH = 0x88BE;
    private static final int GL_BUFFER_ACCESS_FLAGS = 0x88FD;
    private static final int GL_READ_ONLY = 0x88B8;
    private static final int GL_READ_WRITE = 0x88BA;
    private static final int GL_MAP_READ_BIT = 0x0001;
    private static final int GL_STATIC_DRAW = 0x88E4;

    @Test
    void textureBindingsAnswerPerTargetAfterCrossTargetBinds() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.resourceStore.bindTexture(GL_TEXTURE_CUBE_MAP, 7);
        runtime.resourceStore.bindTexture(GL_TEXTURE_2D, 9);
        assertEquals(7, runtime.stateTracker.getInteger(GL_TEXTURE_BINDING_CUBE_MAP),
                "the cube binding survives a later 2D bind on the same unit (the q-0959 F1 limit)");
        assertEquals(9, runtime.stateTracker.getInteger(GL_TEXTURE_BINDING_2D));
        assertEquals(0, runtime.stateTracker.getInteger(GL_TEXTURE_BINDING_3D),
                "a target nobody bound to still answers 0");
        runtime.resourceStore.bindTexture(GL_TEXTURE_3D, 11);
        assertEquals(11, runtime.stateTracker.getInteger(GL_TEXTURE_BINDING_3D));
        assertEquals(7, runtime.stateTracker.getInteger(GL_TEXTURE_BINDING_CUBE_MAP),
                "a 3D bind does not move the cube binding either");
    }

    @Test
    void programMaxLengthsComeFromTheCompiledTables() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = runtime.programStore.createProgram();
        assertEquals(0, runtime.programStore.getProgrami(program, GL_ACTIVE_UNIFORM_MAX_LENGTH),
                "an unlinked program has no active names to measure");
        runtime.programStore.programs.get(program).compiled = new DirectGlShaderCompiler.CompiledProgram(
                null,
                List.of(new ModGlslTranslator.Attribute("pos", "vec3", 0),
                        new ModGlslTranslator.Attribute("aLongerAttribute", "vec2", 1)),
                List.of(new ModGlslTranslator.UniformMember("uMvp", "mat4", 1, 0, 64),
                        new ModGlslTranslator.UniformMember("uTextureSamplerLong", "sampler2D", 1, 64, 4)),
                0, List.of(), 0, List.of(), "unused");
        assertEquals("uTextureSamplerLong".length() + 1,
                runtime.programStore.getProgrami(program, GL_ACTIVE_UNIFORM_MAX_LENGTH),
                "longest uniform name plus the NUL terminator GL counts in");
        assertEquals("aLongerAttribute".length() + 1,
                runtime.programStore.getProgrami(program, GL_ACTIVE_ATTRIBUTE_MAX_LENGTH));
    }

    @Test
    void renderbufferParametersAnswerFromTheStorageRecord() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int renderbuffer = runtime.framebufferController.genRenderbuffers();
        runtime.framebufferController.bindRenderbuffer(GL_RENDERBUFFER, renderbuffer);
        runtime.framebufferController.renderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, 64, 32);
        assertEquals(64, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH));
        assertEquals(32, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_HEIGHT));
        assertEquals(GL_RGBA8, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_INTERNAL_FORMAT));
        assertEquals(0, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_SAMPLES));
        runtime.framebufferController.renderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_RGBA8, 16, 8);
        assertEquals(4, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_SAMPLES),
                "a multisample re-specification moves the samples answer with it");
        assertEquals(16, runtime.framebufferController.getRenderbufferParameteri(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH));
    }

    @Test
    void bufferMapStateAnswersAcrossMapAndUnmap() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int buffer = runtime.resourceStore.genBuffers();
        runtime.resourceStore.bindBuffer(GL_ARRAY_BUFFER, buffer);
        runtime.resourceStore.bufferData(GL_ARRAY_BUFFER, 128L, GL_STATIC_DRAW);
        assertEquals(GL_READ_WRITE, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_ACCESS),
                "GL_BUFFER_ACCESS starts at GL's initial GL_READ_WRITE");
        assertEquals(0, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAPPED));

        ByteBuffer mapped = runtime.resourceStore.mapBuffer(GL_ARRAY_BUFFER, GL_READ_ONLY);
        assertNotNull(mapped);
        assertEquals(GL_READ_ONLY, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_ACCESS));
        assertEquals(1, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAPPED));
        assertEquals(128, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAP_LENGTH),
                "a whole-buffer map reports the buffer's length");
        runtime.resourceStore.unmapBuffer(GL_ARRAY_BUFFER);
        assertEquals(0, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAPPED));

        ByteBuffer range = runtime.resourceStore.mapBufferRange(GL_ARRAY_BUFFER, 16L, 32L, GL_MAP_READ_BIT);
        assertNotNull(range);
        assertEquals(GL_MAP_READ_BIT, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_ACCESS_FLAGS));
        assertEquals(16, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAP_OFFSET));
        assertEquals(32, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_MAP_LENGTH));
        runtime.resourceStore.unmapBuffer(GL_ARRAY_BUFFER);
        assertEquals(0, runtime.resourceStore.getBufferParameteri(GL_ARRAY_BUFFER, GL_BUFFER_ACCESS_FLAGS),
                "unmapping clears the range description with the map");
    }

    @Test
    void texLevelDepthAnswersFromTheTextureRecord() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int texture = runtime.resourceStore.genTextures();
        runtime.resourceStore.bindTexture(GL_TEXTURE_3D, texture);
        runtime.resourceStore.textures.get(texture).depth = 8;
        assertEquals(8, runtime.resourceStore.getTexLevelParameteri(GL_TEXTURE_3D, 0, GL_TEXTURE_DEPTH));
        assertEquals(4, runtime.resourceStore.getTexLevelParameteri(GL_TEXTURE_3D, 1, GL_TEXTURE_DEPTH),
                "deeper levels halve like the width and height beside them");
    }
}
