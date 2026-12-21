package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-0924: the table's fog fed flag separates a genuine parameter supply (the mixin
 * route) from the fog owner's mirror sync, which republishes the owner's record - initial tuple
 * included - and must not count. An enable toggle alone never counts either way.
 */
class RenderStateTableFogFedTest {

    @Test
    void enableToggleAloneIsNotAParameterFeed() {
        RenderStateTable table = new RenderStateTable();
        table.setFogEnabled(true);
        assertFalse(table.fogParametersFed());
    }

    @Test
    void genuineParameterWriteIsAParameterFeed() {
        RenderStateTable table = new RenderStateTable();
        table.setFogParameter(0x0B63, 12.0f);
        assertTrue(table.fogParametersFed());
    }

    @Test
    void mirrorSyncWritesAreNotAParameterFeed() {
        RenderStateTable table = new RenderStateTable();
        table.beginFogMirrorSync();
        try {
            table.setFogParameter(0x0B63, 12.0f);
            table.setFogColor(0.5f, 0.7f, 1.0f, 1.0f);
        } finally {
            table.endFogMirrorSync();
        }
        assertFalse(table.fogParametersFed());
    }

    @Test
    void invalidParametersAreNotAParameterFeedAndMutateNothing() {
        RenderStateTable table = new RenderStateTable();
        table.setFogParameter(0x0B61, 1.0f);
        table.setFogParameter(0x0B65, 12345.0f);
        table.setFogParameter(0x0B62, -1.0f);
        table.setFogParameter(0x0B62, Float.NaN);
        table.setFogParameter(0x0B62, Float.POSITIVE_INFINITY);
        table.setFogParameter(0x855A, 0.0f);
        assertFalse(table.fogParametersFed());
        assertEquals(2048, table.fogGlMode());
        assertEquals(1.0f, table.fogDensity());
        assertFalse(table.fogRadialRequested());
    }

    @Test
    void invalidParameterAfterValidFeedKeepsStoredValues() {
        RenderStateTable table = new RenderStateTable();
        table.setFogParameter(0x0B65, 9729.0f);
        table.setFogParameter(0x0B62, 0.25f);
        table.setFogParameter(0x855A, 0x855B);
        table.setFogParameter(0x0B65, 42.0f);
        table.setFogParameter(0x0B62, -0.5f);
        table.setFogParameter(0x855A, 0.0f);
        assertTrue(table.fogParametersFed());
        assertEquals(9729, table.fogGlMode());
        assertEquals(0.25f, table.fogDensity());
        assertTrue(table.fogRadialRequested());
    }

    @Test
    void validModeDensityAndDistanceValuesStillFeedAndStore() {
        RenderStateTable table = new RenderStateTable();
        table.setFogParameter(0x0B65, 2049.0f);
        table.setFogParameter(0x0B62, 0.0f);
        table.setFogParameter(0x855A, 0x855C);
        assertTrue(table.fogParametersFed());
        assertEquals(2049, table.fogGlMode());
        assertEquals(0.0f, table.fogDensity());
        assertFalse(table.fogRadialRequested());
    }
}
