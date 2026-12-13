package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contract for #1130 / #1541: raw GL11 blend enable, blend func, blend equation,
 * and color mask calls must update {@link RenderStateTable} in {@code SINGLE_TABLE} mode so
 * {@link RenderStateTable#syncToHousehold()} on {@link DirectGlDispatcher#enterLane3()} does
 * not overwrite them with stale table values.
 */
final class SingleTableRawBlendContractTest {

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_SRC_ALPHA = 0x0302;
    private static final int GL_ONE = 1;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int GL_FUNC_ADD = 0x8006;
    private static final int GL_FUNC_SUBTRACT = 0x800A;

    @AfterEach
    void restoreDefaults() {
        RenderStateTable table = RenderStateTable.current();
        table.setBlendEnabled(false);
        table.setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, 0);
        table.setBlendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
        table.setColorMask(true, true, true, true);
        table.syncToHousehold();
    }

    @Test
    void rawBlendEnableAndAdditiveBlendFuncSurviveSyncToHousehold() {
        assertTrue(RenderStateTable.SINGLE_TABLE, "SINGLE_TABLE must be active");
        RenderStateTable table = RenderStateTable.current();
        table.setBlendEnabled(false);
        table.setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, 0);
        table.setBlendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
        table.setColorMask(true, true, true, true);
        table.syncToHousehold();

        // Simulate GVCR2 RenderExhaust glow: raw GL11.glEnable(GL_BLEND) + GL11.glBlendFunc(GL_SRC_ALPHA, GL_ONE)
        DirectGlCaptureEntry.setCapability(GL_BLEND, true);
        NativeRasterState.glBlendFunc(GL_SRC_ALPHA, GL_ONE);
        NativeRasterState.glBlendEquation(GL_FUNC_SUBTRACT);
        NativeRasterState.glColorMask(true, false, true, false);

        // Simulate enterLane3() -> syncToHousehold()
        table.syncToHousehold();

        assertTrue(table.blendEnabled(), "RenderStateTable must retain raw GL_BLEND=true");
        assertTrue(NativeRasterState.current().blendEnabled(), "NativeRasterState must retain GL_BLEND=true after syncToHousehold");
        assertTrue(Lane2StateMirror.current().blendEnabled(), "Lane2StateMirror must retain GL_BLEND=true after syncToHousehold");

        assertEquals(GL_SRC_ALPHA, NativeRasterState.current().blendSrcRgb());
        assertEquals(GL_ONE, NativeRasterState.current().blendDstRgb());
        assertEquals(GL_SRC_ALPHA, NativeRasterState.current().blendSrcAlpha());
        assertEquals(GL_ONE, NativeRasterState.current().blendDstAlpha());
        assertEquals(GL_FUNC_SUBTRACT, NativeRasterState.current().blendEquationRgb());
        assertEquals(0x5, NativeRasterState.current().colorMask());

        // Raw disable must also survive syncToHousehold
        DirectGlCaptureEntry.setCapability(GL_BLEND, false);
        table.syncToHousehold();
        assertFalse(table.blendEnabled());
        assertFalse(NativeRasterState.current().blendEnabled());
        assertFalse(Lane2StateMirror.current().blendEnabled());
    }
}
