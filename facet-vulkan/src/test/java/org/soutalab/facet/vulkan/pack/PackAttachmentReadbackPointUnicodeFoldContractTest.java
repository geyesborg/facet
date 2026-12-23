package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Case folding is ASCII-only: a long-s or dotless-i spelling of a
 * readback capture-point name misses, instead of binding that point
 * because {@code equalsIgnoreCase} folded U+017F to {@code s} and
 * U+0131 to {@code i}. Drives the production
 * {@code Point.fromPropertyName} the configuration parse reads through.
 */
class PackAttachmentReadbackPointUnicodeFoldContractTest {

    @Test
    void longSAndDotlessISpellingsMiss() {
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName("compo\u017fiteHead"));
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName("gbuffer\u017fTerrainExit"));
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName("deferredEx\u0131t"));
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName("COMPO\u017fITEHEAD"));
    }

    @Test
    void canonicalAsciiAnyCaseNamesAreUnchanged() {
        assertEquals(PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD,
                PackAttachmentReadbackProbe.Point.fromPropertyName("compositeHead"));
        assertEquals(PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD,
                PackAttachmentReadbackProbe.Point.fromPropertyName("COMPOSITEHEAD"));
        assertEquals(PackAttachmentReadbackProbe.Point.DEFERRED_EXIT,
                PackAttachmentReadbackProbe.Point.fromPropertyName("DeferredExit"));
        assertEquals(PackAttachmentReadbackProbe.Point.GBUFFERS_TERRAIN_EXIT,
                PackAttachmentReadbackProbe.Point.fromPropertyName("gbuffersTerrainExit"));
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName("anything"));
        assertNull(PackAttachmentReadbackProbe.Point.fromPropertyName(null));
    }
}
