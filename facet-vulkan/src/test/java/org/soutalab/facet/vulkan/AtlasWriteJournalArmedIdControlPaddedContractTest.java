package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A control-padded {@code -Dfacet.vulkan.atlasWriteJournal} value refuses: token
 * whitespace is ASCII, so {@code \\u001c13} must stay unarmed like an em-space pad
 * instead of arming the journal for GL texture 13 through {@code String.trim}.
 */
class AtlasWriteJournalArmedIdControlPaddedContractTest {

    @Test
    void canonicalAndAsciiPaddedStillArm() {
        assertEquals(13, AtlasWriteJournal.parseArmedId("13"));
        assertEquals(13, AtlasWriteJournal.parseArmedId(" 13 "));
        assertEquals(13, AtlasWriteJournal.parseArmedId("\t13\r\n"));
        assertEquals(13, AtlasWriteJournal.parseArmedId("\u000b13\f"));
        assertEquals(0, AtlasWriteJournal.parseArmedId("0"));
    }

    @Test
    void controlPaddedIdsRefuse() {
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u001c13"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("13\u001d"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u000113"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u200313"),
                "an em-space pad already refused; a control pad now refuses the same way");
    }

    @Test
    void unsetAndMalformedAreUnchanged() {
        assertEquals(-1, AtlasWriteJournal.parseArmedId(null));
        assertEquals(-1, AtlasWriteJournal.parseArmedId(""));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("  "));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("junk"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("13x"));
    }
}
