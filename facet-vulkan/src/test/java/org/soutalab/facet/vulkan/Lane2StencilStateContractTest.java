package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: Lane2 never honoured GL_STENCIL_TEST - the raster ledger held only the
 * front write mask the clear seats read, no immediate pipeline declared a stencil
 * dynamic state, and nothing issued vkCmdSetStencil*, so a batch drawn under a
 * stencil test into a stencil-bearing target rendered unclipped and wrote no
 * stencil. These cases pin the seats the fix stands on: the ledger's GL defaults
 * and its front/back independence as the executor writes it, the enable's two
 * routes (executor mirror, raw capability door), the capture's enable gate that
 * the merge split and the batch-state key share, the GL->VK tables the capture
 * maps through, and the pass-format predicate that keeps stencilTestEnable off a
 * pass with no stencil attachment.
 */
class Lane2StencilStateContractTest {

    private static final int GL_FRONT = 0x0404;
    private static final int GL_BACK = 0x0405;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_ALWAYS = 0x0207;
    private static final int GL_KEEP = 0x1E00;

    private static final DirectGlExecutor EXECUTOR = DirectGlExecutor.EXECUTOR;

    @BeforeEach
    void clearFlushHook() {
        // A neighbouring test may have left a flush hook on the shared ledger.
        NativeRasterState.current().beforeChange(null);
    }

    @AfterEach
    void restoreGlDefaults() {
        EXECUTOR.disable(GL_STENCIL_TEST);
        EXECUTOR.stencilFunc(GL_ALWAYS, 0, 0xFFFFFFFF);
        EXECUTOR.stencilOp(GL_KEEP, GL_KEEP, GL_KEEP);
        EXECUTOR.stencilMask(0xFFFFFFFF);
    }

    @Test
    void ledgerStartsAtGlDefaults() {
        NativeRasterState fresh = new NativeRasterState();
        assertFalse(fresh.stencilTestEnabled());
        assertEquals(GL_ALWAYS, fresh.stencilFunc());
        assertEquals(0, fresh.stencilRef());
        assertEquals(0xFFFFFFFF, fresh.stencilCompareMask());
        assertEquals(0xFFFFFFFF, fresh.stencilWriteMask());
        assertEquals(GL_KEEP, fresh.stencilFail());
        assertEquals(GL_KEEP, fresh.stencilZFail());
        assertEquals(GL_KEEP, fresh.stencilZPass());
        assertEquals(GL_ALWAYS, fresh.stencilBackFunc());
        assertEquals(0, fresh.stencilBackRef());
        assertEquals(0xFFFFFFFF, fresh.stencilBackCompareMask());
        assertEquals(0xFFFFFFFF, fresh.stencilBackWriteMask());
        assertEquals(GL_KEEP, fresh.stencilBackFail());
        assertEquals(GL_KEEP, fresh.stencilBackZFail());
        assertEquals(GL_KEEP, fresh.stencilBackZPass());
        assertSame(Lane2StencilState.DISABLED, fresh.stencilCapture(), "a disabled test captures DISABLED");

        // GL's defaults, enabled, are the DISABLED constant's faces with the test on.
        fresh.stencilTestEnabled(true);
        Lane2StencilState enabled = fresh.stencilCapture();
        assertTrue(enabled.enabled);
        assertEquals(VK10.VK_COMPARE_OP_ALWAYS, enabled.frontCompareOp);
        assertEquals(VK10.VK_STENCIL_OP_KEEP, enabled.backPassOp);
        assertEquals(0xFFFFFFFF, enabled.backWriteMask);
        assertEquals(0, enabled.frontReference);
    }

