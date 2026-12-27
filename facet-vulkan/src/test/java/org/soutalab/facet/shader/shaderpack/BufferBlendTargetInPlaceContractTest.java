package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The per-buffer blend target is resolved where it sits in the key:
 * legacy names match in any ASCII case, {@code colortex0} through
 * {@code colortex15} resolve only spelled canonically (no sign,
 * leading zero or Unicode digit aliasing another buffer), and every
 * other target warn-and-drops exactly as the substringed form did.
 */
class BufferBlendTargetInPlaceContractTest {

    private static Integer index(String target) {
        BufferBlendDirective directive =
                BufferBlendDirective.parse("blend.composite." + target, "off");
        return directive == null ? null : directive.index();
    }

    @Test
    void legacyTargetsResolveInAnyAsciiCase() {
        String[] legacy = {"gcolor", "gdepth", "gnormal", "composite",
                "gaux1", "gaux2", "gaux3", "gaux4"};
        for (int i = 0; i < legacy.length; i++) {
            assertEquals(i, index(legacy[i]), legacy[i]);
            assertEquals(i, index(legacy[i].toUpperCase(java.util.Locale.ROOT)), legacy[i]);
        }
        assertEquals(0, index("GColor"));
        // ASCII case only: a long-s spelling is not composite.
        assertNull(index("compoſite"));
        assertNull(index("gcolor0"));
        assertNull(index("gcol"));
    }

    @Test
    void canonicalColortexTargetsResolve() {
        for (int i = 0; i < 16; i++) {
            assertEquals(i, index("colortex" + i), "colortex" + i);
            assertEquals(i, index("COLORTEX" + i), "COLORTEX" + i);
        }
        assertEquals(7, index("ColorTex7"));
    }

    @Test
    void nonCanonicalColortexTargetsDrop() {
        for (String target : new String[] {
                "colortex", "colortex16", "colortex99", "colortex01", "colortex00",
                "colortex+1", "colortex-0", "colortex-1", "colortex 1", "colortex1 ",
                "colortex١", "colortex1a", "colortex999999999999999999"}) {
            assertNull(index(target), target);
        }
    }

    @Test
    void unknownAndEmptyTargetsDrop() {
        for (String target : new String[] {"", "shadowcolor0", "depthtex0", "colortexx0", "nope"}) {
            assertNull(index(target), target);
        }
        BufferBlendDirective directive =
                BufferBlendDirective.parse("blend.myProgram.colortex3", "off");
        assertNotNull(directive);
        assertEquals("myProgram", directive.program());
        assertEquals(3, directive.index());
    }
}
