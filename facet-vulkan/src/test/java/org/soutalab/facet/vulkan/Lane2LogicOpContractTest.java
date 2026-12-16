package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND_INVERTED;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND_REVERSE;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_CLEAR;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_COPY;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_COPY_INVERTED;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_EQUIVALENT;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_INVERT;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NAND;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NOR;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NO_OP;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR_INVERTED;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR_REVERSE;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_SET;
import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_XOR;

/**
 * #1822: Lane2 never baked the colour logic op - every immediate family and the model pipeline
 * hardcoded {@code logicOpEnable(false)}, the GL_COLOR_LOGIC_OP enable reached only the register
 * key's bit 5 and the glLogicOp opcode only the GLSM cache and the Lane 3 tracker, so a
 * GL_COLOR_LOGIC_OP + glLogicOp(GL_XOR) batch drew as a plain colour write. These cases pin the
 * seats the fix stands on: the shared GL-to-Vulkan opcode table, the state slot's encoding (the
 * opcode is erased while disabled, DISABLED is 0 so existing keys hold), the ledger's defaults and
 * versioning, the enable/opcode routes into the ledger, the signature-to-state mapping that splits
 * groups and pipeline keys, and the packed offer-key gate that keeps an enabled batch off the
 * packed cache.
 */
class Lane2LogicOpContractTest {

    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    private static final int GL_CLEAR = 0x1500;
    private static final int GL_COPY = 0x1503;
    private static final int GL_XOR = 0x1506;
    private static final int GL_OR = 0x1507;

    private static final DirectGlExecutor EXECUTOR = DirectGlExecutor.EXECUTOR;

    @BeforeEach
    void clearFlushHook() {
        // A neighbouring test may have left a flush hook on the shared ledger.
        NativeRasterState.current().beforeChange(null);
    }

    @AfterEach
    void restoreGlDefaults() {
        DirectGlCaptureEntry.setCapability(GL_COLOR_LOGIC_OP, false);
        EXECUTOR.disable(GL_COLOR_LOGIC_OP);
        EXECUTOR.logicOp(GL_COPY);
        NativeRasterState.current().logicOpEnabled(false);
        NativeRasterState.current().logicOp(GL_COPY);
    }

    @Test
    void opcodeTableMapsEveryGlOpcodeAndUnknownToCopy() {
        // GL_CLEAR..GL_SET in GL order, against the Vulkan ops by name: the two enums share the
        // order, so GL 0x1500 + n is VkLogicOp n, and the table is Lane 3's own.
        int[] expected = {
                VK_LOGIC_OP_CLEAR, VK_LOGIC_OP_AND, VK_LOGIC_OP_AND_REVERSE, VK_LOGIC_OP_COPY,
                VK_LOGIC_OP_AND_INVERTED, VK_LOGIC_OP_NO_OP, VK_LOGIC_OP_XOR, VK_LOGIC_OP_OR,
                VK_LOGIC_OP_NOR, VK_LOGIC_OP_EQUIVALENT, VK_LOGIC_OP_INVERT, VK_LOGIC_OP_OR_REVERSE,
                VK_LOGIC_OP_COPY_INVERTED, VK_LOGIC_OP_OR_INVERTED, VK_LOGIC_OP_NAND, VK_LOGIC_OP_SET,
        };
        for (int n = 0; n < 16; n++) {
            assertEquals(expected[n], VulkanLogicOpState.vkLogicOpOf(GL_CLEAR + n), "GL opcode 0x" + Integer.toHexString(GL_CLEAR + n));
            assertEquals(n, expected[n], "GL 0x1500 + n is VkLogicOp n");
        }
        assertEquals(VK_LOGIC_OP_COPY, VulkanLogicOpState.vkLogicOpOf(0), "an unset opcode is COPY");
        assertEquals(VK_LOGIC_OP_COPY, VulkanLogicOpState.vkLogicOpOf(0x1510), "past GL_SET is COPY");
        assertEquals(VK_LOGIC_OP_COPY, VulkanLogicOpState.vkLogicOpOf(0x9999), "an unknown opcode is COPY, Lane 3's default");
    }

