package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Only the canonical {@code colortex<N>} spelling names a buffer in a
 * compute program's {@code const bool colortex<N>MipmapEnabled}
 * directive: a leading-zero spelling ({@code colortex01MipmapEnabled})
 * names no buffer instead of aliasing colortex1 and enabling its mip
 * chain, mirroring the blend/flip directive seats. Drives the
 * production {@code FacetPackCompiler.mipmappedBufferIndex} seat.
 */
class MipmapDirectiveLeadingZeroContractTest {

    @Test
    void leadingZeroSpellingNamesNoBuffer() {
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex01MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex00MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex015MipmapEnabled"));
    }

    @Test
    void canonicalSpellingStillNamesItsBuffer() {
        assertEquals(0, FacetPackCompiler.mipmappedBufferIndex("colortex0MipmapEnabled"));
        assertEquals(1, FacetPackCompiler.mipmappedBufferIndex("colortex1MipmapEnabled"));
        assertEquals(15, FacetPackCompiler.mipmappedBufferIndex("colortex15MipmapEnabled"));
    }

    @Test
    void legacyAndUnknownNamesUnchanged() {
        assertEquals(4, FacetPackCompiler.mipmappedBufferIndex("gaux1MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortex16MipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("colortexMipmapEnabled"));
        assertNull(FacetPackCompiler.mipmappedBufferIndex("somethingElse"));
    }
}
