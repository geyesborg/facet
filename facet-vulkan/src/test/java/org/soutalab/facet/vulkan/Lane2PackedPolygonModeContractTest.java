package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: the packed offer-key cache ignored the polygon mode. The state's polygon slot (the
 * signature's SIGNATURE_POLYGON_MODE, encoded by {@link VulkanPolygonModeState#encode}) splits a
 * GL_LINE or GL_POINT batch from a fill one, but {@link RenderStateTable#packedKeyState()} carried
 * no polygon term, so a wireframe offer whose packed bits matched an earlier fill offer took the
 * fill key from the packed cache and drew filled. These cases pin the fix: the encoded front mode
 * rides bits 46-47, FILL (0) leaves the mask as it was, and the front face alone governs.
 * <p>
 * The mode is written through {@link NativeRasterState#polygonMode(int, int)}, the ledger seat every
 * production route (GLSMRasterizer, DirectGlExecutor, the tracker restore) ends at.
 */
class Lane2PackedPolygonModeContractTest {

    private static final long POLYGON_BITS = 3L << 46;

    @BeforeEach
    void startFromGlDefaults() {
        // A neighbouring test may have left a flush hook or a non-fill mode on the shared ledger.
        NativeRasterState.current().beforeChange(null);
        NativeRasterState.current().polygonMode(VulkanPolygonModeState.GL_FRONT_AND_BACK, VulkanPolygonModeState.GL_FILL);
    }

    @AfterEach
    void restoreGlDefaults() {
        NativeRasterState.current().polygonMode(VulkanPolygonModeState.GL_FRONT_AND_BACK, VulkanPolygonModeState.GL_FILL);
    }

    private static void frontMode(int mode) {
        NativeRasterState.current().polygonMode(VulkanPolygonModeState.GL_FRONT, mode);
    }

    @Test
    void fillLeavesTheMaskAsItWas() {
        RenderStateTable table = new RenderStateTable();
        long untouched = table.packedKeyState();
        assertTrue(untouched >= 0L, "the default state is packable");
        assertEquals(0L, untouched & POLYGON_BITS, "fill encodes to 0, so the common-case mask is unchanged");
        frontMode(VulkanPolygonModeState.GL_FILL);
        assertEquals(untouched, table.packedKeyState(), "an explicit fill is the mask a never-touched mode gives");
    }

    @Test
    void lineDiffersFromFillOnlyInThePolygonBits() {
        RenderStateTable table = new RenderStateTable();
        long fill = table.packedKeyState();
        frontMode(VulkanPolygonModeState.GL_LINE);
        long line = table.packedKeyState();
        assertTrue(line >= 0L, "a line offer stays on the packed path");
        assertEquals(((long) VulkanPolygonModeState.LINE) << 46, fill ^ line,
                "a line offer no longer takes the fill key: only bits 46-47 move, to LINE");
        frontMode(VulkanPolygonModeState.GL_FILL);
        assertEquals(fill, table.packedKeyState(), "back to fill restores the exact mask");
    }

    @Test
    void pointDiffersFromFillOnlyInThePolygonBits() {
        RenderStateTable table = new RenderStateTable();
        long fill = table.packedKeyState();
        frontMode(VulkanPolygonModeState.GL_POINT);
        long point = table.packedKeyState();
        assertTrue(point >= 0L, "a point offer stays on the packed path");
        assertEquals(((long) VulkanPolygonModeState.POINT) << 46, fill ^ point,
                "a point offer no longer takes the fill key: only bits 46-47 move, to POINT");
    }

    @Test
    void backModeAloneDoesNotMoveTheMask() {
        RenderStateTable table = new RenderStateTable();
        long fill = table.packedKeyState();
        NativeRasterState.current().polygonMode(VulkanPolygonModeState.GL_BACK, VulkanPolygonModeState.GL_LINE);
        assertEquals(fill, table.packedKeyState(),
                "the front mode governs, as in the state slot; a back-only mode is the shared stated loss");
    }

    @Test
    void unknownFrontModeEncodesAsFill() {
        RenderStateTable table = new RenderStateTable();
        long fill = table.packedKeyState();
        frontMode(0x1234);
        assertEquals(fill, table.packedKeyState(), "an unknown front mode packs as fill, encode()'s answer");
    }
}