    @Test
    void executorWritesFacesIndependentlyAndBumpTheVersion() {
        NativeRasterState raster = NativeRasterState.current();
        long version = raster.version();
        EXECUTOR.stencilFuncSeparate(GL_FRONT, 0x0202, 1, 0xFF); // GL_EQUAL
        EXECUTOR.stencilFuncSeparate(GL_BACK, 0x0205, 2, 0x0F); // GL_NOTEQUAL
        assertTrue(raster.version() > version, "a moved stencil state bumps the capture version");
        assertEquals(0x0202, raster.stencilFunc());
        assertEquals(1, raster.stencilRef());
        assertEquals(0xFF, raster.stencilCompareMask());
        assertEquals(0x0205, raster.stencilBackFunc());
        assertEquals(2, raster.stencilBackRef());
        assertEquals(0x0F, raster.stencilBackCompareMask());

        EXECUTOR.stencilOpSeparate(GL_BACK, 0, 0x1E01, 0x1E02); // ZERO, REPLACE, INCR
        assertEquals(GL_KEEP, raster.stencilFail(), "a back-face op leaves the front alone");
        assertEquals(0, raster.stencilBackFail());
        assertEquals(0x1E01, raster.stencilBackZFail());
        assertEquals(0x1E02, raster.stencilBackZPass());

        EXECUTOR.stencilMaskSeparate(GL_BACK, 0x0F);
        assertEquals(0xFFFFFFFF, raster.stencilWriteMask(), "the clear seats' front mask is untouched");
        assertEquals(0x0F, raster.stencilBackWriteMask());

        // The unseparated forms are GL_FRONT_AND_BACK.
        EXECUTOR.stencilMask(0xAA);
        assertEquals(0xAA, raster.stencilWriteMask());
        assertEquals(0xAA, raster.stencilBackWriteMask());
        EXECUTOR.stencilOp(0x1E01, 0x1E01, 0x1E01);
        assertEquals(0x1E01, raster.stencilZPass());
        assertEquals(0x1E01, raster.stencilBackZPass());

        long settled = raster.version();
        EXECUTOR.stencilMask(0xAA);
        assertEquals(settled, raster.version(), "an unchanged write is not a state change");
    }

    @Test
    void bothEnableRoutesReachTheLedger() {
        NativeRasterState raster = NativeRasterState.current();
        // The executor seat: the GLSM front, display-list replay and attrib restore pass here.
        EXECUTOR.enable(GL_STENCIL_TEST);
        assertTrue(raster.stencilTestEnabled());
        EXECUTOR.disable(GL_STENCIL_TEST);
        assertFalse(raster.stencilTestEnabled());
        // The raw capability door, which never reaches the executor.
        DirectGlCaptureEntry.setCapability(GL_STENCIL_TEST, true);
        assertTrue(raster.stencilTestEnabled());
        DirectGlCaptureEntry.setCapability(GL_STENCIL_TEST, false);
        assertFalse(raster.stencilTestEnabled());
    }

    @Test
    void captureSplitsOnlyWhileTheTestIsEnabled() {
        NativeRasterState raster = new NativeRasterState();
        Lane2StencilState disabledOpen = raster.stencilCapture();
        raster.stencilFunc(0x0408, 0x0202, 7, 0xFF);
        raster.stencilOp(0x0408, 0x1E01, 0x1E01, 0x1E01);
        raster.stencilWriteMask(0x0408, 0x0F);
        assertFalse(Lane2StencilState.splits(disabledOpen, raster.stencilCapture()),
                "disabled-state values cannot reach a draw and must not split a group");

        raster.stencilTestEnabled(true);
        Lane2StencilState enabledOpen = raster.stencilCapture();
        assertTrue(Lane2StencilState.splits(disabledOpen, enabledOpen), "the enable itself splits");
        assertSame(enabledOpen, raster.stencilCapture(), "an unmoved ledger hands out the same snapshot");

        raster.stencilFunc(GL_BACK, 0x0202, 8, 0xFF);
        assertTrue(Lane2StencilState.splits(enabledOpen, raster.stencilCapture()),
                "an enabled test splits on a moved back-face reference");
        raster.stencilFunc(GL_BACK, 0x0202, 7, 0xFF);
        assertFalse(Lane2StencilState.splits(enabledOpen, raster.stencilCapture()),
                "a value moved back is the same state, by value");
    }

    @Test
    void funcMapsAllEightGlComparisons() {
        int[][] pairs = {
                {0x0200, VK10.VK_COMPARE_OP_NEVER}, {0x0201, VK10.VK_COMPARE_OP_LESS},
                {0x0202, VK10.VK_COMPARE_OP_EQUAL}, {0x0203, VK10.VK_COMPARE_OP_LESS_OR_EQUAL},
                {0x0204, VK10.VK_COMPARE_OP_GREATER}, {0x0205, VK10.VK_COMPARE_OP_NOT_EQUAL},
                {0x0206, VK10.VK_COMPARE_OP_GREATER_OR_EQUAL}, {0x0207, VK10.VK_COMPARE_OP_ALWAYS},
        };
        NativeRasterState raster = new NativeRasterState();
        raster.stencilTestEnabled(true);
        for (int[] pair : pairs) {
            raster.stencilFunc(GL_FRONT, pair[0], 0, 0xFF);
            raster.stencilFunc(GL_BACK, pair[0], 0, 0xFF);
            Lane2StencilState captured = raster.stencilCapture();
            assertEquals(pair[1], captured.frontCompareOp, "front func 0x" + Integer.toHexString(pair[0]));
            assertEquals(pair[1], captured.backCompareOp, "back func 0x" + Integer.toHexString(pair[0]));
        }
    }

