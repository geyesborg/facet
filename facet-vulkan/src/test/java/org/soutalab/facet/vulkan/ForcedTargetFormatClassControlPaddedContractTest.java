package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetFormatClass;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The {@code facet.vulkan.targetFormatClass} seat: property whitespace is
 * ASCII, so only an ASCII pad is trimmed before the name is matched. A
 * control pad (U+001C, U+0000) or a Unicode pad makes the value an
 * unrecognised name, ignored like any mistyped A/B arm, instead of
 * canonicalising through {@code String.trim} and forcing the class.
 */
class ForcedTargetFormatClassControlPaddedContractTest {

    @Test
    void asciiPaddedNamesStillParse() {
        assertEquals(TargetFormatClass.RGBA16_FLOAT,
                Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass(" RGBA16_FLOAT "));
        assertEquals(TargetFormatClass.RGBA16_FLOAT,
                Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\tRGBA16_FLOAT\r\n"));
        assertEquals(TargetFormatClass.RGBA16_FLOAT,
                Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\u000BRGBA16_FLOAT\f"));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass(" default "));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass(" \t "));
    }

    @Test
    void controlOrUnicodePaddedNamesDoNotForce() {
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\u001CRGBA16_FLOAT"));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("RGBA16_FLOAT\u001F"));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\u0000RGBA16_FLOAT\u0000"));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\u2003RGBA16_FLOAT"));
        assertNull(Lane2ImmediateRecorder.facet$parseForcedTargetFormatClass("\u001Cdefault"));
    }
}
