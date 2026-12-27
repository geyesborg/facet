package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.forge.terrain.FacetTerrainDriver;
import org.soutalab.facet.vulkan.pack.PackActivationMachine;
import org.soutalab.facet.vulkan.pack.ShaderPackRuntime;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    @Test
    void readOnlyConfigApplyFailureKeepsRetryEnabledAndPendingEdits(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        writeFolderPack(packsRoot, "retry-pack", Map.of());
        FacetConfig config = FacetConfig.load(tempDir.resolve("facet-options.json"));
        config.shaders.shaderPack = "retry-pack";
        config.setReadOnly();
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection(), "the selected pack compiles");
            assertFalse(ShaderPackAccess.canApplyPendingOptions(),
                    "no pending edit and no failed save leaves Apply disabled");
            runtime.pendingOptionValues().put("PACK_OPTION", "true");
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "a pending edit enables Apply");

            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the compile runs but the read-only config refuses the save");
            assertTrue(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "the option compile still installed the pending value");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "compile success followed by a failed save is recorded");
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "Apply stays enabled for retry even though pending now equals applied");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending edit survives the failed save");
            assertTrue(ShaderPackAccess.lastSaveFailure().contains("read-only"),
                    ShaderPackAccess.lastSaveFailure());
            assertTrue(config.shaders.shaderPackOptionOverrides
                            .getOrDefault("retry-pack", Map.of()).isEmpty(),
                    "the rejected overrides never entered the config");

            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "retrying while still read-only reports the save failure again");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "the retryable failure stays recorded");
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "Apply remains available for another retry");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending edit still survives the retry failure");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void saveFailureRetryPersistsWithoutRecompilingAndClearsRetryState(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        writeFolderPack(packsRoot, "retry-pack", Map.of());
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "retry-pack";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            runtime.pendingOptionValues().put("PACK_OPTION", "true");

            // Make the final config move fail: a non-empty directory stands at the file path.
            Files.deleteIfExists(configPath);
            Files.createDirectories(configPath);
            Files.writeString(configPath.resolve("keep"), "x");
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the compile succeeds but cannot save");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure());
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "Apply stays enabled for the save retry");
            long activationsAfterCompile = runtime.activationMachine().activations();

            Files.delete(configPath.resolve("keep"));
            Files.delete(configPath);
            assertTrue(ShaderPackAccess.applyPendingOptions(),
                    "the retry saves the already compiled pending values");
            assertEquals(activationsAfterCompile, runtime.activationMachine().activations(),
                    "the save retry reuses the applied compile instead of recompiling");
            assertFalse(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "a successful save clears the retry state");
            assertFalse(ShaderPackAccess.canApplyPendingOptions(),
                    "nothing remains to apply after the successful save");
            assertNull(ShaderPackAccess.lastSaveFailure());
            assertEquals(Map.of("PACK_OPTION", "true"),
                    FacetConfig.load(configPath).shaders.shaderPackOptionOverrides
                            .getOrDefault("retry-pack", Map.of()),
                    "the retried save reached disk");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void failedRecompileKeepsApplyEnabledAndRetriesPendingEdit(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path shaders = writeFolderPack(packsRoot, "retry-pack", Map.of());
        FacetConfig config = FacetConfig.load(tempDir.resolve("facet-options.json"));
        config.shaders.shaderPack = "retry-pack";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            runtime.pendingOptionValues().put("PACK_OPTION", "true");
            assertTrue(ShaderPackAccess.canApplyPendingOptions());

            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"),
                    "this is not glsl at all {{{", StandardCharsets.UTF_8);
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the option recompile fails on the broken pack");
            assertFalse(runtime.packActive(), "a failed recompile deactivates the pack");
            assertNull(runtime.activePackName());
            assertNull(runtime.compiledPack());
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state());
            assertEquals("retry-pack", runtime.activationMachine().selectedName(),
                    "the selection is retained so Apply can retry it");
            assertFalse(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "a failed compile never reached the save seat");
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "the pending edit keeps Apply enabled after the failed recompile");
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending edit survives the failed recompile");
            assertTrue(config.shaders.shaderPackOptionOverrides
                            .getOrDefault("retry-pack", Map.of()).isEmpty(),
                    "a failed compile persists nothing");

            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH,
                    StandardCharsets.UTF_8);
            assertTrue(ShaderPackAccess.applyPendingOptions(),
                    "Apply retries the selected pack with the pending edit");
            assertTrue(runtime.packActive());
            assertTrue(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "the retried compile installed the pending edit");
            assertEquals(Map.of("PACK_OPTION", "true"),
                    config.shaders.shaderPackOptionOverrides.getOrDefault("retry-pack", Map.of()),
                    "the successful retry persisted the edit");
            assertFalse(ShaderPackAccess.canApplyPendingOptions(),
                    "after the successful apply there is nothing left to retry");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void redundantReselectAfterFailedSaveKeepsTheFailureReasonVisible(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        writeFolderPack(packsRoot, "retry-pack", Map.of());
        FacetConfig config = FacetConfig.load(tempDir.resolve("facet-options.json"));
        config.shaders.shaderPack = "retry-pack";
        config.setReadOnly();
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            runtime.pendingOptionValues().put("PACK_OPTION", "true");
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the compile succeeds but the read-only config refuses the save");
            String saveFailure = ShaderPackAccess.lastSaveFailure();
            assertNotNull(saveFailure, "the failed save is explained on the state line");
            assertTrue(saveFailure.contains("not saved"), saveFailure);

            assertTrue(ShaderPackAccess.selectPack("retry-pack"),
                    "re-clicking the already ACTIVE pack is a no-op");
            assertEquals(saveFailure, ShaderPackAccess.lastSaveFailure(),
                    "the no-op keeps the save failure so the red state line stays explained");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "the retryable save failure state survives the no-op");
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "Apply stays enabled after the no-op");
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertEquals("true", runtime.pendingOptionValues().get("PACK_OPTION"),
                    "the pending edit is untouched by the no-op");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void terminalFailedPackWithPendingSaveFailureIsReactivatedByApply(@TempDir Path tempDir)
            throws IOException {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        writeFolderPack(packsRoot, "retry-pack", Map.of());
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "retry-pack";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection());
            runtime.pendingOptionValues().put("PACK_OPTION", "true");
            // Make the final config move fail: the compile succeeds, the save does not.
            Files.deleteIfExists(configPath);
            Files.createDirectories(configPath);
            Files.writeString(configPath.resolve("keep"), "x");
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the compile succeeds but cannot save");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure());
            assertTrue(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"),
                    "the failed save left the compiled pack running the pending value");
            long activationsAfterCompile = runtime.activationMachine().activations();

            // The runtime later spends its frame failure budget: terminal FAILED
            // with compiledPack, activePackName and applied values still retained.
            for (long frame = 1L; frame <= 3L; frame++) {
                runtime.activationMachine().frameFailed(frame);
            }
            assertEquals(PackActivationMachine.State.FAILED,
                    runtime.activationMachine().state());
            assertNotNull(runtime.compiledPack(),
                    "a terminal frame failure keeps the compiled pack for the retry");
            assertEquals("retry-pack", runtime.activePackName());
            assertTrue(ShaderPackAccess.canApplyPendingOptions(),
                    "Apply stays enabled for the failed pack while the save awaits retry");

            // The config becomes writable again before the explicit Apply.
            Files.delete(configPath.resolve("keep"));
            Files.delete(configPath);
            assertTrue(ShaderPackAccess.applyPendingOptions(),
                    "explicit Apply reactivates the FAILED pack with the pending values");
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state(),
                    "Apply recompiles instead of only saving while the pack is FAILED");
            assertEquals(activationsAfterCompile + 1,
                    runtime.activationMachine().activations(),
                    "one fresh activation ran for the retry");
            assertTrue(runtime.packActive());
            assertTrue(runtime.appliedOptionValues().getBooleanValueOrDefault("PACK_OPTION"));
            assertFalse(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "the successful retry clears the save failure state");
            assertNull(ShaderPackAccess.lastSaveFailure());
            assertEquals(Map.of("PACK_OPTION", "true"),
                    config.shaders.shaderPackOptionOverrides.getOrDefault("retry-pack", Map.of()),
                    "the successful retry persisted the pending edit");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }

    @Test
    void failedCompileWhileSavePendingKeepsReasonThroughFileChangeRecovery(
            @TempDir Path tempDir) throws Exception {
        Path packsRoot = tempDir.resolve("shaderpacks");
        Path configPath = tempDir.resolve("facet-options.json");
        Path shaders = writeFolderPack(packsRoot, "retry-pack", Map.of());
        Path nether = shaders.resolve("world-1");
        Files.createDirectories(nether);
        Files.writeString(nether.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(nether.resolve("gbuffers_terrain.fsh"),
                "this is not glsl at all {{{", StandardCharsets.UTF_8);
        FacetConfig config = FacetConfig.load(configPath);
        config.shaders.shaderPack = "retry-pack";
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        ShaderPackAccess.installForTest(runtime, config);
        try {
            assertTrue(ShaderPackAccess.syncSelection(),
                    "the overworld base compiles while the nether folder is broken");
            runtime.pendingOptionValues().put("PACK_OPTION", "true");

            Files.deleteIfExists(configPath);
            Files.createDirectories(configPath);
            Files.writeString(configPath.resolve("keep"), "x");
            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "the option compile succeeds but the save is rejected");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure());
            String saveFailure = ShaderPackAccess.lastSaveFailure();
            assertNotNull(saveFailure, "the failed save is explained on the state line");
            assertTrue(saveFailure.contains("not saved"), saveFailure);

            // The dimension switch to the broken nether folder fails and leaves
            // the machine COMPILE_FAILED with the failed selection's fingerprint
            // recorded, exactly as the world-pass head does (R-203).
            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"),
                    "this is not glsl at all {{{", StandardCharsets.UTF_8);
            assertFalse(runtime.noteDimension("minecraft:the_nether"),
                    "the nether folder does not compile");
            assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                    runtime.activationMachine().state());
            Method packFingerprint = ShaderPackAccess.class.getDeclaredMethod(
                    "packFingerprint", Path.class, String.class);
            packFingerprint.setAccessible(true);
            Field fingerprint = ShaderPackAccess.class.getDeclaredField(
                    "failedSelectionFingerprint");
            fingerprint.setAccessible(true);
            fingerprint.set(null, packFingerprint.invoke(null, packsRoot, "retry-pack"));

            assertFalse(ShaderPackAccess.applyPendingOptions(),
                    "Apply still fails to compile the now-broken base shaders");
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "the failed compile leaves the unresolved save failure in place");
            assertEquals(saveFailure, ShaderPackAccess.lastSaveFailure(),
                    "an Apply that fails to compile must not clear the save failure reason");

            Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH,
                    StandardCharsets.UTF_8);
            assertTrue(ShaderPackAccess.syncSelection(),
                    "fixing the pack's file releases the compile-failed selection");
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertTrue(ShaderPackAccess.hasPendingOptionPersistFailure(),
                    "the file-change retry keeps the pending save retry state");
            assertEquals(saveFailure, ShaderPackAccess.lastSaveFailure(),
                    "the ACTIVE state still explains the unresolved save failure");

            Files.delete(configPath.resolve("keep"));
            Files.delete(configPath);
            assertTrue(ShaderPackAccess.applyPendingOptions(),
                    "once the config is writable Apply clears the save failure");
            assertEquals(PackActivationMachine.State.ACTIVE,
                    runtime.activationMachine().state());
            assertFalse(ShaderPackAccess.hasPendingOptionPersistFailure());
            assertNull(ShaderPackAccess.lastSaveFailure());
            assertEquals(Map.of("PACK_OPTION", "true"),
                    FacetConfig.load(configPath).shaders.shaderPackOptionOverrides
                            .getOrDefault("retry-pack", Map.of()),
                    "the retried save reached disk");
        } finally {
            runtime.deactivate();
            ShaderPackAccess.clearTestSeats();
            FacetTerrainDriver.setPackVertexRequirements(null);
        }
    }
}
