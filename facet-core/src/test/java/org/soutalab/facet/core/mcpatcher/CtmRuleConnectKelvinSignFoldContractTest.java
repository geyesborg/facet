package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The {@code connect=} value lowercases ASCII only:
 * {@code String.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a kelvin-spelled {@code block} installed as
 * {@link CtmRule.Connect#BLOCK} instead of refusing as an
 * unrecognised {@code connect=} like other Unicode spellings.
 */
class CtmRuleConnectKelvinSignFoldContractTest {

    private static CtmRule.Connect connectOf(String text) {
        return CtmRule.parse(McPatcherProperties.parse(text), "test.properties").connect();
    }

    @Test
    void kelvinSignConnectRefusesAsUnrecognised() {
        assertEquals(CtmRule.Connect.UNKNOWN,
                connectOf("method=ctm\ntiles=0\nconnect=bloc\u212A\n"));
        assertEquals(CtmRule.Connect.UNKNOWN,
                connectOf("method=ctm\ntiles=0\nconnect=bloc\u212Aormaterial\n"));
    }

    @Test
    void plainConnectSpellingsAreUnchanged() {
        assertEquals(CtmRule.Connect.BLOCK,
                connectOf("method=ctm\ntiles=0\nconnect=block\n"));
        assertEquals(CtmRule.Connect.BLOCK,
                connectOf("method=ctm\ntiles=0\nconnect=BLOCK\n"));
        assertEquals(CtmRule.Connect.BLOCK_OR_MATERIAL,
                connectOf("method=ctm\ntiles=0\nconnect=BlockOrMaterial\n"));
        assertEquals(CtmRule.Connect.MATERIAL,
                connectOf("method=ctm\ntiles=0\nconnect=material\n"));
        assertEquals(CtmRule.Connect.STATE,
                connectOf("method=ctm\ntiles=0\nconnect=state\n"));
        assertEquals(CtmRule.Connect.TILE,
                connectOf("method=ctm\ntiles=0\nconnect=tile\n"));
        assertEquals(CtmRule.Connect.NONE,
                connectOf("method=ctm\ntiles=0\nconnect=none\n"));
        assertEquals(CtmRule.Connect.BLOCK,
                connectOf("method=ctm\ntiles=0\n"));
        assertEquals(CtmRule.Connect.UNKNOWN,
                connectOf("method=ctm\ntiles=0\nconnect=banana\n"));
    }
}
