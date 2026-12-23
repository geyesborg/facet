package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Vanilla's round entity shadows are off exactly while the active pack draws entities into its own shadow map. The flag the
 * entity renderer's mixin reads is driven here by real activations; the mixin's {@code renderShadow} seat needs the
 * game and is not executed.
 */
class PackVanillaEntityShadowContractTest {

    private static final String VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord) * tint;
            }
            """;

    private static ShaderPackRuntime runtime(Path root, boolean shadowProgram, String properties) throws IOException {
        Path shaders = Files.createDirectories(root.resolve("pack").resolve("shaders"));
        List<String> geometry = shadowProgram
                ? List.of("shadow", "gbuffers_terrain", "gbuffers_water", "gbuffers_entities")
                : List.of("gbuffers_terrain", "gbuffers_water", "gbuffers_entities");
        for (String name : geometry) {
            Files.writeString(shaders.resolve(name + ".vsh"), VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve(name + ".fsh"), FSH, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("final.vsh"), VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shaders.properties"), properties, StandardCharsets.UTF_8);
        return new ShaderPackRuntime(root);
    }

    @Test
    void aPackWithAShadowMapTurnsTheRoundShadowsOffUntilItIsDeactivated(@TempDir Path root) throws IOException {
        ShaderPackRuntime runtime = runtime(root, true, "");
        try {
            assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows(), "no pack: vanilla's shadows stay");
            assertTrue(runtime.activate("pack"));
            assertTrue(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
        } finally {
            runtime.deactivate();
        }
        assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows(), "deactivation brings them back");
    }

    @Test
    void aPackWithoutAShadowProgramKeepsTheRoundShadows(@TempDir Path root) throws IOException {
        ShaderPackRuntime runtime = runtime(root, false, "");
        try {
            assertTrue(runtime.activate("pack"));
            assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
        } finally {
            runtime.deactivate();
        }
    }

    @Test
    void aPackWhoseShadowsAreSwitchedOffKeepsTheRoundShadows(@TempDir Path root) throws IOException {
        ShaderPackRuntime runtime = runtime(root, true, "shadow.enabled=false\n");
        try {
            assertTrue(runtime.activate("pack"));
            assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
        } finally {
            runtime.deactivate();
        }
    }

    @Test
    void aPackThatLeavesEntitiesOutOfItsShadowMapKeepsTheRoundShadows(@TempDir Path root) throws IOException {
        ShaderPackRuntime runtime = runtime(root, true, "shadowEntities=false\n");
        try {
            assertTrue(runtime.activate("pack"));
            assertTrue(runtime.compiledPack().terrainPrograms().hasShadowPass(), "the pack still has a shadow map");
            assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
        } finally {
            runtime.deactivate();
        }
    }

    @Test
    void theAnswerFollowsTheDimension(@TempDir Path root) throws IOException {
        ShaderPackRuntime runtime = runtime(root, true, "program.world-1/shadow.enabled=false\n");
        Path nether = Files.createDirectories(root.resolve("pack").resolve("shaders").resolve("world-1"));
        for (String name : List.of("shadow", "gbuffers_terrain")) {
            Files.writeString(nether.resolve(name + ".vsh"), VSH, StandardCharsets.UTF_8);
            Files.writeString(nether.resolve(name + ".fsh"), FSH, StandardCharsets.UTF_8);
        }
        try {
            assertTrue(runtime.activate("pack"));
            assertTrue(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
            assertTrue(runtime.noteDimension("minecraft:the_nether"));
            assertFalse(ShaderPackRuntime.shouldSuppressVanillaEntityShadows(), "no shadow map in this dimension");
            assertTrue(runtime.noteDimension("minecraft:overworld"));
            assertTrue(ShaderPackRuntime.shouldSuppressVanillaEntityShadows());
        } finally {
            runtime.deactivate();
        }
    }
}
