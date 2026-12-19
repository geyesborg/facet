package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.ShaderPackSourceNames;

/**
 * A regular file where the pack expects a folder ({@code shaders/lang} or a {@code world0} entry)
 * passed an exists() check and then threw NotDirectoryException from Files.list, aborting the
 * whole activation, where every other malformed pack entry is warned about and skipped.
 */
class PackFileWhereFolderExpectedContractTest {

    private static final String VSH = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FSH = "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    private static void writePack(Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"), VSH);
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);
    }

    @Test
    void aLangFileInsteadOfAFolderLoadsThePackWithoutTranslations(@TempDir Path shaders) throws IOException {
        writePack(shaders);
        Files.writeString(shaders.resolve("lang"), "not a folder");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertNotNull(pack.getLanguageMap());
        assertTrue(pack.getLanguageMap().getLanguages().isEmpty());
    }

    @Test
    void aFileStandingWhereASourceFolderIsExpectedYieldsNoSources(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("world0"), "not a folder");
        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();

        boolean found = ShaderPackSourceNames.findPresentSources(starts, shaders,
                AbsolutePackPath.fromAbsolutePath("/world0"), ImmutableList.of("gbuffers_basic.fsh"));

        assertEquals(false, found);
        assertTrue(starts.build().isEmpty());
    }

    @Test
    void aWorldFolderThatIsAFileDoesNotAbortThePackLoad(@TempDir Path shaders) throws IOException {
        writePack(shaders);
        Files.writeString(shaders.resolve("world0"), "not a folder");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertNotNull(pack);
    }

    @Test
    void realFoldersStillLoad(@TempDir Path shaders) throws IOException {
        writePack(shaders);
        Files.createDirectories(shaders.resolve("lang"));
        Files.writeString(shaders.resolve("lang").resolve("en_us.lang"), "option.X=Ex\n");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertEquals("Ex", pack.getLanguageMap().translate("en_us", "option.X").orElseThrow());
    }
}
