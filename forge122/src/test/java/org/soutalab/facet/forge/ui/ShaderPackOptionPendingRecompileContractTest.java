package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.forge.terrain.FacetTerrainDriver;
import org.soutalab.facet.vulkan.pack.PackActivationMachine;
import org.soutalab.facet.vulkan.pack.ShaderPackRuntime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6768 on the forge production path: the file-change retry in
 * {@link ShaderPackAccess#syncSelection()} must not discard pending menu edits
 * nor compile them early; it compiles the applied/persisted overrides and keeps
 * the pending edit intact. The explicit Apply then compiles and persists the
 * pending edit, and a pack switch resets the option maps for the new pack.
 */
class ShaderPackOptionPendingRecompileContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            //#define PACK_OPTION
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
            #ifdef PACK_OPTION
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            #else
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            #endif
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    private static Map<String, String> minimalPackFiles() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("shadow.vsh", TERRAIN_VSH);
        files.put("shadow.fsh", TERRAIN_FSH);
        files.put("gbuffers_terrain.vsh", TERRAIN_VSH);
        files.put("gbuffers_terrain.fsh", TERRAIN_FSH);
        files.put("gbuffers_water.vsh", TERRAIN_VSH);
        files.put("gbuffers_water.fsh", TERRAIN_FSH);
        files.put("gbuffers_entities.vsh", POST_VSH);
        files.put("gbuffers_entities.fsh", TERRAIN_FSH);
        files.put("prepare.vsh", POST_VSH);
        files.put("prepare.fsh", POST_FSH);
        files.put("deferred.vsh", POST_VSH);
        files.put("deferred.fsh", POST_FSH);
        files.put("composite.vsh", POST_VSH);
        files.put("composite.fsh", POST_FSH);
        files.put("final.vsh", POST_VSH);
        files.put("final.fsh", POST_FSH);
        return files;
    }

    private static Path writeFolderPack(Path packsRoot, String packName,
                                        Map<String, String> overrides) throws IOException {
        Path shaders = packsRoot.resolve(packName).resolve("shaders");
        Files.createDirectories(shaders);
        for (var entry : minimalPackFiles().entrySet()) {
            String content = overrides.getOrDefault(entry.getKey(), entry.getValue());
            Files.writeString(shaders.resolve(entry.getKey()), content, StandardCharsets.UTF_8);
        }
        return shaders;
    }

    @Test
    void fileChangeRetryKeepsPendingEditAndApplyPersistsIt(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        Path shaders = writeFolderPack(packsRoot, "retry-pack",
                Map.of("gbuffers_terrain.fsh", "this is not glsl at all {{{"));
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "retry-pack";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertFalse(ShaderPackAccess.syncSelection(),
                    "the broken pack fails its first compile");
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state(),
                    "the failed selection is retained for the file-change retry (T1-5g)");

            // Menu edit made after the persisted overrides were seeded.
            runtime.pendingOptionValues().put("PACK_OPTION", "true");

            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH,
                    StandardCharsets.UTF_8);
            assertTrue(ShaderPackAccess.syncSelection(),
                    "fixing the pack's file releases the compile-failed selection");
            assertTrue(runtime.packActive());
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertTrue(runtime.appliedOptionValues().getOptionSet().isBooleanOption("PACK_OPTION"),
                    "the fixed shader declares the option");
            assertFalse(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "the file-change retry compiled the applied/persisted set, not the pending edit");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending menu edit survives the file-change retry");

            assertTrue(ShaderPackAccess.applyPendingOptions(),
                    "explicit Apply recompiles the pending edit and persists it");
            assertTrue(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "Apply compiled the pending edit");
            assertEquals(Map.of("PACK_OPTION", "true"),
                    config.shaders.shaderPackOptionOverrides.getOrDefault(
                            "retry-pack", Map.of()),
                    "Apply persisted the pruned pending overrides under the pack");
            FacetConfig reloaded = FacetConfig.load(configPath);
            assertEquals(Map.of("PACK_OPTION", "true"),
                    reloaded.shaders.shaderPackOptionOverrides.getOrDefault(
                            "retry-pack", Map.of()),
                    "the saved override is on disk");

            // Pack switch resets both option maps to the new pack's persisted entry.
            runtime.pendingOptionValues().put("PACK_OPTION", "false");
            writeFolderPack(packsRoot, "other-pack", Map.of());
            assertTrue(ShaderPackAccess.selectPack("other-pack"));
            assertEquals("other-pack", runtime.activePackName());
            assertTrue(runtime.pendingOptionValues().isEmpty(),
                    "a pack switch resets the pending menu overlay");
            assertTrue(runtime.appliedOptionOverrides().isEmpty(),
                    "a pack switch loads the new pack's persisted overrides");
            assertFalse(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"));
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }
}
