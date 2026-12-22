package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Every const name the directive layer reads must also be a configurable
 * option name, or {@link OptionAnnotatedSource} rejects the declaration as
 * unrecognized and it can never take effect from the options screen (the
 * BH8-4 shape). The HalfLife spellings beside Halflife, {@code shadowMapFov}
 * and the shadow planes beside {@code shadowDistance}, and the singular
 * {@code shadowcolor}/{@code shadowColor} mipmap/nearest aliases beside
 * {@code shadowtexMipmap}/{@code shadowtexNearest} were missing.
 */
class OptionConstDirectiveNamesContractTest {

    @Test
    void directiveLayerConstNamesAreConfigurableOptions() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const float wetnessHalfLife = 600.0; // [300.0 600.0 1200.0]",
                "const float drynessHalfLife = 200.0; // [100.0 200.0]",
                "const float eyeBrightnessHalfLife = 10.0; // [5.0 10.0]",
                "const float centerDepthHalfLife = 1.0; // [0.5 1.0]",
                "const float shadowMapFov = 90.0; // [70.0 90.0]",
                "const float shadowNearPlane = 0.05; // [0.05 0.1]",
                "const float shadowFarPlane = 256.0; // [128.0 256.0]",
                "const bool shadowcolorMipmap = true;",
                "const bool shadowColorMipmap = false;",
                "const bool shadowcolorNearest = true;",
                "const bool shadowColorNearest = false;",
                "const bool shadowcolor0MinMagNearest = true;",
                "const bool shadowcolor7MinMagNearest = false;"));

        assertEquals(7, source.getStringOptions().size());
        assertEquals(6, source.getBooleanOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }

    @Test
    void previouslyListedNamesAreUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const float wetnessHalflife = 600.0; // [300.0 600.0]",
                "const bool shadowtexMipmap = true;",
                "const bool shadowcolor2Mipmap = true;"));

        assertEquals(1, source.getStringOptions().size());
        assertEquals(2, source.getBooleanOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }
}
