package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pack select/apply on a Facet config that cannot be saved used to throw out of the
 * click handler and crash, after the in-memory selection/overrides were already
 * mutated. Now, mirroring settings Apply (#2386), a selection or option set that
 * cannot be saved is put back, reported for the pack status line, and never thrown.
 * The persist helpers take the config so the contract runs without a live runtime.
 */
class ShaderPackAccessSaveFailureContractTest {

    @Test
    void aReadOnlyConfigKeepsThePreviousSelectionAndSaysSo(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        config.shaders.shaderPack = "OldPack";
        config.setReadOnly();

        boolean saved = ShaderPackAccess.persistSelection(config, "NewPack");

        assertFalse(saved, "the selection was not applied");
        assertEquals("OldPack", config.shaders.shaderPack,
                "the previous persisted selection stays in force");
        assertNotNull(ShaderPackAccess.lastSaveFailure());
        assertTrue(ShaderPackAccess.lastSaveFailure().contains("read-only"),
                ShaderPackAccess.lastSaveFailure());
        assertFalse(Files.exists(dir.resolve("facet-options.json.tmp")));
    }

    @Test
    void aSaveThatThrowsPutsTheSelectionBack(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        config.shaders.shaderPack = "OldPack";
        assertFalse(config.isReadOnly());
        // Make the final move fail: a non-empty directory now stands where the file was.
        Files.deleteIfExists(file);
        Files.createDirectories(file);
        Files.writeString(file.resolve("keep"), "x");

        boolean saved = ShaderPackAccess.persistSelection(config, "");

        assertFalse(saved, "turning packs off was not applied either");
        assertEquals("OldPack", config.shaders.shaderPack,
                "the in-memory selection went back to what is on disk");
        assertNotNull(ShaderPackAccess.lastSaveFailure());
        assertTrue(ShaderPackAccess.lastSaveFailure().contains("Couldn't save"),
                ShaderPackAccess.lastSaveFailure());
    }

    @Test
    void aWritableConfigStillPersistsTheSelection(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);

        boolean saved = ShaderPackAccess.persistSelection(config, "NewPack");

        assertTrue(saved);
        assertEquals("NewPack", config.shaders.shaderPack);
        assertNull(ShaderPackAccess.lastSaveFailure());
        assertTrue(Files.readString(file).contains("NewPack"),
                "the selection reached the file");
    }

    @Test
    void aReadOnlyConfigKeepsThePreviousSavedOverrides(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        config.shaders.optionOverridesFor("TestPack").put("SHADOW_QUALITY", "1");
        config.setReadOnly();

        boolean saved = ShaderPackAccess.persistOptionOverrides(
                config, "TestPack", Map.of("SHADOW_QUALITY", "2"));

        assertFalse(saved, "the options were not saved");
        assertEquals(Map.of("SHADOW_QUALITY", "1"),
                config.shaders.shaderPackOptionOverrides.get("TestPack"),
                "the previous saved overrides stay in force, so a later unrelated "
                        + "save cannot flush the rejected values");
        assertNotNull(ShaderPackAccess.lastSaveFailure());
        assertTrue(ShaderPackAccess.lastSaveFailure().contains("not saved"),
                ShaderPackAccess.lastSaveFailure());
    }

    @Test
    void aFailedFirstSaveLeavesNoOverridesEntryBehind(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        config.setReadOnly();

        boolean saved = ShaderPackAccess.persistOptionOverrides(
                config, "TestPack", Map.of("SHADOW_QUALITY", "2"));

        assertFalse(saved);
        assertFalse(config.shaders.shaderPackOptionOverrides.containsKey("TestPack"),
                "an entry created only for the failed save is removed again");
    }

    @Test
    void aWritableConfigStillPersistsTheOverrides(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        config.shaders.optionOverridesFor("TestPack").put("OLD_OPTION", "1");

        boolean saved = ShaderPackAccess.persistOptionOverrides(
                config, "TestPack", Map.of("SHADOW_QUALITY", "2"));

        assertTrue(saved);
        assertEquals(Map.of("SHADOW_QUALITY", "2"),
                config.shaders.shaderPackOptionOverrides.get("TestPack"),
                "the pending values replace the pack's saved overrides");
        assertNull(ShaderPackAccess.lastSaveFailure());
        assertTrue(Files.readString(file).contains("SHADOW_QUALITY"));
    }
}
