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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6881 on the forge production path: a dimension-local compile failure
 * deactivates the pack and leaves it COMPILE_FAILED; returning to the previous
 * working dimension must reactivate it through the world pass' recovery seat
 * without polling the same failing dimension, while automatic recompiles keep
 * compiling the applied/persisted option overrides and leave pending menu edits
 * pending.
 */
class ShaderPackAccessDimensionRecoveryTest {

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
        return shaders;
    }

    @Test
    void returningToTheWorkingDimensionReactivatesThePack(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        writeFolderPack(packsRoot, "dimension-recovery", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", "this is not glsl at all {{{"));
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "dimension-recovery";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection(),
                    "the valid overworld base compiles and activates");
            assertTrue(runtime.packActive());
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertEquals("overworld", runtime.activeDimensionName());
            assertEquals("overworld", runtime.compiledPack().dimensionName());

            runtime.pendingOptionValues().put("PACK_OPTION", "true");

            assertFalse(runtime.noteDimension("minecraft:the_nether"),
                    "the broken world-1 folder must not report a dimension switch");
            assertFalse(runtime.packActive(),
                    "a failed dimension recompile deactivates the pack (R-203)");
            assertNull(runtime.compiledPack());
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state());
            assertEquals("minecraft:the_nether", runtime.failedDimensionName());
            long compileFailuresAfterNether =
                    runtime.activationMachine().compileFailures();

            // The same failing dimension stays failed: no tight retries.
            assertFalse(runtime.noteDimension("minecraft:the_nether"));
            assertFalse(ShaderPackAccess.recoverFailedDimension(
                    runtime, "minecraft:the_nether"));
            assertFalse(runtime.packActive());
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state());
            assertEquals(compileFailuresAfterNether,
                    runtime.activationMachine().compileFailures(),
                    "the same failing dimension must not recompile");

            // Returning to the previously working dimension through the world
            // pass' recovery seat reactivates the pack.
            assertTrue(ShaderPackAccess.recoverFailedDimension(
                    runtime, "minecraft:overworld"),
                    "returning to the working dimension must reactivate the pack");
            assertTrue(runtime.packActive());
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertNull(runtime.failedDimensionName(),
                    "successful recovery clears the failed dimension");
            assertEquals("dimension-recovery", runtime.activePackName());
            assertEquals("minecraft:overworld", runtime.activeDimensionName(),
                    "recovery compiles for the canonical world dimension it was given");
            assertEquals("minecraft:overworld", runtime.compiledPack().dimensionName());
            assertFalse(runtime.appliedOptionValues()
                            .getBooleanValueOrDefault("PACK_OPTION"),
                    "automatic recovery compiles the applied overrides, not pending edits");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending menu edit survives recovery");
            assertFalse(ShaderPackAccess.recoverFailedDimension(
                    runtime, "minecraft:overworld"),
                    "an active pack makes the recovery seat a no-op");

            // noteDimension itself also recovers an inactive failed selection
            // once the world returns to the working dimension.
            assertFalse(runtime.noteDimension("minecraft:the_nether"));
            assertTrue(runtime.noteDimension("minecraft:overworld"),
                    "noteDimension recovers when the world leaves the failed dimension");
            assertTrue(runtime.packActive());
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void vanillaDimensionAliasesShareTheFailedDimensionIdentity(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        writeFolderPack(packsRoot, "dimension-recovery", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", "this is not glsl at all {{{"));
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "dimension-recovery";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            assertFalse(runtime.noteDimension("the_nether"),
                    "the unqualified nether spelling fails on the broken world-1 folder");
            assertEquals("the_nether", runtime.failedDimensionName());
            long compileFailures = runtime.activationMachine().compileFailures();

            assertFalse(ShaderPackAccess.recoverFailedDimension(
                    runtime, "minecraft:the_nether"),
                    "the qualified spelling of the failing dimension must not retry it");
            assertFalse(ShaderPackAccess.recoverFailedDimension(runtime, "nether"),
                    "another alias of the failing dimension must not retry it");
            assertEquals(compileFailures, runtime.activationMachine().compileFailures(),
                    "aliases of the failing dimension must not recompile or poll");
            assertEquals("the_nether", runtime.failedDimensionName(),
                    "a rejected alias leaves the recorded failing dimension intact");

            assertTrue(ShaderPackAccess.recoverFailedDimension(runtime, "overworld"),
                    "returning to the working dimension succeeds by its unqualified alias");
            assertTrue(runtime.packActive());
            assertNull(runtime.failedDimensionName());
            assertEquals("overworld", runtime.activeDimensionName());
            assertEquals("overworld", runtime.compiledPack().dimensionName());

            assertFalse(runtime.noteDimension("minecraft:the_nether"));
            assertEquals("minecraft:the_nether", runtime.failedDimensionName());
            compileFailures = runtime.activationMachine().compileFailures();
            assertFalse(ShaderPackAccess.recoverFailedDimension(runtime, "the_nether"),
                    "the unqualified spelling of the qualified failing dimension is the same dimension");
            assertEquals(compileFailures, runtime.activationMachine().compileFailures(),
                    "a qualified failure and an unqualified alias must not recompile");

            assertTrue(ShaderPackAccess.recoverFailedDimension(
                    runtime, "minecraft:overworld"),
                    "returning to the working dimension succeeds by its qualified alias");
            assertTrue(runtime.packActive());
            assertNull(runtime.failedDimensionName());
            assertEquals("minecraft:overworld", runtime.activeDimensionName());
            assertEquals("minecraft:overworld", runtime.compiledPack().dimensionName());
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void failedExplicitApplyIsRecoveredByTheFileChangeRetry(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        Path shaders = writeFolderPack(packsRoot, "apply-recovery", Map.of());
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "apply-recovery";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection(),
                    "the valid pack compiles and activates");
            assertTrue(runtime.packActive());
            runtime.pendingOptionValues().put("PACK_OPTION", "true");

            // The pack's shader source is broken on disk and the user clicks
            // Apply: the explicit recompile fails and deactivates the pack with
            // no failed dimension, so the world-pass dimension bookkeeping
            // cannot be what records the failure's fingerprint.
            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"),
                    "this is not glsl at all {{{", StandardCharsets.UTF_8);
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "Apply fails while the pack's shader source is broken");
            assertFalse(runtime.packActive());
            assertNull(runtime.compiledPack());
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state());
            assertNull(runtime.failedDimensionName(),
                    "an option apply is not a dimension recompile");
            assertTrue(runtime.appliedOptionOverrides().isEmpty(),
                    "a failed Apply leaves the previous applied overrides in place");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "a failed Apply leaves the pending edit for retry");
            assertFalse(config.shaders.shaderPackOptionOverrides.containsKey("apply-recovery"),
                    "a failed Apply does not persist the pending overrides");

            // Fixing the file on disk releases COMPILE_FAILED through the next
            // world pass' syncSelection (the file-change fingerprint retry).
            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH,
                    StandardCharsets.UTF_8);
            assertTrue(ShaderPackAccess.syncSelection(),
                    "fixing the pack's file releases the apply-failed selection");
            assertTrue(runtime.packActive());
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertFalse(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "the file-change retry compiles the applied/persisted set, not the pending edit");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending menu edit survives the file-change retry");

            // The rest of the world-pass head is a no-op on the recovered pack.
            assertFalse(ShaderPackAccess.recoverFailedDimension(runtime, "overworld"));
            assertFalse(runtime.noteDimension("overworld"));
            assertTrue(runtime.packActive());
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void packSwitchAndFreshActivationClearTheFailedDimension(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        writeFolderPack(packsRoot, "dimension-recovery", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", "this is not glsl at all {{{"));
        writeFolderPack(packsRoot, "other-pack", Map.of());
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "dimension-recovery";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            assertFalse(runtime.noteDimension("minecraft:the_nether"));
            assertEquals("minecraft:the_nether", runtime.failedDimensionName());

            assertTrue(ShaderPackAccess.selectPack("other-pack"),
                    "a pack switch activates the new selection");
            assertTrue(runtime.packActive());
            assertEquals("other-pack", runtime.activePackName());
            assertNull(runtime.failedDimensionName(),
                    "a pack switch clears the old pack's failed dimension");

            // A failed dimension on the original pack is cleared by a fresh
            // activation, the same entry the file-change retry compiles through.
            assertTrue(ShaderPackAccess.selectPack("dimension-recovery"));
            assertTrue(runtime.packActive());
            assertFalse(runtime.noteDimension("minecraft:the_nether"));
            assertEquals("minecraft:the_nether", runtime.failedDimensionName());
            assertTrue(runtime.activate("dimension-recovery"),
                    "a fresh activation over the broken dimension succeeds");
            assertTrue(runtime.packActive());
            assertNull(runtime.failedDimensionName(),
                    "a successful activation clears the failed dimension");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }
}