    @Test
    void enabledEncodingRoundTripsEveryOpcode() {
        for (int n = 0; n < 16; n++) {
            int state = VulkanLogicOpState.encode(true, GL_CLEAR + n);
            assertTrue(VulkanLogicOpState.enabled(state));
            assertNotEquals(VulkanLogicOpState.DISABLED, state, "an enabled state never reads as disabled");
            assertEquals(n, VulkanLogicOpState.vkLogicOp(state));
            assertTrue(VulkanLogicOpState.vkLogicOpEnable(state, true));
            assertFalse(VulkanLogicOpState.vkLogicOpEnable(state, false),
                    "without the device feature the batch draws without the logic op, Lane 3's gate");
        }
        assertEquals(VulkanLogicOpState.encode(true, GL_COPY), VulkanLogicOpState.encode(true, 0x9999),
                "an unknown opcode encodes as COPY");
    }

    @Test
    void disabledEncodesUniformlyWhateverTheOpcode() {
        for (int n = 0; n < 16; n++) {
            assertEquals(VulkanLogicOpState.DISABLED, VulkanLogicOpState.encode(false, GL_CLEAR + n),
                    "the opcode is inert while the enable is off");
        }
        assertEquals(0, VulkanLogicOpState.DISABLED, "a scene that never enables the logic op keeps its keys");
        assertFalse(VulkanLogicOpState.enabled(VulkanLogicOpState.DISABLED));
        assertFalse(VulkanLogicOpState.vkLogicOpEnable(VulkanLogicOpState.DISABLED, true));
        assertEquals(VK_LOGIC_OP_COPY, VulkanLogicOpState.vkLogicOp(VulkanLogicOpState.DISABLED));
    }

    @Test
    void ledgerStartsAtGlDefaultsAndVersionsOnlyOnChange() {
        NativeRasterState raster = new NativeRasterState();
        assertFalse(raster.logicOpEnabled());
        assertEquals(GL_COPY, raster.logicOp());

        long version = raster.version();
        raster.logicOpEnabled(true);
        assertTrue(raster.logicOpEnabled());
        assertTrue(raster.version() > version, "a moved enable bumps the capture version");
        version = raster.version();
        raster.logicOpEnabled(true);
        assertEquals(version, raster.version(), "an unchanged enable is not a state change");

        raster.logicOp(GL_XOR);
        assertEquals(GL_XOR, raster.logicOp());
        assertTrue(raster.version() > version, "a moved opcode bumps the capture version");
        version = raster.version();
        raster.logicOp(GL_XOR);
        assertEquals(version, raster.version(), "an unchanged opcode is not a state change");
    }

    @Test
    void executorRoutesReachTheLedger() {
        NativeRasterState raster = NativeRasterState.current();
        // The GLSM front, display-list replay and the attrib restores all reach these seats.
        EXECUTOR.enable(GL_COLOR_LOGIC_OP);
        assertTrue(raster.logicOpEnabled());
        EXECUTOR.logicOp(GL_XOR);
        assertEquals(GL_XOR, raster.logicOp());
        EXECUTOR.disable(GL_COLOR_LOGIC_OP);
        assertFalse(raster.logicOpEnabled());
        assertEquals(GL_XOR, raster.logicOp(), "disabling keeps the opcode, as GL does");
    }

    @Test
    void rawCapabilityRouteWritesLedgerAndRegisterKey() {
        NativeRasterState raster = NativeRasterState.current();
        DirectGlCaptureEntry.setCapability(GL_COLOR_LOGIC_OP, true);
        assertTrue(raster.logicOpEnabled(), "the raw door lands in the ledger Lane 2 captures from");
        assertTrue(Lane2StateMirror.current().register().key().logicOpEnabled(),
                "and still in the register key bit 5 the converter seeds from");
        assertTrue(DirectGlCaptureEntry.sharedEnabled(GL_COLOR_LOGIC_OP));
        DirectGlCaptureEntry.setCapability(GL_COLOR_LOGIC_OP, false);
        assertFalse(raster.logicOpEnabled());
        assertFalse(Lane2StateMirror.current().register().key().logicOpEnabled());
        assertFalse(DirectGlCaptureEntry.sharedEnabled(GL_COLOR_LOGIC_OP));
    }

