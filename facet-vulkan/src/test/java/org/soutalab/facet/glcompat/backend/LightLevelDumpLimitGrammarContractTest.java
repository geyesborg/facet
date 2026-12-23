package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The light-level dump's line bound
 * ({@code facet.debug.lightLevelDumpLimit}) resolves through the tree's
 * numeric grammar: surrounding ASCII whitespace is ignored, so a padded
 * value is the bound asked for instead of {@code Integer.getInteger}
 * silently resolving it to the default 8192, matching the gate's
 * {@code DebugProps.bool} read. Drives the raw-property production seam
 * {@code MAX_LINES} uses.
 */
class LightLevelDumpLimitGrammarContractTest {

    @Test
    void asciiPaddedLimitIsTheBoundAskedFor() {
        assertEquals(64, LightLevelDump.limitFromProperty(" 64 "));
        assertEquals(16384, LightLevelDump.limitFromProperty("\t16384\r\n"));
        assertEquals(1, LightLevelDump.limitFromProperty(" 1"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(64, LightLevelDump.limitFromProperty("64"));
        assertEquals(16, LightLevelDump.limitFromProperty("0x10"));
        assertEquals(8, LightLevelDump.limitFromProperty("010"));
        assertEquals(8, LightLevelDump.limitFromProperty("+8"));
    }

    @Test
    void unsetUnrecognisedAndBelowOneKeepTheDefault() {
        assertEquals(8192, LightLevelDump.limitFromProperty(null));
        assertEquals(8192, LightLevelDump.limitFromProperty("garbage"));
        assertEquals(8192, LightLevelDump.limitFromProperty(""));
        assertEquals(8192, LightLevelDump.limitFromProperty("99999999999999999999"));
        assertEquals(8192, LightLevelDump.limitFromProperty(" 0 "));
        assertEquals(8192, LightLevelDump.limitFromProperty(" -5 "));
        assertEquals(8192, LightLevelDump.limitFromProperty("\u200364"));
        assertEquals(8192, LightLevelDump.limitFromProperty("64\u001c"));
    }
}
