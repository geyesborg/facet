package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Every shadow const name the directive layer reads must be a configurable
 * option name. The generated list covered the Mipmap/Nearest/MinMagNearest
 * families for all eight shadowcolor buffers but omitted the
 * {@code shadowcolor<i>}/{@code shadowColor<i>} Clear and Format names the
 * directive layer also reads, so those declarations were rejected as
 * unrecognized and could never be configured.
 */
class ShadowOptionNamesExactContractTest {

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
                "const bool shadowColor7Nearest = true;",
                "const bool shadowtex6Mipmap = true;"));

        assertEquals(6, source.getBooleanOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }
}
