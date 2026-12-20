package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ProgramSet#locateDirectives} feeds every program's fragment source to the pack-level
 * directive holder, but its program list omitted eight loaded programs:
 * {@code shadow_solid}, {@code shadow_cutout}, {@code gbuffers_line},
 * {@code gbuffers_terrain_solid}, {@code gbuffers_terrain_cutout_mip},
 * {@code gbuffers_terrain_cutout}, {@code gbuffers_particles}, and
 * {@code gbuffers_particles_translucent}. A {@code const} directive living only in one of
 * those sources - {@code const float sunPathRotation}, a real OptiFine-documented pack
 * directive - was never delivered to {@link PackDirectives}, so the pack read it as the
 * default 0.0. Every loaded program must contribute its directives.
 */
class LocateDirectivesProgramCoverageContractTest {

    private static final List<String> FORMERLY_OMITTED = List.of(
            "shadow_solid", "shadow_cutout", "gbuffers_line",
            "gbuffers_terrain_solid", "gbuffers_terrain_cutout_mip", "gbuffers_terrain_cutout",
            "gbuffers_particles", "gbuffers_particles_translucent");

    private static Path packWithSunPathRotation(Path tempDir, String program) throws IOException {
        Path shaders = Files.createDirectories(tempDir.resolve("shaders-" + program));
        Files.writeString(shaders.resolve(program + ".vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve(program + ".fsh"),
                "#version 120\nconst float sunPathRotation = 30.0;\nvoid main() { gl_FragColor = vec4(1.0); }\n");
        return shaders;
    }

    @Test
    void everyLoadedProgramContributesConstDirectives(@TempDir Path tempDir) throws IOException {
        for (String program : FORMERLY_OMITTED) {
            Path shaders = packWithSunPathRotation(tempDir, program);
            ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
            assertEquals(30.0f, pack.getProgramSet("minecraft:overworld").getPackDirectives().getSunPathRotation(),
                    "const directive in " + program + ".fsh never reached the pack directive holder");
        }
    }
}
