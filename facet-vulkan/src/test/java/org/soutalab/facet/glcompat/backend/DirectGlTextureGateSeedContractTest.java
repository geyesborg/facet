package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.ffp.FragmentKey;
import org.soutalab.facet.glcompat.stacks.TextureBindingStack;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * The variant-gate half of the excursion texture seed (q-0980: a recorded
 * display list - Flan's Colt - still replayed as a white silhouette after the
 * q-0957 seed repaired the sampler-resolution store).
 * <p>
 * Two stores decide whether an excursion draw is textured. The resolution
 * store ({@code boundTextures}) answers which texture a sampler reads, and
 * {@code syncFromRegister} has seeded it from the dual-route ledger all
 * along. The variant gate is the other store: {@link FragmentKey#packFromState}
 * reads the GLSM texture-unit state - per unit, enabled and bound - and only
 * a unit that stands there earns a sampler in the generated program. That
 * store's only writers were the GLSM-face raw calls and recorded-command
 * replay, so a game whose binds and enables travel the manager route alone
 * reached the excursion with the gate shut: the program was built without a
 * sampler, resolution never ran, and the draw came out textureless white.
 * These pins hold the entrance bridge to seeding the gate's store from the
 * household: the bound names from the dual-route ledger, the enables from
 * the household's own per-unit flags (the read Lane 2's draws use - the
 * ledger's active slot is republished at entry from unit 0's flag and
 * cannot answer for another unit).
 */
class DirectGlTextureGateSeedContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GLOBAL_BITS = 14;
    private static final int UNITS = 4; // FragmentKey.MAX_UNITS

    private final boolean[] savedGlsmEnabled = new boolean[UNITS];
    private final int[] savedGlsmBinding = new int[UNITS];
    private final int[] savedGlsmTarget = new int[UNITS];
    private final int[] savedLedgerTexture = new int[UNITS];
    private final boolean[] savedLedgerEnabled = new boolean[UNITS];
    private final boolean[] savedTableEnabled = new boolean[UNITS];
    private int savedLedgerActive;
    private int savedTableActive;

    @BeforeEach
    void saveAndNormalize() {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        RenderStateTable table = RenderStateTable.current();
        savedLedgerActive = ledger.activeUnit();
        savedTableActive = table.activeTextureUnit();
        for (int unit = 0; unit < UNITS; unit++) {
            savedGlsmEnabled[unit] = glsmEnabled(unit);
            savedGlsmBinding[unit] = glsmBinding(unit).getBinding();
            savedGlsmTarget[unit] = glsmBinding(unit).getTarget();
            savedLedgerTexture[unit] = ledger.texture2d(unit);
            savedLedgerEnabled[unit] = ledger.enabled2d(unit);
            savedTableEnabled[unit] = table.texture2dEnabled(unit);
        }
        // Every store starts empty: GLSM units disabled and unbound, the
        // ledger holding no name, the household's flags all off.
        for (int unit = 0; unit < UNITS; unit++) {
            setGlsmUnit(unit, false, 0);
            setLedgerUnit(unit, 0, false);
            setTableEnabled(unit, false);
        }
        ledger.activeUnit(0);
    }

    @AfterEach
    void restore() {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        for (int unit = 0; unit < UNITS; unit++) {
            setGlsmUnit(unit, savedGlsmEnabled[unit], savedGlsmBinding[unit], savedGlsmTarget[unit]);
            setLedgerUnit(unit, savedLedgerTexture[unit], savedLedgerEnabled[unit]);
            setTableEnabled(unit, savedTableEnabled[unit]);
        }
        ledger.activeUnit(savedLedgerActive);
        RenderStateTable.current().setActiveTextureUnit(savedTableActive);
    }

    @Test
    void bridgeSeedsTheGateStoreFromTheHousehold() {
        // The game's truth, manager route only: texture 116 bound on unit 0
        // in the dual-route ledger and texturing enabled in the household's
        // table - neither written anywhere near the GLSM unit state.
        setLedgerUnit(0, 116, false);
        setTableEnabled(0, true);
        assertFalse(glsmEnabled(0), "the gate's store starts shut");
        assertEquals(0L, packedUnitEnabledBit(0),
                "bound in the ledger but absent from the gate keys as untextured");

        runBridge();

        assertTrue(glsmEnabled(0),
                "the bridge carries the household's enable into the GLSM unit state");
        assertEquals(116, glsmBinding(0).getBinding(),
                "and the ledger's bound name into the GLSM unit binding");
        assertEquals(1L, packedUnitEnabledBit(0),
                "the fixed-function key now counts unit 0 as textured, so the"
                        + " generated program carries its sampler");
    }

    @Test
    void bridgeDoesNotInventAUnitTheLedgerLeavesUnbound() {
        // Enabled in the household but with nothing bound in the ledger: per
        // Mesa an enabled unit with no complete texture counts as disabled,
        // and the bridge must not invent a binding the ledger does not hold.
        setLedgerUnit(0, 0, false);
        setTableEnabled(0, true);

        runBridge();

        assertEquals(0, glsmBinding(0).getBinding(),
                "the bridge files no name the ledger does not hold");
        assertEquals(0L, packedUnitEnabledBit(0),
                "an enabled-but-unbound unit still keys as untextured");
    }

    // ------------------------------------------------------------- the bridge

    private static void runBridge() {
        NativeTextureBindings.current().activeUnit(0);
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        try (LightStateRegister register = new LightStateRegister()) {
            executor.syncFromRegister(register);
        }
    }

    // ------------------------------------------------------------ state access

    private static boolean glsmEnabled(int unit) {
        return GLStateManager.getTextures().getTextureUnitStates(unit).isEnabled();
    }

    private static TextureBindingStack glsmBinding(int unit) {
        return GLStateManager.getTextures().getTextureUnitBindings(unit);
    }

    private static void setGlsmUnit(int unit, boolean enabled, int binding) {
        setGlsmUnit(unit, enabled, binding, GL_TEXTURE_2D);
    }

    private static void setGlsmUnit(int unit, boolean enabled, int binding, int target) {
        GLStateManager.getTextures().getTextureUnitStates(unit).setEnabled(enabled);
        TextureBindingStack stack = glsmBinding(unit);
        if (stack.getBinding() != binding || stack.getTarget() != target) {
            stack.beforeModify();
            stack.setBinding(binding, target);
        }
    }

    private static void setLedgerUnit(int unit, int texture, boolean enabled) {
        NativeTextureBindings ledger = NativeTextureBindings.current();
        ledger.activeUnit(unit);
        ledger.bindTexture2d(texture);
        ledger.enabled2d(enabled);
    }

    private static void setTableEnabled(int unit, boolean enabled) {
        RenderStateTable table = RenderStateTable.current();
        table.setActiveTextureUnit(unit);
        table.setTexture2dEnabled(enabled);
        table.setActiveTextureUnit(0);
    }

    private static long packedUnitEnabledBit(int unit) {
        long[] out = new long[UNITS];
        FragmentKey.packFromState(out);
        return unit == 0 ? (out[0] >>> GLOBAL_BITS) & 1L : out[unit] & 1L;
    }
}
