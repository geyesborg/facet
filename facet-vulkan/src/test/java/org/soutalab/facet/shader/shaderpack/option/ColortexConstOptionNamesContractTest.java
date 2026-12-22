package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The directive layer reads {@code colortex<i>Format}/{@code Clear}
 * (PackRenderTargetDirectives), {@code colortex<i>MipmapEnabled}
 * (ProgramDirectives), and the legacy {@code gcolor}/{@code gdepth}/...
 * spellings of each, but none of those names was a configurable const
 * option name: a pack declaring one was rejected as unrecognized and it
 * could never take effect from the options screen, the same shape as the
 * shadowcolor names fixed earlier.
 */
class ColortexConstOptionNamesContractTest {

    @Test
    void colortexAndLegacyConstNamesAreConfigurableOptions() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const int colortex0Format = RGBA16F; // [RGBA RGBA16F RGBA32F]",
                "const int colortex15Format = RGBA32F; // [RGBA RGBA32F]",
                "const bool colortex0Clear = false;",
                "const bool colortex7MipmapEnabled = true;",
                "const int gcolorFormat = RGBA16F; // [RGBA RGBA16F]",
                "const bool gdepthClear = false;",
                "const bool gaux4MipmapEnabled = true;"));

        assertEquals(3, source.getStringOptions().size(), source.getDiagnostics().toString());
        assertEquals(4, source.getBooleanOptions().size(), source.getDiagnostics().toString());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }

    @Test
    void outOfRangeAndUnknownNamesStayRejected() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool colortex16Clear = false;",
                "const bool notARealDirective = true;"));

        assertEquals(0, source.getBooleanOptions().size());
        assertEquals(2, source.getDiagnostics().size());
    }
}
