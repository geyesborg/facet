package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.GLStateManager;
import org.soutalab.celtium.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.celtium.glcompat.capture.GlFn;
import org.soutalab.celtium.glcompat.ffp.FragmentKey;

/**
 * The texture-enable seam contract (glprobe residual hunt 2026-11-30, item (b),
 * second layer): one ledger for a texture unit's enabled state, read by both skins.
 * <p>
 * The bind half of the seam was fixed with census C-3 (binds forward to the
 * converter unconditionally). The enable half stayed split: a raw
 * {@code glEnable}/{@code glDisable(GL_TEXTURE_2D)} landed only in the capture
 * side's native record, while the converter's fixed-function key
 * ({@link FragmentKey#packFromState}) reads the GLSM unit state - enabled and
 * bound, per Mesa. A fixed-function caller that bound and enabled a texture
 * through raw calls therefore still keyed as untextured, the fragment generator
 * emitted its sampler-less variant, and the quad drew as flat vertex colour:
 * the glprobe checker family rendering solid white.
 * <p>
 * These tests drive the capture entry the way a raw caller does and read the
 * state the key actually consumes: the GLSM unit stack directly, and the packed
 * key itself (unit 0's enabled bit rides in the global long at
 * {@code GLOBAL_BITS}; units above 0 pack their own long with the enabled bit
 * at position 0).
 */
class TextureEnableForwardingContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GLOBAL_BITS = 14;

    @BeforeEach
    void connectProductionSinkAndEntry() throws Exception {
        DirectGlExecutor.EXECUTOR.setSink(new DirectGlExecutorTest.FakeSink());
        installEntry();
        normalizeUnits();
    }

    @AfterEach
    void disconnect() throws Exception {
        normalizeUnits();
        uninstallEntry();
        DirectGlExecutor.EXECUTOR.setSink(null);
    }

    /** Every unit disabled and unbound, unit 0 active, on both ledgers. */
    private static void normalizeUnits() throws Exception {
        for (int unit = 0; unit < 4; unit++) {
            GLStateManager.setTexture2DEnabled(unit, false);
        }
        for (int unit = 0; unit < 4; unit++) {
            call("glActiveTexture", GL_TEXTURE0 + unit);
            call("glBindTexture", GL_TEXTURE_2D, 0);
            call("glDisable", GL_TEXTURE_2D);
        }
        call("glActiveTexture", GL_TEXTURE0);
    }

    @Test
    void rawEnableReachesTheUnitStateTheKeyReads() throws Exception {
        call("glBindTexture", GL_TEXTURE_2D, 7654330);
        assertFalse(unitEnabled(0), "the unit starts disabled");
        assertEquals(0L, packedUnitEnabledBit(0),
                "bound but not enabled keys as untextured - the pre-fix state, permanently");

        call("glEnable", GL_TEXTURE_2D);
        assertTrue(unitEnabled(0),
                "a raw glEnable(GL_TEXTURE_2D) lands in the GLSM unit state, not only the native record");
        assertEquals(1L, packedUnitEnabledBit(0),
                "the fixed-function key now counts the unit as textured");

        call("glDisable", GL_TEXTURE_2D);
        assertFalse(unitEnabled(0), "a raw glDisable(GL_TEXTURE_2D) clears the GLSM unit state");
        assertEquals(0L, packedUnitEnabledBit(0), "and the key drops the unit again");
    }

    @Test
    void rawEnableFollowsTheActiveUnit() throws Exception {
        call("glActiveTexture", GL_TEXTURE0 + 2);
        call("glEnable", GL_TEXTURE_2D);
        assertTrue(unitEnabled(2), "the enable lands on the active unit");
        assertFalse(unitEnabled(0), "not on unit 0");

        call("glActiveTexture", GL_TEXTURE0);
        call("glEnable", GL_TEXTURE_2D);
        assertTrue(unitEnabled(0), "switching the active unit moves the enable's target");
        assertTrue(unitEnabled(2), "unit 2 keeps its own state");

        call("glDisable", GL_TEXTURE_2D);
        assertFalse(unitEnabled(0), "the disable lands on the now-active unit 0");
        assertTrue(unitEnabled(2), "unit 2 is untouched by unit 0's disable");
    }

    @Test
    void nativeAndConverterRecordsAgree() throws Exception {
        call("glEnable", GL_TEXTURE_2D);
        assertTrue(DirectGlCaptureEntry.sharedEnabled(GL_TEXTURE_2D),
                "the native record answers enabled");
        assertTrue(unitEnabled(0), "and the converter's unit state agrees");

        call("glDisable", GL_TEXTURE_2D);
        assertFalse(DirectGlCaptureEntry.sharedEnabled(GL_TEXTURE_2D),
                "the native record answers disabled");
        assertFalse(unitEnabled(0), "and the converter's unit state agrees");
    }

    // ------------------------------------------------------------ state reads

    private static boolean unitEnabled(int unit) {
        return GLStateManager.getTextures().getTextureUnitStates(unit).isEnabled();
    }

    private static long packedUnitEnabledBit(int unit) {
        long[] out = new long[4];
        FragmentKey.packFromState(out);
        return unit == 0 ? (out[0] >>> GLOBAL_BITS) & 1L : out[unit] & 1L;
    }

    // ------------------------------------------------------- entry driving
    // Same reflection harness as SeamTextureBindContractTest: the capture entry is a
    // singleton the transformer installs, and dispatchArgs is its private seam.

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static long call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        Object result = dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
        return (Long) result;
    }
}