    private static int[] stateOf(boolean enabled, int opcode) {
        int[] signature = new int[ModelReplayFastPath.SIGNATURE];
        signature[Lane2ImmediateRecorder.SIGNATURE_COLOR_MASK] = VulkanColorBlendState.allChannels();
        signature[Lane2ImmediateRecorder.SIGNATURE_CULL_FACE] = 0x0405;
        signature[Lane2ImmediateRecorder.SIGNATURE_FRONT_FACE] = 0x0901;
        signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_FUNC] = 515;
        signature[Lane2ImmediateRecorder.SIGNATURE_POLYGON_MODE] = VulkanPolygonModeState.GL_FILL;
        signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OP] = enabled ? 1 : 0;
        signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OPCODE] = opcode;
        int[] state = new int[18];
        Lane2ImmediateRecorder.facet$stateFromSignature(signature, state);
        return state;
    }

    private static long keyOf(int[] state) {
        return Lane2ImmediateRecorder.facet$stateKey(VulkanImmediateFormats.POSITION_COLOR, state);
    }

    @Test
    void signatureReachesTheStateSlotAndSplitsKeys() {
        int[] off = stateOf(false, GL_COPY);
        int[] onCopy = stateOf(true, GL_COPY);
        int[] onXor = stateOf(true, GL_XOR);
        int[] offXor = stateOf(false, GL_XOR);

        assertEquals(VulkanLogicOpState.DISABLED, off[17]);
        assertEquals(VulkanLogicOpState.encode(true, GL_XOR), onXor[17]);
        assertEquals(VulkanLogicOpState.encode(true, GL_XOR), Lane2ImmediateRecorder.facet$logicOp(onXor));

        assertNotEquals(keyOf(off), keyOf(onCopy), "an enable-only change keys a different group and pipeline");
        assertNotEquals(keyOf(onCopy), keyOf(onXor), "an opcode-only change under the enable does too");
        assertArrayEquals(off, offXor, "an opcode moved while disabled is the same state");
        assertEquals(keyOf(off), keyOf(offXor), "and the same group and pipeline");

        assertNotEquals(VulkanModelInstances.facet$pipelineStateKey(off),
                VulkanModelInstances.facet$pipelineStateKey(onXor),
                "the model pipeline identity discriminates the logic op too");
        assertEquals(VulkanModelInstances.facet$pipelineStateKey(off),
                VulkanModelInstances.facet$pipelineStateKey(offXor));
    }

    @Test
    void preSlotStateArraysMapAsBefore() {
        int[] signature = new int[ModelReplayFastPath.SIGNATURE];
        signature[Lane2ImmediateRecorder.SIGNATURE_COLOR_MASK] = VulkanColorBlendState.allChannels();
        signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OP] = 1;
        signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OPCODE] = GL_XOR;
        int[] seventeen = new int[17];
        Lane2ImmediateRecorder.facet$stateFromSignature(signature, seventeen);
        int[] eighteen = new int[18];
        Lane2ImmediateRecorder.facet$stateFromSignature(signature, eighteen);
        for (int i = 0; i < 17; i++) {
            assertEquals(eighteen[i], seventeen[i], "slot " + i + " keeps its meaning");
        }
        assertEquals(VulkanLogicOpState.DISABLED, Lane2ImmediateRecorder.facet$logicOp(seventeen),
                "a pre-slot state array reads as logic op off");

        int[] standard = Lane2ImmediateRecorder.facet$immediateStandardState(1, true, false, false, false);
        assertEquals(18, standard.length);
        assertEquals(VulkanLogicOpState.DISABLED, standard[17],
                "the prewarmed standard set stays the pipelines it always warmed");
    }

    @Test
    void enabledLogicOpLeavesThePackedOfferCache() {
        RenderStateTable table = RenderStateTable.current();
        NativeRasterState raster = NativeRasterState.current();
        raster.logicOpEnabled(false);
        long disabled = table.packedKeyState();
        assertTrue(disabled >= 0L, "the default state is packable, so the gate below is what refuses");
        raster.logicOpEnabled(true);
        assertEquals(-1L, table.packedKeyState(),
                "the packed bits carry no logic op, so an enabled one takes the full signature path");
        raster.logicOpEnabled(false);
        assertEquals(disabled, table.packedKeyState(), "disabled keeps the packed answer it had");
    }

    @Test
    void stateVersionSeesBothInputs() {
        org.soutalab.facet.vulkan.lane2.Lane2ImmediateState state =
                new org.soutalab.facet.vulkan.lane2.Lane2ImmediateState();
        long before = state.keyStateVersion();
        state.logicOpEnabled(true);
        assertNotEquals(before, state.keyStateVersion(), "the signature cache sees the enable move");
        before = state.keyStateVersion();
        state.logicOp(GL_OR);
        assertNotEquals(before, state.keyStateVersion(), "and the opcode move");
        state.logicOpEnabled(false);
        state.logicOp(GL_COPY);
    }
}
