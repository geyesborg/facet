package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Program source enumeration matched exact lowercase candidate names and
 * {@link ProgramSet} constructed only lowercase stage paths, so a
 * Windows-authored pack shipping {@code final.VSH}/{@code final.FSH} inside
 * a zip or on a case-sensitive file system silently lost the program: it
 * never entered the include graph and the provider lookup missed. The
 * stem-exact uppercase-extension spelling now enumerates and reads as a
 * fallback, with the canonical lowercase spelling winning when both ship.
 */
class ProgramUppercaseExtensionContractTest {

    @Test
    void uppercaseProgramExtensionsAreConsumed(@TempDir Path tempDir) throws IOException {
        Path shaders = Files.createDirectories(tempDir.resolve("shaders"));
        Files.writeString(shaders.resolve("final.VSH"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("final.FSH"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.25); }\n");
        // Both spellings ship for composite: lowercase must win.
        Files.writeString(shaders.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("composite.fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.5); }\n");
        Files.writeString(shaders.resolve("composite.FSH"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.75); }\n");
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ProgramSet programs = pack.getProgramSet("minecraft:overworld");
        assertTrue(programs.getCompositeFinal().isPresent(),
                "final.VSH/final.FSH must reach the program set");
        assertTrue(programs.getCompositeFinal().orElseThrow().getFragmentSource()
                        .orElse("").contains("0.25"),
                "the uppercase-extension fragment source must be the one read");
        // On a case-insensitive filesystem (Windows) composite.fsh and
        // composite.FSH are the same file, so the two spellings cannot
        // coexist and the preference order is untestable there; the
        // uppercase-consumption assertions above still run everywhere.
        if (!Files.isSameFile(shaders.resolve("composite.fsh"), shaders.resolve("composite.FSH"))) {
            assertTrue(programs.getComposite()[0].getFragmentSource().orElse("").contains("0.5"),
                    "lowercase composite.fsh must win over composite.FSH");
        }
    }
}
