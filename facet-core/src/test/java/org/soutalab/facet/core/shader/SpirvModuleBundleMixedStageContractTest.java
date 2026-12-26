package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A bundle is one program in one of two shapes: graphics (vertex and fragment,
 * geometry only when the pack defined one) or compute (the compute module alone,
 * graphics stages null). The canonical constructor used to accept both halves at
 * once, and each consumer then silently ignored the other half: the compute path
 * reads only {@code computeWords}, the graphics path only the graphics stages, so
 * a mixed bundle created one program while keying equality and diagnostics as
 * another. The mixed shape is refused where the bundle freezes; each pure shape,
 * including the four-argument graphics form with a null compute module, stays
 * legal.
 */
class SpirvModuleBundleMixedStageContractTest {

    private static int[] spirv(int... extra) {
        int[] words = new int[1 + extra.length];
        words[0] = SpirvModuleBundle.SPIRV_MAGIC;
        System.arraycopy(extra, 0, words, 1, extra.length);
        return words;
    }

    @Test
    void computeWithVertexStageIsRefusedNamingTheStage() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new SpirvModuleBundle(spirv(), null, null, spirv(1)));
        assertTrue(error.getMessage().contains("vertexWords"), error.getMessage());
    }

    @Test
    void computeWithFragmentStageIsRefusedNamingTheStage() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new SpirvModuleBundle(null, spirv(), null, spirv(1)));
        assertTrue(error.getMessage().contains("fragmentWords"), error.getMessage());
    }

    @Test
    void computeWithGeometryStageIsRefusedNamingTheStage() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new SpirvModuleBundle(null, null, spirv(), spirv(1)));
        assertTrue(error.getMessage().contains("geometryWords"), error.getMessage());
    }

    @Test
    void computeAloneStaysLegal() {
        SpirvModuleBundle bundle = SpirvModuleBundle.compute(spirv(7));
        assertTrue(bundle.hasCompute());
        assertArrayEquals(spirv(7), bundle.computeWords());
        assertNull(bundle.vertexWords());
        assertNull(bundle.fragmentWords());
        assertFalse(bundle.hasGeometry());
    }

    @Test
    void graphicsAloneStaysLegalInEveryForm() {
        SpirvModuleBundle pair = SpirvModuleBundle.of(spirv(1), spirv(2));
        assertFalse(pair.hasCompute());
        assertNull(pair.computeWords());

        SpirvModuleBundle withGeometry = new SpirvModuleBundle(spirv(), spirv(), spirv(3));
        assertTrue(withGeometry.hasGeometry());
        assertFalse(withGeometry.hasCompute());

        // The four-argument graphics form existing tests already build.
        SpirvModuleBundle fourArg = new SpirvModuleBundle(spirv(), spirv(), null, null);
        assertFalse(fourArg.hasCompute());
        assertFalse(fourArg.hasGeometry());
    }

    @Test
    void computeModuleStillRefusesBadMagic() {
        assertThrows(IllegalArgumentException.class,
                () -> SpirvModuleBundle.compute(new int[]{0x1234}));
        assertThrows(IllegalArgumentException.class,
                () -> SpirvModuleBundle.compute(new int[0]));
    }
}
