package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The hint's half of the honest-advertisement contract (issue #437): the LWJGL3 string and
 * integer surfaces name no extension and no image units, because the Lane 3 compiler
 * refuses every program that uses storage images. The values asserted here are the same
 * ones the capture entry's query router answers - the two surfaces share one story, and
 * for GL_MAX_IMAGE_UNITS one constant.
 */
class FacetGllessHintAdvertisingTest {

    private static int hintInteger(int pname) {
        long buffer = MemoryUtil.memAlloc(4);
        try {
            FacetGllessHint.glGetIntegerv(pname, MemoryUtil.memAddress(buffer));
            return MemoryUtil.memGetInt(MemoryUtil.memAddress(buffer));
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Test
    void extensionsStringIsEmpty() {
        long address = FacetGllessHint.glStringPointer(0x1F03); // GL_EXTENSIONS
        assertEquals("", MemoryUtil.memUTF8(address),
                "no extension is advertised: the storage-image extension is refused by the compiler");
    }

    @Test
    void numExtensionsIsZero() {
        assertEquals(0, hintInteger(0x821D)); // GL_NUM_EXTENSIONS
    }

    @Test
    void maxImageUnitsIsTheServedCount() {
        assertEquals(
                org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.IMAGE_UNITS_SERVED,
                hintInteger(0x8F38), // GL_MAX_IMAGE_UNITS
                "the hint fallback reads the capture entry's one constant");
        assertEquals(0, hintInteger(0x8F38),
                "no image unit is consumable while the compiler refuses storage images");
    }
}
