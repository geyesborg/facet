package org.soutalab.facet.forge.mixin.features.options;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.util.ResourcePackSelectionNames;

class ResourcePackSelectionNamesTest {

    @Test
    void stripsFilePrefixFromFolderAndZipNames() {
        assertEquals("unicode-swap-test", ResourcePackSelectionNames.normalizeName("file/unicode-swap-test"));
        assertEquals("pack.zip", ResourcePackSelectionNames.normalizeName("file/pack.zip"));
    }

    @Test
    void leavesCanonicalNamesUntouched() {
        assertEquals("unicode-swap-test", ResourcePackSelectionNames.normalizeName("unicode-swap-test"));
        assertEquals("pack.zip", ResourcePackSelectionNames.normalizeName("pack.zip"));
        // A bare prefix with no name after it is not a selection name; keep it as-is.
        assertEquals("file/", ResourcePackSelectionNames.normalizeName("file/"));
        assertEquals("", ResourcePackSelectionNames.normalizeName(""));
    }

    @Test
    void normalizeCollapsesDuplicatesCreatedByTheStrip() {
        assertEquals(
                List.of("unicode-swap-test", "other.zip"),
                ResourcePackSelectionNames.normalize(
                        List.of("file/unicode-swap-test", "unicode-swap-test", "file/other.zip")));
    }

    @Test
    void normalizeInPlaceRewritesTheSettingsList() {
        List<String> names = new ArrayList<>(List.of("file/unicode-swap-test"));
        ResourcePackSelectionNames.normalizeInPlace(names);
        assertEquals(List.of("unicode-swap-test"), names);
    }
}
