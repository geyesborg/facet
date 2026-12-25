package org.soutalab.facet.vulkan.lane2;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * SM-2 flush order for the per-light enable mask: the before-change callback submits
 * deferred glyphs under the old state, so it must observe the old mask (with the old
 * light generation and dirty mask) before {@code setLightEnabled} moves any of them,
 * exactly as every other {@link RenderStateTable} setter already orders it.
 */
class RenderStateTableLightEnabledFlushOrderContractTest {

    private RenderStateTable table;
    private final List<long[]> flushObservations = new ArrayList<>();

    @BeforeEach
    void freshTable() {
        NativeRasterState.current().beforeChange(() -> this.flushObservations.add(new long[] {
                this.table.lightsEnabledMask(), this.table.lightGeneration(), this.table.dirtyMask()}));
        this.table = new RenderStateTable();
        this.table.setFlushOnChange(true);
    }

    @AfterEach
    void clearCallback() {
        NativeRasterState.current().beforeChange(null);
    }

    @Test
    void enablingALightFlushesUnderTheOldMask() {
        this.table.setLightEnabled(0, true);

        assertEquals(1, this.flushObservations.size(), "one real change, one flush");
        assertEquals(0L, this.flushObservations.get(0)[0],
                "the flush must still see light 0 disabled: it submits under the old state");
        assertEquals(0L, this.flushObservations.get(0)[1],
                "the light generation moves only after the flush");
        assertEquals(0L, this.flushObservations.get(0)[2],
                "the dirty mask moves only after the flush");
        assertEquals(1, this.table.lightsEnabledMask());
        assertEquals(1L, this.table.lightGeneration());
        assertEquals(RenderStateTable.DIRTY_LIGHT, this.table.dirtyMask());
    }

    @Test
    void disablingALightFlushesUnderTheOldMaskAndARepeatDoesNotFlush() {
        this.table.setLightEnabled(1, true);
        this.table.setLightEnabled(1, true);
        this.table.setLightEnabled(1, false);

        assertEquals(2, this.flushObservations.size(),
                "the repeated enable is a no-op and must not flush");
        assertEquals(0L, this.flushObservations.get(0)[0]);
        assertEquals(2L, this.flushObservations.get(1)[0],
                "the disabling flush must still see light 1 enabled");
        assertEquals(0, this.table.lightsEnabledMask());
        assertEquals(2L, this.table.lightGeneration());
    }

    @Test
    void anOutOfRangeLightNeitherFlushesNorMoves() {
        this.table.setLightEnabled(2, true);
        this.table.setLightEnabled(-1, true);

        assertEquals(0, this.flushObservations.size());
        assertEquals(0, this.table.lightsEnabledMask());
        assertEquals(0L, this.table.lightGeneration());
        assertEquals(0L, this.table.dirtyMask());
    }
}
