package org.soutalab.facet.vulkan.lane2;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A light restore validates all three arrays before anything moves. The table skipped the
 * ambient comparison once directions or diffuse already differed, so a short or null ambient
 * threw only after the before-change flush and the first two copies - a partial restore with
 * no generation bump or dirty mark. The legacy state's in-place loop had the same shape.
 */
class RestoreLightStateShortArrayContractTest {

    @AfterEach
    void clearCallback() {
        NativeRasterState.current().beforeChange(null);
    }

    @Test
    void aShortAmbientWithDifferingDiffuseMovesNothingOnTheTable() {
        AtomicInteger flushes = new AtomicInteger();
        NativeRasterState.current().beforeChange(flushes::incrementAndGet);
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(true);
        float[] directions = {1, 0, 0, 0, 1, 0};
        float[] diffuse = {0.5f, 0.5f, 0.5f, 0, 0, 0};

        assertThrows(IllegalArgumentException.class,
                () -> table.restoreLightState(directions, diffuse, new float[] {0.9f}, 7424));
        assertThrows(IllegalArgumentException.class,
                () -> table.restoreLightState(directions, diffuse, null, 7424));
        assertThrows(IllegalArgumentException.class,
                () -> table.restoreLightState(new float[5], diffuse, new float[3], 7424));
        assertThrows(IllegalArgumentException.class,
                () -> table.restoreLightState(directions, null, new float[3], 7424));

        assertEquals(0, flushes.get(), "a refused restore must not flush deferred work");
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1}, table.lightDirections());
        assertArrayEquals(new float[] {1, 1, 1, 0, 0, 0}, table.lightDiffuse());
        assertArrayEquals(new float[] {0.2f, 0.2f, 0.2f}, table.lightAmbient());
        assertEquals(7425, table.shadeModel());
        assertEquals(0L, table.lightGeneration());
        assertEquals(0L, table.dirtyMask());
    }

    @Test
    void aShortAmbientWithDifferingDiffuseMovesNothingOnTheLegacyState() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        float[] directions = {1, 0, 0, 0, 1, 0};
        float[] diffuse = {0.5f, 0.5f, 0.5f, 0, 0, 0};

        assertThrows(IllegalArgumentException.class,
                () -> state.restoreLightState(directions, diffuse, new float[] {0.9f, 0.9f},
                        Lane2ImmediateState.SHADE_FLAT));
        assertThrows(IllegalArgumentException.class,
                () -> state.restoreLightState(directions, diffuse, null,
                        Lane2ImmediateState.SHADE_FLAT));
        assertThrows(IllegalArgumentException.class,
                () -> state.restoreLightState(null, diffuse, new float[3],
                        Lane2ImmediateState.SHADE_FLAT));

        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1}, state.lightDirections());
        assertArrayEquals(new float[] {1, 1, 1, 0, 0, 0}, state.lightDiffuse());
        assertArrayEquals(new float[] {0.2f, 0.2f, 0.2f}, state.lightAmbient());
        assertEquals(Lane2ImmediateState.SHADE_SMOOTH, state.shadeModel());
        assertEquals(0L, state.lightGeneration());
    }

    @Test
    void aValidRestoreStillMovesAndReportsOnBoth() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        float[] directions = {0, 0, 1, 0, 0, 1};
        float[] diffuse = {1, 1, 1, 0, 0, 0};
        float[] ambient = {0.2f, 0.2f, 0.2f};
        assertFalse(table.restoreLightState(directions, diffuse, ambient, 7425),
                "restoring the defaults over the defaults moves nothing");
        diffuse[0] = 0.5f;
        assertTrue(table.restoreLightState(directions, diffuse, ambient, 7425));
        assertEquals(0.5f, table.lightDiffuse()[0], 0.0f);
        assertEquals(1L, table.lightGeneration());

        Lane2ImmediateState state = new Lane2ImmediateState();
        assertFalse(state.restoreLightState(directions, new float[] {1, 1, 1, 0, 0, 0}, ambient,
                Lane2ImmediateState.SHADE_SMOOTH));
        assertTrue(state.restoreLightState(directions, diffuse, ambient,
                Lane2ImmediateState.SHADE_SMOOTH));
        assertEquals(0.5f, state.lightDiffuse()[0], 0.0f);
        assertEquals(1L, state.lightGeneration());
    }

    @Test
    void longerArraysKeepTheirFirstValuesRead() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        float[] directions = {0, 0, 1, 0, 0, 1, 9};
        float[] diffuse = {0.5f, 1, 1, 0, 0, 0, 9};
        float[] ambient = {0.2f, 0.2f, 0.2f, 9};
        assertTrue(table.restoreLightState(directions, diffuse, ambient, 7425),
                "an over-long snapshot array was accepted before and stays accepted");
        assertEquals(0.5f, table.lightDiffuse()[0], 0.0f);
        assertArrayEquals(new float[] {0.2f, 0.2f, 0.2f}, table.lightAmbient());
    }
}
