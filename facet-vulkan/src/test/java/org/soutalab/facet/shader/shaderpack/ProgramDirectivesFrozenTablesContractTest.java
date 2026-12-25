package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.BufferBlendInformation;

/**
 * A program's draw-buffer and blend tables are fixed at construction:
 * {@code getDrawBuffers} handed out the live array (which the compiler's
 * effective-draw-buffers route returns on as-is), the override constructor
 * retained the caller's array, and the blend merge handed back
 * ShaderProperties' own list whole when only one spelling declared entries.
 * One caller's write could rewrite the program's draw targets or blend
 * slots for every later consumer.
 */
class ProgramDirectivesFrozenTablesContractTest {

    private static ProgramDirectives directivesForFragment(String fragmentSource) {
        ProgramSource source = new ProgramSource("composite", null, null, null, null,
                fragmentSource, null, null, null);
        return source.getDirectives();
    }

    @Test
    void mutatingTheReturnedDrawBuffersDoesNotMoveTheProgram() {
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* DRAWBUFFERS:014 */\nvoid main() {}\n");

        int[] handedOut = directives.getDrawBuffers();
        assertArrayEquals(new int[] {0, 1, 4}, handedOut);
        handedOut[0] = 7;
        handedOut[2] = 7;

        assertArrayEquals(new int[] {0, 1, 4}, directives.getDrawBuffers(),
                "a consumer's write must not rewrite the program's draw targets");
        assertNotSame(handedOut, directives.getDrawBuffers());
    }

    @Test
    void overrideArrayIsCopiedAtConstruction() {
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* DRAWBUFFERS:014 */\nvoid main() {}\n");
        int[] override = {0, 2};

        ProgramDirectives overridden = directives.withOverriddenDrawBuffers(override);
        override[1] = 7;

        assertArrayEquals(new int[] {0, 2}, overridden.getDrawBuffers(),
                "producer mutation after the override must not move the program");
        assertArrayEquals(new int[] {0, 1, 4}, directives.getDrawBuffers(),
                "the original directives keep their own table");
    }

    @Test
    void blendOverridesAreFrozenEvenForASingleSpelling(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Path world0 = shaders.resolve("world0");
        Files.createDirectories(world0);
        Files.writeString(shaders.resolve("shaders.properties"),
                "blend.composite.colortex0 = off\n");
        Files.writeString(world0.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(world0.resolve("composite.fsh"),
                "#version 120\n/* DRAWBUFFERS:0 */\nvoid main() { gl_FragColor = vec4(1.0); }\n");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ProgramDirectives composite = pack.getProgramSet("minecraft:overworld")
                .getComposite()[0].getDirectives();
        List<BufferBlendInformation> blends = composite.getBufferBlendOverrides();

        assertEquals(1, blends.size());
        assertEquals(0, blends.get(0).getIndex());
        assertThrows(UnsupportedOperationException.class, blends::clear,
                "the blend table must not be the producer's live list");
        assertEquals(1, composite.getBufferBlendOverrides().size());
    }
}
