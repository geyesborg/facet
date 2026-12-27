package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GL defines five {@code GL_TEXTURE_GEN_MODE} values; any other value is {@code GL_INVALID_ENUM}
 * and leaves the recorded mode unchanged. {@link NativeTexGen} is the record behind
 * {@code GlStateManager}'s texgen entry points, so a refused mode recorded here would drop a
 * coordinate out of the eye-linear path GL is still generating.
 */
class NativeTexGenModeContractTest {

    private static NativeTexGen eyeLinearST() {
        NativeTexGen texGen = new NativeTexGen();
        texGen.setMode(NativeTexGen.S, NativeTexGen.GL_EYE_LINEAR);
        texGen.setMode(NativeTexGen.T, NativeTexGen.GL_EYE_LINEAR);
        texGen.setEnabled(NativeTexGen.S, true);
        texGen.setEnabled(NativeTexGen.T, true);
        assertTrue(texGen.eyeLinearST());
        return texGen;
    }

    /** An undefined mode (a pname value, {@code 0}, {@code -1}) leaves the eye-linear mode in effect. */
    @Test
    void undefinedModeLeavesTheRecordedModeUnchanged() {
        NativeTexGen texGen = eyeLinearST();
        texGen.setMode(NativeTexGen.S, NativeTexGen.GL_EYE_PLANE);
        texGen.setMode(NativeTexGen.T, 0);
        texGen.setMode(NativeTexGen.R, -1);
        texGen.setEnabled(NativeTexGen.R, true);
        assertTrue(texGen.eyeLinearST());
    }

    /** Every defined mode still records: a non-eye-linear mode takes the coordinate off the eye-linear path. */
    @Test
    void definedModesStillRecord() {
        for (int mode : new int[] {NativeTexGen.GL_OBJECT_LINEAR, NativeTexGen.GL_SPHERE_MAP,
                NativeTexGen.GL_NORMAL_MAP, NativeTexGen.GL_REFLECTION_MAP}) {
            NativeTexGen texGen = eyeLinearST();
            texGen.setMode(NativeTexGen.S, mode);
            assertFalse(texGen.eyeLinearST(), "mode 0x" + Integer.toHexString(mode));
            // A refused write after a defined one does not restore eye-linear either.
            texGen.setMode(NativeTexGen.S, 0x2403);
            assertFalse(texGen.eyeLinearST(), "mode 0x" + Integer.toHexString(mode));
            texGen.setMode(NativeTexGen.S, NativeTexGen.GL_EYE_LINEAR);
            assertTrue(texGen.eyeLinearST(), "mode 0x" + Integer.toHexString(mode));
        }
    }
}
