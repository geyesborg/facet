package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code SkyLayer.normalizeBiomeName} runs on the camera biome in
 * every {@code SkyFrameInputs} construction and on every
 * {@code biomes=} token at pack load. A name that is already in
 * canonical form (plain lowercase, no namespace colon, separator or
 * alias left to apply) is its own normalized form, so it comes back
 * as the same immutable instance instead of a StringBuilder-built
 * copy of the same characters. Anything the general path would drop,
 * fold, reject or alias keeps that path's result exactly.
 */
class SkyBiomeAlreadyNormalizedContractTest {

    @Test
    void alreadyNormalizedNameIsReturnedUnchanged() {
        String plains = "plains";
        assertSame(plains, SkyLayer.normalizeBiomeName(plains));
        String darkForest = "darkforest";
        assertSame(darkForest, SkyLayer.normalizeBiomeName(darkForest));
        String hell = "hell";
        assertSame(hell, SkyLayer.normalizeBiomeName(hell));
        String kelvin = "dar\u212Aforest";
        assertSame(kelvin, SkyLayer.normalizeBiomeName(kelvin));
    }

    @Test
    void spellingsNeedingWorkKeepTheGeneralPath() {
        assertEquals("darkforest", SkyLayer.normalizeBiomeName("Dark Forest"));
        assertEquals("darkforest", SkyLayer.normalizeBiomeName("minecraft:dark_forest"));
        assertEquals("extremehills", SkyLayer.normalizeBiomeName("minecraft:extreme-hills"));
        assertEquals("plains", SkyLayer.normalizeBiomeName("PLAINS"));
        assertEquals("plains", SkyLayer.normalizeBiomeName(" plains "));
        assertEquals("hell", SkyLayer.normalizeBiomeName("nether"));
        assertEquals("hell", SkyLayer.normalizeBiomeName("thenether"));
        assertEquals("hell", SkyLayer.normalizeBiomeName("the_nether"));
        assertEquals("hell", SkyLayer.normalizeBiomeName("minecraft:nether"));
    }

    @Test
    void invalidAndEmptyNamesStayRejected() {
        assertNull(SkyLayer.normalizeBiomeName(null));
        assertNull(SkyLayer.normalizeBiomeName(""));
        assertNull(SkyLayer.normalizeBiomeName("minecraft:"));
        assertNull(SkyLayer.normalizeBiomeName("extreme\u2003hills"));
        assertNull(SkyLayer.normalizeBiomeName("plains\u0001"));
    }
}
