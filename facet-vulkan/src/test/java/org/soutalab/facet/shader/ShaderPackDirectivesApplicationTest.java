package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.AlphaTestFunction;
import org.soutalab.facet.shader.model.BlendModeOverride;
import org.soutalab.facet.shader.shaderpack.ProgramDirectives;
import org.soutalab.facet.shader.shaderpack.ProgramSet;
import org.soutalab.facet.shader.shaderpack.ShaderPack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * INT-12 / INT-17: directives a pack declares in shaders.properties must
 * actually reach the programs they name — through the dimension folder
 * qualification for per-program directives, and through the second profile
 * set for program exclusions.
 */
class ShaderPackDirectivesApplicationTest {

    private static void writeProgram(Path directory, String name) throws IOException {
        Files.writeString(directory.resolve(name + ".vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(directory.resolve(name + ".fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
    }

    @Test
    void dimensionQualifiedDirectivesApplyToTheirFolder(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Path world0 = shaders.resolve("world0");
        Files.createDirectories(world0);
        Files.writeString(shaders.resolve("shaders.properties"), String.join("\n",
                "scale.world0/composite = 0.5",
                "scale.composite = 0.25",
                "alphaTest.world0/gbuffers_terrain = GREATER 0.5",
                "alphaTest.gbuffers_terrain = GREATER 0.1",
                "alphaTest.prepare = GREATER 0.25",
                "blend.world0/composite = off",
                "flip.composite.colortex0 = true",
                "flip.composite.colortex1 = true",
                "flip.world0/composite.colortex0 = false",
                ""));
        writeProgram(world0, "composite");
        writeProgram(world0, "gbuffers_terrain");
        writeProgram(world0, "prepare");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ProgramSet overworld = pack.getProgramSet("minecraft:overworld");
        assertEquals("world0", overworld.getFolderName());

        // INT-12: before the fix every lookup used the bare program name, so
        // the world0/... keys below were never found — the bare fallback was
        // read instead, or nothing at all.
        ProgramDirectives composite = overworld.getComposite()[0].getDirectives();
        // The qualified key wins over the bare one for the same program.
        assertEquals(0.5f, composite.getViewportScale().scale());
        assertEquals(Optional.of(BlendModeOverride.OFF), composite.getBlendModeOverride());
        // Key form follows the name-keyed explicit-flip contract (hunt O-2):
        // the same directive and value, keyed by the canonical target name.
        // The qualified flip wins over the bare flip for the same buffer
        // (merging both spellings must not throw on the duplicate key),
        // and a bare-only flip still applies inside the folder.
        assertEquals(Map.of("colortex0", false, "colortex1", true), composite.getExplicitFlips());

        ProgramDirectives terrain = overworld.getGbuffersTerrain().orElseThrow().getDirectives();
        assertTrue(terrain.getAlphaTestOverride().isPresent());
        assertEquals(AlphaTestFunction.GREATER,
                terrain.getAlphaTestOverride().get().getAlphaTest().getFunction());
        // Qualified 0.5, not the bare fallback's 0.1.
        assertEquals(0.5f, terrain.getAlphaTestOverride().get().getReference());

        // A bare-only key still applies inside the folder (fallback).
        ProgramDirectives prepare = overworld.getPrepare()[0].getDirectives();
        assertTrue(prepare.getAlphaTestOverride().isPresent());
        assertEquals(0.25f, prepare.getAlphaTestOverride().get().getReference());
    }

    @Test
    void secondProfileSetDisablesItsPrograms(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), String.join("\n",
                "profile.Potato =!program.prepare",
                "profile2.Potato2 =!program.composite",
                ""));
        writeProgram(shaders, "prepare");
        writeProgram(shaders, "composite");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        // INT-17: set 1's exclusion was already applied before this fix.
        // Set 2's profiles were parsed for the options screen but never
        // scanned, so "composite" stayed enabled even though the current
        // profile2 profile disables it. Both profiles are constraint-free,
        // so both are current for any option values.
        assertTrue(pack.getDisabledPrograms().contains("prepare"));
        assertTrue(pack.getDisabledPrograms().contains("composite"));
    }
}
