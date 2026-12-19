package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.ToggleOption;

/**
 * Apply on a Facet config that cannot be saved used to pretend: the entry's pending value was
 * cleared, the in-memory setting changed, the side effects fired, and the write was skipped
 * (read-only config) or threw after the entries were marked clean. Now a change that cannot be
 * saved is not applied, stays pending, fires no side effect, and reports why.
 */
class SettingsApplyFailureContractTest {

    private record Fixture(ToggleOption entry, AtomicBoolean backing) {}

    private static Fixture facetToggle() {
        AtomicBoolean backing = new AtomicBoolean(false);
        ToggleOption entry = new ToggleOption("test.toggle", "test.tooltip", ConfigTarget.FACET,
                EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD), backing::get, backing::set);
        entry.setValue(true);
        return new Fixture(entry, backing);
    }


    @Test
    void aReadOnlyConfigKeepsTheChangePendingAndSaysSo(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        config.setReadOnly();
        Fixture f = facetToggle();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(f.entry()), config, () -> false, false, () -> { });

        assertFalse(f.backing().get(), "the setting was not changed in memory");
        assertTrue(f.entry().hasChanged(), "the change is still pending");
        assertTrue(result.flags().isEmpty(), "no side effect fires for a change that did not happen");
        assertNotNull(result.failure());
        assertTrue(result.failure().contains("read-only"), result.failure());
        assertFalse(Files.exists(dir.resolve("facet-options.json.tmp")));
    }

    @Test
    void aSaveThatThrowsPutsTheChangeBackAndKeepsItPending(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        assertFalse(config.isReadOnly());
        // Make the final move fail: a non-empty directory now stands where the file was.
        Files.deleteIfExists(file);
        Files.createDirectories(file);
        Files.writeString(file.resolve("keep"), "x");
        Fixture f = facetToggle();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(f.entry()), config, () -> false, false, () -> { });

        assertFalse(f.backing().get(), "the in-memory setting went back to what is on disk");
        assertTrue(f.entry().hasChanged(), "the change stays pending");
        assertEquals(Boolean.TRUE, f.entry().getValue(), "and still shows the value the player chose");
        assertTrue(result.flags().isEmpty());
        assertNotNull(result.failure());
        assertTrue(result.failure().contains("Couldn't save"), result.failure());
    }

    @Test
    void aWritableConfigStillAppliesSavesAndFiresItsFlags(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        Fixture f = facetToggle();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(f.entry()), config, () -> false, false, () -> { });

        assertTrue(f.backing().get());
        assertFalse(f.entry().hasChanged());
        assertEquals(EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD), result.flags());
        assertNull(result.failure());
        assertTrue(Files.exists(dir.resolve("facet-options.json")));
    }

    @Test
    void vanillaEntriesStillApplyWhenTheFacetConfigIsReadOnly(@TempDir Path dir) throws IOException {
        FacetConfig config = FacetConfig.load(dir.resolve("facet-options.json"));
        config.setReadOnly();
        AtomicBoolean vanilla = new AtomicBoolean(false);
        ToggleOption entry = new ToggleOption("test.vanilla", "test.tooltip", ConfigTarget.VANILLA,
                EnumSet.noneOf(OptionFlag.class), vanilla::get, vanilla::set);
        entry.setValue(true);
        AtomicInteger saves = new AtomicInteger();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(entry), config, () -> false, false, saves::incrementAndGet);

        assertTrue(vanilla.get());
        assertEquals(1, saves.get());
        assertNull(result.failure());
    }
}