    @Test
    void opMapsAllEightGlStencilOps() {
        int[][] pairs = {
                {0x1E00, VK10.VK_STENCIL_OP_KEEP}, {0, VK10.VK_STENCIL_OP_ZERO},
                {0x1E01, VK10.VK_STENCIL_OP_REPLACE}, {0x1E02, VK10.VK_STENCIL_OP_INCREMENT_AND_CLAMP},
                {0x8507, VK10.VK_STENCIL_OP_INCREMENT_AND_WRAP}, {0x1E03, VK10.VK_STENCIL_OP_DECREMENT_AND_CLAMP},
                {0x8508, VK10.VK_STENCIL_OP_DECREMENT_AND_WRAP}, {0x150A, VK10.VK_STENCIL_OP_INVERT},
        };
        NativeRasterState raster = new NativeRasterState();
        raster.stencilTestEnabled(true);
        for (int[] pair : pairs) {
            raster.stencilOp(0x0408, pair[0], pair[0], pair[0]);
            Lane2StencilState captured = raster.stencilCapture();
            String op = "op 0x" + Integer.toHexString(pair[0]);
            assertEquals(pair[1], captured.frontFailOp, op);
            assertEquals(pair[1], captured.frontDepthFailOp, op);
            assertEquals(pair[1], captured.frontPassOp, op);
            assertEquals(pair[1], captured.backFailOp, op);
            assertEquals(pair[1], captured.backDepthFailOp, op);
            assertEquals(pair[1], captured.backPassOp, op);
        }
    }

    @Test
    void enableIsIssuedOnlyIntoAStencilBearingPass() {
        assertTrue(Lane2StencilState.testIssued(true, VK10.VK_FORMAT_D24_UNORM_S8_UINT));
        assertTrue(Lane2StencilState.testIssued(true, VK10.VK_FORMAT_D32_SFLOAT_S8_UINT));
        assertFalse(Lane2StencilState.testIssued(true, VK10.VK_FORMAT_D32_SFLOAT),
                "no stencil plane: GL passes the test and writes nothing, which is the test off");
        assertFalse(Lane2StencilState.testIssued(true, VK10.VK_FORMAT_X8_D24_UNORM_PACK32));
        assertFalse(Lane2StencilState.testIssued(false, VK10.VK_FORMAT_D24_UNORM_S8_UINT));

        NativeRasterState raster = new NativeRasterState();
        raster.stencilTestEnabled(true);
        raster.stencilFunc(0x0408, 0x0202, 1, 0xFF);
        Lane2StencilState captured = raster.stencilCapture();
        assertSame(captured, captured.forPass(VK10.VK_FORMAT_D24_UNORM_S8_UINT));
        assertSame(Lane2StencilState.DISABLED, captured.forPass(VK10.VK_FORMAT_D32_SFLOAT));
    }

    @Test
    void batchStateEquivalenceDiscriminatesStencilUnderTheEnableGate() {
        ImmediateGroup a = group();
        ImmediateGroup b = group();
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "two stencil-off groups share a batch state key");

        NativeRasterState raster = new NativeRasterState();
        raster.stencilTestEnabled(true);
        raster.stencilFunc(0x0408, 0x0202, 1, 0xFF);
        b.stencil = raster.stencilCapture();
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "an enabled stencil must not share the key bindState issues from");

        NativeRasterState twin = new NativeRasterState();
        twin.stencilTestEnabled(true);
        twin.stencilFunc(0x0408, 0x0202, 1, 0xFF);
        a.stencil = twin.stencilCapture();
        assertTrue(a.stencil != b.stencil, "two ledgers' snapshots are distinct instances");
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b), "equal stencil states share the key");

        twin.stencilFunc(GL_BACK, 0x0202, 2, 0xFF);
        a.stencil = twin.stencilCapture();
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b), "a moved back reference splits the key");
    }

    private static ImmediateGroup group() {
        return ImmediateGroup.obtain(null, new float[16], new float[16],
                VulkanImmediateFormats.POSITION_COLOR, 0, 0L, new int[16], 0L);
    }
}
