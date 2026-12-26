package org.soutalab.facet.shader.texture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * {@code appendToFileLocation} splices the suffix with a builder over
 * the original ranges and {@code fromFileLocation} tests the suffix
 * ending at the extension dot in place, instead of copying substrings
 * of the whole location per companion sprite. Both must answer exactly
 * as the substring forms did, including dotted directories, a suffix
 * that is the whole base, and degenerate locations.
 */
class PBRTypeNoSubstringContractTest {

    private static final String[] LOCATIONS = {
            "", ".png", "a.", "_n", "_s", "_n.png", "x_n.y", "stone.png",
            "stone", "textures/block/stone.png", "textures.v2/stone",
            "textures.v2/stone_n.png", "a.b/c.d/stone_s", "dir\\stone_n.png",
            "dir.v2\\stone", "n.png", "_x.png", "stone_N.png", "..png",
            "a/b.c/d_e.f", "textures/block/stone_s", "textures/block/stone_x.png",
    };

    /** The pre-seat substring implementation, as the oracle. */
    private static int mirrorExtensionIndex(String fileLocation) {
        int slash = Math.max(fileLocation.lastIndexOf('/'), fileLocation.lastIndexOf('\\'));
        int dot = fileLocation.lastIndexOf('.');
        return dot > slash + 1 ? dot : -1;
    }

    private static String mirrorAppend(PBRType type, String fileLocation) {
        int extensionIndex = mirrorExtensionIndex(fileLocation);
        if (extensionIndex != -1) {
            return fileLocation.substring(0, extensionIndex) + type.getSuffix()
                    + fileLocation.substring(extensionIndex);
        }
        return fileLocation + type.getSuffix();
    }

    private static PBRType mirrorFrom(String fileLocation) {
        int extensionIndex = mirrorExtensionIndex(fileLocation);
        String base = extensionIndex != -1 ? fileLocation.substring(0, extensionIndex) : fileLocation;
        for (PBRType type : PBRType.values()) {
            if (base.endsWith(type.getSuffix())) {
                return type;
            }
        }
        return null;
    }

    @Test
    void appendMatchesSubstringMirror() {
        for (String location : LOCATIONS) {
            for (PBRType type : PBRType.values()) {
                assertEquals(mirrorAppend(type, location), type.appendToFileLocation(location),
                        type + " append " + location);
            }
        }
    }

    @Test
    void fromMatchesSubstringMirror() {
        for (String location : LOCATIONS) {
            assertEquals(mirrorFrom(location), PBRType.fromFileLocation(location),
                    "from " + location);
        }
    }

    @Test
    void canonicalCompanionsRoundTrip() {
        assertEquals("textures/block/stone_n.png",
                PBRType.NORMAL.appendToFileLocation("textures/block/stone.png"));
        assertEquals(PBRType.NORMAL, PBRType.fromFileLocation("textures/block/stone_n.png"));
        assertEquals(PBRType.SPECULAR, PBRType.fromFileLocation("textures/block/stone_s.png"));
        assertNull(PBRType.fromFileLocation("textures/block/stone.png"));
    }
}
