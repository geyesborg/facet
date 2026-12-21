package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Non-finite fog colour contract: {@link ImmediateFogState#validParameter}
 * refuses an invalid glFog scalar with no mutation and no fed flag (issue
 * #3072), but the colour entry stored NaN/Infinity in either fog store,
 * marked the parameters fed, and handed the poisoned colour to the terrain
 * FogBlock / immediate snapshot. A non-finite component is refused the same
 * way in both stores; finite values are stored as given.
 */
class ImmediateFogStateNonFiniteColorTest {

    private static ImmediateFogState fresh() {
        return new ImmediateFogState(NativeRasterState.current());
    }

    @Test
    void nonFiniteColourIsRefusedWithNoFeed() {
        ImmediateFogState state = fresh();
        state.color(Float.NaN, 0.5f, 0.5f, 1.0f);
        state.color(0.5f, Float.POSITIVE_INFINITY, 0.5f, 1.0f);
        state.color(0.5f, 0.5f, Float.NEGATIVE_INFINITY, 1.0f);
        state.color(0.5f, 0.5f, 0.5f, Float.NaN);
        assertFalse(state.parametersFed(), "refused colour must not feed the black-fog guard");
        assertEquals(0, state.colorArrivals());
        assertEquals(0.0f, state.getFogColor()[0], 1e-6f);
        assertEquals(0.0f, state.getFogColor()[1], 1e-6f);
        assertEquals(0.0f, state.getFogColor()[2], 1e-6f);
    }

    @Test
    void nonFiniteColourLeavesAPreviousColourStanding() {
        ImmediateFogState state = fresh();
        state.color(0.25f, 0.5f, 0.75f, 1.0f);
        state.color(Float.NaN, Float.NaN, Float.NaN, Float.NaN);
        state.colorMirrored(Float.POSITIVE_INFINITY, 0.0f, 0.0f, 1.0f);
        assertEquals(0.25f, state.getFogColor()[0], 1e-6f);
        assertEquals(0.5f, state.getFogColor()[1], 1e-6f);
        assertEquals(0.75f, state.getFogColor()[2], 1e-6f);
        assertEquals(1, state.colorArrivals());
        assertEquals(0, state.mirrorColorArrivals());
    }

    @Test
    void finiteColourIsStoredAsGiven() {
        ImmediateFogState state = fresh();
        state.color(1.5f, -0.25f, 0.5f, 1.0f);
        assertTrue(state.parametersFed());
        assertEquals(1.5f, state.getFogColor()[0], 1e-6f);
        assertEquals(-0.25f, state.getFogColor()[1], 1e-6f);
    }

    @Test
    void tableStoreRefusesNonFiniteColourTheSameWay() {
        RenderStateTable table = new RenderStateTable();
        table.setFogColor(Float.NaN, 0.5f, 0.5f, 1.0f);
        assertFalse(table.fogParametersFed(), "refused colour must not feed the table guard");
        assertEquals(0.0f, table.fogRed(), 1e-6f);
        table.setFogColor(0.25f, 0.5f, 0.75f, 1.0f);
        assertTrue(table.fogParametersFed());
        assertEquals(0.25f, table.fogRed(), 1e-6f);
        table.setFogColor(0.25f, Float.POSITIVE_INFINITY, 0.75f, 1.0f);
        assertEquals(0.5f, table.fogGreen(), 1e-6f, "previous colour stands");
    }
}
