package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An option location is frozen into the merged-option table entries the
 * menu and pending values read. It must never freeze a null file path or
 * a negative line index: both used to be accepted here and only blew up
 * unnamed later, on a consumer's dereference or line lookup. The first
 * line is index 0, so no valid location is negative.
 */
class OptionLocationFrozenEntryContractTest {

    private static AbsolutePackPath path() {
        return AbsolutePackPath.fromAbsolutePath("/option-location-test");
    }

    @Test
    void refusesNullFilePathByName() {
        NullPointerException filePath = assertThrows(NullPointerException.class,
                () -> new OptionLocation(null, 0));
        assertEquals("filePath", filePath.getMessage());
    }

    @Test
    void refusesNegativeLineIndexByName() {
        IllegalArgumentException lineIndex = assertThrows(IllegalArgumentException.class,
                () -> new OptionLocation(path(), -1));
        assertTrue(lineIndex.getMessage().contains("lineIndex"));
    }

    @Test
    void firstLineIndexZeroIsValid() {
        AbsolutePackPath path = path();
        OptionLocation location = new OptionLocation(path, 0);
        assertSame(path, location.getFilePath());
        assertEquals(0, location.getLineIndex());
    }

    @Test
    void positiveLineIndexIsKeptAsGiven() {
        OptionLocation location = new OptionLocation(path(), 41);
        assertEquals(41, location.getLineIndex());
        assertEquals("/option-location-test", location.getFilePath().getPathString());
    }
}
