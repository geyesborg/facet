package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;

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
 * Issue #6768: the applied/persisted option overrides and the pending menu
 * edits are separate sets. An automatic recompile (dimension change, file
 * change retry) compiles only the applied/persisted values and leaves pending
 * edits untouched; only the explicit Apply compiles the pending map and makes
 * it the new applied set.
 */
class PackPendingOptionRecompileContractTest {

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

    private static void writeFolderPack(Path packsRoot, String packName,
                                        Map<String, String> extraFiles) throws IOException {
        Path shaders = packsRoot.resolve(packName).resolve("shaders");
        Files.createDirectories(shaders);
        for (var entry : minimalPackFiles().entrySet()) {
            Files.writeString(shaders.resolve(entry.getKey()), entry.getValue(),
                    StandardCharsets.UTF_8);
        }
        for (var entry : extraFiles.entrySet()) {
            Path target = shaders.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
        }
    }

    private static void writeDimensionPack(Path packsRoot) throws IOException {
        writeFolderPack(packsRoot, "dim-pack", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", TERRAIN_FSH));
    }

    @Test
    void pendingMenuEditIsNotCompiledOnDimensionRecompile(@TempDir Path packsRoot)
            throws IOException {
        writeDimensionPack(packsRoot);
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        try {
            runtime.resetOptionValues(Map.of("PACK_OPTION", "true"));
            assertTrue(runtime.activate("dim-pack"));
            assertEquals(OptionalBoolean.TRUE,
                    runtime.appliedOptionValues().getBooleanValue("PACK_OPTION"));

            // Unapplied menu edit: the screen writes straight into pending.
            runtime.pendingOptionValues().put("PACK_OPTION", "false");

            assertTrue(runtime.noteDimension("minecraft:the_nether"),
                    "the dimension switch still recompiles the pack");
            assertEquals("minecraft:the_nether", runtime.activeDimensionName());
            assertEquals(OptionalBoolean.TRUE,
                    runtime.appliedOptionValues().getBooleanValue("PACK_OPTION"),
                    "dimension recompile compiles applied/persisted overrides, not pending edits");
            assertEquals("false", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending menu edit stays pending across dimension recompile");
            assertEquals(Map.of("PACK_OPTION", "true"), runtime.appliedOptionOverrides(),
                    "the automatic recompile leaves the applied set unchanged");
        } finally {
            runtime.deactivate();
        }
    }

    @Test
    void explicitApplyCompilesPendingThenAutomaticRecompileUsesNewApplied(@TempDir Path packsRoot)
            throws IOException {
        writeDimensionPack(packsRoot);
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        try {
            runtime.resetOptionValues(Map.of("PACK_OPTION", "true"));
            assertTrue(runtime.activate("dim-pack"));
            runtime.pendingOptionValues().put("PACK_OPTION", "false");

            assertTrue(runtime.applyPendingOptions(),
                    "explicit Apply still recompiles the pending options");
            assertFalse(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "Apply compiles the pending edit");
            assertEquals(Map.of("PACK_OPTION", "false"), runtime.appliedOptionOverrides(),
                    "a successful Apply commits the pending set as applied");

            // A later pending edit must not leak into the next automatic recompile.
            runtime.pendingOptionValues().put("PACK_OPTION", "true");
            assertTrue(runtime.noteDimension("minecraft:the_nether"));
            assertFalse(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "automatic recompile keeps the applied value committed by Apply");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the later pending edit stays pending");
        } finally {
            runtime.deactivate();
        }
    }
}
