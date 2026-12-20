package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.ShaderPackSourceNames;

/**
 * A folder (or other non-file entry) named like a program source passed the name-only
 * listing check in {@link ShaderPackSourceNames#findPresentSources} and was fed to the
 * include graph, where the failed read aborted the whole pack load. Such an entry is
 * now skipped with one warning naming it, and the pack loads with its real programs.
 */
class PackFolderNamedLikeProgramSourceContractTest {

    private static final String VSH = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FSH = "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    private static void writeProgram(Path dir, String name) throws IOException {
        Files.writeString(dir.resolve(name + ".vsh"), VSH);
        Files.writeString(dir.resolve(name + ".fsh"), FSH);
    }

    @Test
    void aFolderNamedLikeAProgramSourceDoesNotAbortThePackLoad(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, "gbuffers_basic");
        Files.createDirectory(shaders.resolve("composite.fsh"));

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertTrue(pack.getProgramSet("overworld").getGbuffersBasic().isPresent(),
                "the real programs still load");
    }

    @Test
    void aFolderNamedLikeASourceInsideADimensionFolderDoesNotAbortTheLoad(@TempDir Path shaders)
            throws IOException {
        Path world0 = Files.createDirectory(shaders.resolve("world0"));
        writeProgram(world0, "gbuffers_terrain");
        Files.createDirectory(world0.resolve("composite.vsh"));

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertTrue(pack.getProgramSet("overworld").getGbuffersTerrain().isPresent(),
                "the dimension folder's real programs still load");
    }

    @Test
    void findPresentSourcesSkipsTheFolderButKeepsRealFiles(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, "gbuffers_basic");
        Files.createDirectory(shaders.resolve("composite.fsh"));

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean found = ShaderPackSourceNames.findPresentSources(starts, shaders,
                AbsolutePackPath.fromAbsolutePath("/"),
                ImmutableList.of("gbuffers_basic.vsh", "gbuffers_basic.fsh", "composite.fsh"));

        assertTrue(found);
        assertEquals(ImmutableList.of(
                AbsolutePackPath.fromAbsolutePath("/gbuffers_basic.vsh"),
                AbsolutePackPath.fromAbsolutePath("/gbuffers_basic.fsh")),
                starts.build(), "the folder entry is skipped, the real files are kept");
    }

    @Test
    void anUnreadableProgramSourceIsSkipped(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, "gbuffers_basic");
        Path locked = Files.writeString(shaders.resolve("composite.fsh"), FSH);
        try {
            Files.setPosixFilePermissions(locked, Set.of());
        } catch (UnsupportedOperationException e) {
            Assumptions.assumeTrue(false, "POSIX permissions are not supported on this filesystem");
        }

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        ShaderPackSourceNames.findPresentSources(starts, shaders,
                AbsolutePackPath.fromAbsolutePath("/"),
                ImmutableList.of("gbuffers_basic.vsh", "gbuffers_basic.fsh", "composite.fsh"));

        assertEquals(ImmutableList.of(
                AbsolutePackPath.fromAbsolutePath("/gbuffers_basic.vsh"),
                AbsolutePackPath.fromAbsolutePath("/gbuffers_basic.fsh")),
                starts.build(), "the unreadable program source is skipped");
    }

    @Test
    void aGenuinelyMissingIncludeStillFailsThePackLoad(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"),
                "#version 120\n#include \"missing.glsl\"\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);

        assertThrows(IOException.class, () -> new ShaderPack(shaders, Map.of(), List.of()),
                "a missing #include still refuses the pack");
    }

    @Test
    void aReadableButBrokenProgramIsNotSilentlySwallowed(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, "gbuffers_basic");
        Files.writeString(shaders.resolve("composite.vsh"),
                "#version 120\n#include \"/composite.vsh\"\nvoid main() { gl_Position = ftransform(); }\n");

        assertThrows(IOException.class, () -> new ShaderPack(shaders, Map.of(), List.of()),
                "a readable program that includes itself still fails instead of being skipped");
    }
}
