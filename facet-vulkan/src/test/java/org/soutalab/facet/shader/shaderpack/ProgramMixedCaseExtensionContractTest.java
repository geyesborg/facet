package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.ShaderPackSourceNames;

/**
 * Program source enumeration and {@link ProgramSet} read-back probed only
 * the canonical lowercase extension and the all-uppercase spelling, so a
 * Windows-authored pack shipping a mixed-case extension
 * ({@code final.Vsh}/{@code final.FsH}) inside a zip or on a
 * case-sensitive file system silently lost the program, exactly as the
 * all-uppercase spelling did before it was admitted. Every ASCII case
 * spelling of the extension now enumerates and reads, stem exact, with
 * lowercase winning when several ship, then all-uppercase.
 */
class ProgramMixedCaseExtensionContractTest {

    @Test
    void mixedCaseProgramExtensionsAreConsumed(@TempDir Path tempDir) throws IOException {
        Path shaders = Files.createDirectories(tempDir.resolve("shaders"));
        Files.writeString(shaders.resolve("final.Vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("final.FsH"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.25); }\n");
        // Both spellings ship for composite: lowercase must win.
        Files.writeString(shaders.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("composite.fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.5); }\n");
        Files.writeString(shaders.resolve("composite.Fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.75); }\n");
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ProgramSet programs = pack.getProgramSet("minecraft:overworld");
        assertTrue(programs.getCompositeFinal().isPresent(),
                "final.Vsh/final.FsH must reach the program set");
        assertTrue(programs.getCompositeFinal().orElseThrow().getFragmentSource()
                        .orElse("").contains("0.25"),
                "the mixed-case-extension fragment source must be the one read");
        // On a case-insensitive filesystem (Windows) composite.fsh and
        // composite.Fsh are the same file, so the preference order is
        // untestable there; the mixed-case consumption above still runs.
        if (!Files.isSameFile(shaders.resolve("composite.fsh"), shaders.resolve("composite.Fsh"))) {
            assertTrue(programs.getComposite()[0].getFragmentSource().orElse("").contains("0.5"),
                    "lowercase composite.fsh must win over composite.Fsh");
        }
    }

    @Test
    void extensionSpellingsAreStemExactInPreferenceOrder() {
        assertEquals(ImmutableList.of(
                        "composite.fsh", "composite.FSH", "composite.Fsh", "composite.fSh",
                        "composite.FSh", "composite.fsH", "composite.FsH", "composite.fSH"),
                ShaderPackSourceNames.extensionSpellings("composite.fsh"));
        assertEquals(ImmutableList.of("shaders.properties", "shaders.PROPERTIES"),
                ShaderPackSourceNames.extensionSpellings("shaders.properties"),
                "a long extension keeps the old two spellings");
        assertEquals(ImmutableList.of("noext"),
                ShaderPackSourceNames.extensionSpellings("noext"));
    }

    @Test
    void enumerationPrefersUppercaseOverMixedCase(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("composite.FSH"), "#version 120\n");
        Files.writeString(shaders.resolve("composite.Fsh"), "#version 120\n");
        Assumptions.assumeFalse(
                Files.isSameFile(shaders.resolve("composite.FSH"), shaders.resolve("composite.Fsh")),
                "case-insensitive filesystem: the spellings cannot coexist");

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean found = ShaderPackSourceNames.findPresentSources(starts, shaders,
                AbsolutePackPath.fromAbsolutePath("/"),
                ImmutableList.of("composite.fsh"));

        assertTrue(found);
        assertEquals(ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/composite.FSH")),
                starts.build(), "all-uppercase wins over mixed-case when both ship");
    }
}
