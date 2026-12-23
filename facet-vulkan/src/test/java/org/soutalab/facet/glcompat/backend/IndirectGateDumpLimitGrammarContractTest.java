package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The indirect gate dump's line bound
 * ({@code facet.debug.indirectGateDumpLimit}) resolves through the tree's
 * numeric grammar: surrounding ASCII whitespace is ignored, so a padded
 * value is the bound asked for instead of {@code Integer.getInteger}
 * silently resolving it to the default 512, matching the gate's
 * {@code DebugProps.bool} read. Drives the raw-property production seam
 * {@code MAX_LINES} uses.
 */
class IndirectGateDumpLimitGrammarContractTest {

    @Test
    void asciiPaddedLimitIsTheBoundAskedFor() {
        assertEquals(64, IndirectGateDump.limitFromProperty(" 64 "));
        assertEquals(4096, IndirectGateDump.limitFromProperty("\t4096\r\n"));
        assertEquals(1, IndirectGateDump.limitFromProperty(" 1"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(64, IndirectGateDump.limitFromProperty("64"));
        assertEquals(16, IndirectGateDump.limitFromProperty("0x10"));
        assertEquals(8, IndirectGateDump.limitFromProperty("010"));
        assertEquals(8, IndirectGateDump.limitFromProperty("+8"));
    }

    @Test
    void unsetUnrecognisedAndBelowOneKeepTheDefault() {
        assertEquals(512, IndirectGateDump.limitFromProperty(null));
        assertEquals(512, IndirectGateDump.limitFromProperty("garbage"));
        assertEquals(512, IndirectGateDump.limitFromProperty(""));
        assertEquals(512, IndirectGateDump.limitFromProperty("99999999999999999999"));
        assertEquals(512, IndirectGateDump.limitFromProperty(" 0 "));
        assertEquals(512, IndirectGateDump.limitFromProperty(" -5 "));
        assertEquals(512, IndirectGateDump.limitFromProperty("\u200364"));
        assertEquals(512, IndirectGateDump.limitFromProperty("64\u001c"));
    }
}
