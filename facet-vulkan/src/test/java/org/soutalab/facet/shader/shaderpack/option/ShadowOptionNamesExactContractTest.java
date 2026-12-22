package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The configurable shadow const-option names must be exactly the names the
 * directive layer reads. The generated list walked the shadowcolor bound
 * (8) for the depth names too, so {@code shadowtex2Mipmap},
 * {@code shadowHardwareFiltering2} and {@code shadow2MinMagNearest} were
 * accepted as options although only depth samplers 0 and 1 exist and no
 * consumer ever reads them; and it omitted the
 * {@code shadowcolor<i>}/{@code shadowColor<i>} Clear and Format names the
 * directive layer does read, so those declarations were rejected as
 * unrecognized and could never be configured.
 */
class ShadowOptionNamesExactContractTest {

    @Test
    void depthOptionNamesStopAtTheSecondSampler() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool shadowtex2Mipmap = true;",
                "const bool shadowtex7Nearest = true;",
                "const bool shadowHardwareFiltering2 = true;",
                "const bool shadow2MinMagNearest = true;"));

        assertEquals(0, source.getBooleanOptions().size(),
                "depth samplers above 1 do not exist, so their option names denote nothing");
        assertEquals(4, source.getDiagnostics().size(), source.getDiagnostics().toString());
    }

    @Test
    void shadowcolorClearAndFormatAreConfigurableOptions() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool shadowcolor0Clear = false;",
                "const bool shadowColor7Clear = false;",
                "const int shadowcolor0Format = RGBA16F; // [RGBA RGBA16F RGBA32F]",
                "const int shadowColor1Format = RGBA32F; // [RGBA RGBA16F RGBA32F]"));

        assertEquals(2, source.getBooleanOptions().size());
        assertEquals(2, source.getStringOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }

    @Test
    void existingShadowOptionNamesAreUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool shadowtex1Mipmap = true;",
                "const bool shadowHardwareFiltering1 = false;",
                "const bool shadow1MinMagNearest = true;",
                "const bool shadowcolor7Mipmap = true;",
                "const bool shadowColor7Nearest = true;"));

        assertEquals(5, source.getBooleanOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }
}
