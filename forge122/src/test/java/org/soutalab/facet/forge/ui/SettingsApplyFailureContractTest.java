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

    private static void unwritable(Path file) throws IOException {
        Files.deleteIfExists(file);
        Files.createDirectories(file);
        Files.writeString(file.resolve("keep"), "x");
    }

    /**
     * A FACET entry modelled on Present Mode: applying it also moves the vanilla
     * {@code enableVsync} flag as the mode's mapping, and unapplying it moves the flag back.
     */
    private record PresentModeLike(ToggleOption entry, AtomicBoolean mode, AtomicBoolean vsyncFlag) {}

    private static PresentModeLike presentModeLike(boolean vsyncBefore) {
        AtomicBoolean mode = new AtomicBoolean(false);
        AtomicBoolean vsyncFlag = new AtomicBoolean(vsyncBefore);
        ToggleOption entry = new ToggleOption("test.present", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class), mode::get,
                v -> {
                    mode.set(v);
                    vsyncFlag.set(!v);
                });
        entry.setValue(true);
        return new PresentModeLike(entry, mode, vsyncFlag);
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

    /**
     * The Present Mode entry is FACET-targeted but moves the vanilla enableVsync flag with it.
     * When the Facet save then fails, options.txt must not be written at all: the flag it would
     * carry (the rolled-back change's) contradicts the mode still on disk, and the next launch's
     * option push drops the explicit request over it (VulkanSwapchain.setVSyncRequested).
     */
    @Test
    void aFailedFacetSaveNeverWritesTheRolledBackVsyncFlag(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        unwritable(file);
        PresentModeLike pm = presentModeLike(true);
        AtomicInteger saves = new AtomicInteger();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(pm.entry()), config, pm.vsyncFlag()::get, true, saves::incrementAndGet);

        assertEquals(0, saves.get(), "options.txt was not written around a failed Facet save");
        assertTrue(pm.vsyncFlag().get(), "the flag is back to what the persisted mode implies");
        assertFalse(pm.mode().get());
        assertNotNull(result.failure());
    }

    /**
     * A vanilla-target change in the same Apply still saves options.txt when the Facet save
     * fails - but the flag it writes must be the restored one, not the rolled-back change's.
     */
    @Test
    void aFailedFacetSaveWritesOptionsTxtWithTheRestoredVsyncFlag(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        unwritable(file);
        PresentModeLike pm = presentModeLike(true);
        AtomicBoolean vanilla = new AtomicBoolean(false);
        ToggleOption vanillaEntry = new ToggleOption("test.vanilla", "test.tooltip", ConfigTarget.VANILLA,
                EnumSet.noneOf(OptionFlag.class), vanilla::get, vanilla::set);
        vanillaEntry.setValue(true);
        AtomicBoolean flagAtSave = new AtomicBoolean();
        AtomicInteger saves = new AtomicInteger();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(pm.entry(), vanillaEntry), config, pm.vsyncFlag()::get, true,
                () -> {
                    flagAtSave.set(pm.vsyncFlag().get());
                    saves.incrementAndGet();
                });

        assertTrue(vanilla.get());
        assertEquals(1, saves.get(), "the vanilla change still flushes options.txt");
        assertTrue(flagAtSave.get(), "the file carries the flag the persisted mode implies");
        assertTrue(pm.vsyncFlag().get());
        assertNotNull(result.failure());
    }

    /**
     * On a successful Facet save the moved flag still reaches options.txt, and only after
     * facet-options.json exists - the file pair never disagrees about the mode on disk.
     */
    @Test
    void aMovedVsyncFlagStillReachesOptionsTxtOnSuccess(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        FacetConfig config = FacetConfig.load(file);
        PresentModeLike pm = presentModeLike(true);
        AtomicBoolean flagAtSave = new AtomicBoolean(true);
        AtomicBoolean facetFileAtSave = new AtomicBoolean();
        AtomicInteger saves = new AtomicInteger();

        FacetVideoSettingsScreen.ApplyResult result = FacetVideoSettingsScreen.applyEntries(
                List.of(pm.entry()), config, pm.vsyncFlag()::get, true,
                () -> {
                    flagAtSave.set(pm.vsyncFlag().get());
                    facetFileAtSave.set(Files.exists(file));
                    saves.incrementAndGet();
                });

        assertNull(result.failure());
        assertEquals(1, saves.get(), "a mode change still flushes the flag to options.txt");
        assertTrue(facetFileAtSave.get(), "options.txt is written only after facet-options.json landed");
        assertFalse(flagAtSave.get(), "the file carries the new flag matching the persisted mode");
        assertFalse(pm.vsyncFlag().get());
    }
}
