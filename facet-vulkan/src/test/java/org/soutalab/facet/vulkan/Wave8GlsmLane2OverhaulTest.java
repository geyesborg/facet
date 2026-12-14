package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Wave8GlsmLane2OverhaulTest {

    @Test
    void packedKeyStateTracksGlsmTogglesAndRestoresExactMask() {
        RenderStateTable table = new RenderStateTable();
        long initial = table.packedKeyState();
        assertTrue(initial >= 0L, "standard GLSM defaults pack cleanly into 64-bit mask");

        table.setBlendEnabled(true);
        long blendOn = table.packedKeyState();
        assertNotEquals(initial, blendOn);

        table.setDepthWriteEnabled(false);
        long depthOff = table.packedKeyState();
        assertNotEquals(blendOn, depthOff);

        // Restoring original state restores the exact 64-bit bitmask despite monotonic keyStateVersion.
        long vBefore = table.keyStateVersion();
        table.setDepthWriteEnabled(true);
        table.setBlendEnabled(false);
        assertTrue(table.keyStateVersion() > vBefore);
        assertEquals(initial, table.packedKeyState());
    }

    @Test
    void pipelineStateKeyCollapsesDynamicCullAndDepthAxesWhilePreservingFlags() {
        int[] base = new int[16];
        base[0] = 1; // blend on
        base[1] = 6; // src
        base[2] = 7; // dst
        base[3] = 1; // depthTest on
        base[4] = 1; // depthWrite on
        base[5] = VulkanCullState.BACK;
        base[7] = 0x0203; // GL_LEQUAL

        int[] toggled = base.clone();
        toggled[3] = 0; // depthTest off
        toggled[4] = 0; // depthWrite off
        toggled[5] = VulkanCullState.FRONT | VulkanCullState.FRONT_FACE_CW;
        toggled[7] = 0x0201; // GL_LESS

        long keyA = Lane2ImmediateRecorder.facet$stateKey(VulkanImmediateFormats.POSITION_TEX_COLOR, base);
        long keyB = Lane2ImmediateRecorder.facet$stateKey(VulkanImmediateFormats.POSITION_TEX_COLOR, toggled);
        assertNotEquals(keyA, keyB, "stateKey still distinguishes dynamic states for group capture");

        long pipeA = Lane2ImmediateRecorder.facet$pipelineStateKey(
                VulkanImmediateFormats.POSITION_TEX_COLOR, keyA | Lane2ImmediateRecorder.LINE_KEY_BIT, base);
        long pipeB = Lane2ImmediateRecorder.facet$pipelineStateKey(
                VulkanImmediateFormats.POSITION_TEX_COLOR, keyB | Lane2ImmediateRecorder.LINE_KEY_BIT, toggled);
        assertEquals(pipeA, pipeB, "dynamic cull/depth differences collapse to the same pipeline key");
        assertNotEquals(0L, pipeA & Lane2ImmediateRecorder.LINE_KEY_BIT, "key flag bits are preserved");
    }

    @Test
    void sameDynamicRasterStateSeparatesCullAndDepthChanges() {
        int[] sa = new int[16];
        sa[3] = 1; sa[4] = 1; sa[5] = VulkanCullState.BACK; sa[7] = 0x0203;
        int[] sbSame = sa.clone();
        int[] sbNoCull = sa.clone();
        sbNoCull[5] = VulkanCullState.NONE;
        int[] sbNoDepthWrite = sa.clone();
        sbNoDepthWrite[4] = 0;

        ImmediateGroup a = new ImmediateGroup(null, null, null, VulkanImmediateFormats.POSITION_TEX_COLOR, 1, 0L, sa, 0L);
        ImmediateGroup bSame = new ImmediateGroup(null, null, null, VulkanImmediateFormats.POSITION_TEX_COLOR, 1, 0L, sbSame, 0L);
        ImmediateGroup bNoCull = new ImmediateGroup(null, null, null, VulkanImmediateFormats.POSITION_TEX_COLOR, 1, 0L, sbNoCull, 0L);
        ImmediateGroup bNoDepthWrite = new ImmediateGroup(null, null, null, VulkanImmediateFormats.POSITION_TEX_COLOR, 1, 0L, sbNoDepthWrite, 0L);

        assertTrue(Lane2ImmediateRecorder.facet$sameDynamicRasterState(a, bSame));
        assertFalse(Lane2ImmediateRecorder.facet$sameDynamicRasterState(a, bNoCull));
        assertFalse(Lane2ImmediateRecorder.facet$sameDynamicRasterState(a, bNoDepthWrite));
    }

    @Test
    void asyncStreamStartsDrainsAndClosesCleanly() {
        Lane2AsyncStream stream = new Lane2AsyncStream(null);
        try {
            stream.offer(null, null);
            stream.drain();
            assertEquals("[distEnq=0 distHit=0 distFallback=0 arrayPrewarm=0]", stream.summary());
        } finally {
            stream.close();
        }
    }
}
