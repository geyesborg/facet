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
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(4);
        try {
            long address = MemoryUtil.memAddress(buffer);
            FacetGllessHint.glGetIntegerv(pname, address);
            return MemoryUtil.memGetInt(address);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Test
    void extensionsStringNamesTheWhitelist() {
        long address = FacetGllessHint.glStringPointer(0x1F03); // GL_EXTENSIONS
        assertEquals(
                org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.advertisedExtensionsString(),
                MemoryUtil.memUTF8(address),
                "the string names the same whitelist the capability flags claim - naming "
                        + "nothing rebuilt those flags false (item 19)");
    }

    @Test
    void numExtensionsIsTheWhitelistCount() {
        assertEquals(
                org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.advertisedExtensions().size(),
                hintInteger(0x821D)); // GL_NUM_EXTENSIONS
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

    @Test
    void combinedImageUnitsAndFragmentOutputsIsItsOwnLimit() {
        // Issue #438: 0x8F39 is not the combined texture count (that is 0x8B4D, still 64).
        assertEquals(8, hintInteger(0x8F39),
                "GL_MAX_COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS = 0 served + 8 outputs");
        assertEquals(64, hintInteger(0x8B4D),
                "GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS was already correct and does not move");
    }

    @Test
    void majorVersionIsNotAStringName() {
        // Issue #438: 0x821B is GL_MAJOR_VERSION, an integer query. The string switch used
        // to answer it with the shading-language string under a misread ARB label; the
        // shading-language pname itself (0x8B8C) still answers from the terms.
        assertEquals("", MemoryUtil.memUTF8(FacetGllessHint.glStringPointer(0x821B)));
        assertEquals("3.30", MemoryUtil.memUTF8(FacetGllessHint.glStringPointer(0x8B8C)),
                "GL_SHADING_LANGUAGE_VERSION follows the default 3.3 terms");
    }
}
