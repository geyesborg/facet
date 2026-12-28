package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A declared palette path is normalised for exact pack-source lookup:
 * backslashes become slashes, leading slashes and {@code ./} segments
 * strip repeatedly, duplicate slashes collapse, and any {@code ..}
 * segment is refused. The normalisation used to replace, rebuild
 * through a builder and rescan for {@code ..} on every declaration, so
 * the usual already-normalised spelling paid two extra passes and a
 * copy to produce the identical string; one scan now decides every
 * ruling in place and returns an already-normalised path itself.
 */
class ColorPropertiesPathsNormalizePalettePathContractTest {

    @Test
    void alreadyNormalisedPathReturnsItself() {
        String declared = "palettes/water_palette.png";
        assertSame(declared, ColorPropertiesPaths.normalizePalettePath(declared));
        String interiorDot = "palettes/./water.png";
        assertSame(interiorDot, ColorPropertiesPaths.normalizePalettePath(interiorDot));
        String trailingSlash = "palettes/water/";
        assertSame(trailingSlash, ColorPropertiesPaths.normalizePalettePath(trailingSlash));
        String dotNames = "..hidden/.palette.png";
        assertSame(dotNames, ColorPropertiesPaths.normalizePalettePath(dotNames));
    }

    @Test
    void leadingSlashesAndDotSegmentsStripRepeatedly() {
        assertEquals("water.png", ColorPropertiesPaths.normalizePalettePath("/water.png"));
        assertEquals("water.png", ColorPropertiesPaths.normalizePalettePath("./water.png"));
        assertEquals("water.png", ColorPropertiesPaths.normalizePalettePath("/././water.png"));
        assertEquals("water.png", ColorPropertiesPaths.normalizePalettePath(".\\water.png"));
        assertEquals("water.png", ColorPropertiesPaths.normalizePalettePath("\\\\water.png"));
        assertEquals(".", ColorPropertiesPaths.normalizePalettePath("/."));
    }

    @Test
    void backslashesAndDuplicateSlashesCollapse() {
        assertEquals("palettes/water.png",
                ColorPropertiesPaths.normalizePalettePath("palettes\\water.png"));
        assertEquals("palettes/water.png",
                ColorPropertiesPaths.normalizePalettePath("palettes//water.png"));
        assertEquals("palettes/water.png",
                ColorPropertiesPaths.normalizePalettePath("palettes\\/water.png"));
        assertEquals("palettes/water/",
                ColorPropertiesPaths.normalizePalettePath("palettes///water//"));
    }

    @Test
    void dotDotSegmentsAreRefusedWhereverTheyStand() {
        assertNull(ColorPropertiesPaths.normalizePalettePath(".."));
        assertNull(ColorPropertiesPaths.normalizePalettePath("../water.png"));
        assertNull(ColorPropertiesPaths.normalizePalettePath("palettes/../water.png"));
        assertNull(ColorPropertiesPaths.normalizePalettePath("palettes/.."));
        assertNull(ColorPropertiesPaths.normalizePalettePath("palettes\\..\\water.png"));
        assertNull(ColorPropertiesPaths.normalizePalettePath("./../water.png"));
    }

    @Test
    void emptyAndPrefixOnlyDeclarationsAreRefused() {
        assertNull(ColorPropertiesPaths.normalizePalettePath(null));
        assertNull(ColorPropertiesPaths.normalizePalettePath(""));
        assertNull(ColorPropertiesPaths.normalizePalettePath("/"));
        assertNull(ColorPropertiesPaths.normalizePalettePath("./"));
        assertNull(ColorPropertiesPaths.normalizePalettePath(".\\"));
    }
}
