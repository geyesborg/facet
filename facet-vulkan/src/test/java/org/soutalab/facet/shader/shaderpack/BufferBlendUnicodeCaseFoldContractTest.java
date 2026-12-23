package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Legacy buffer target names are ASCII tokens recognised in any ASCII
 * case, but the match used {@code String.equalsIgnoreCase}, which also
 * folds Unicode case: a long-s or dotless-i spelling of
 * {@code composite} resolved to that buffer instead of warn-and-drop
 * as an unknown target. ASCII spellings in any case still resolve.
 */
class BufferBlendUnicodeCaseFoldContractTest {

    @Test
    void unicodeFoldSpellingsOfCompositeAreUnknownTargets() {
        assertNull(BufferBlendDirective.parse("blend.composite.compo\u017fite", "off"),
                "long-s does not name the composite buffer");
        assertNull(BufferBlendDirective.parse("blend.composite.compos\u0131te", "off"),
                "dotless-i does not name the composite buffer");
        assertNull(BufferBlendDirective.parse("blend.composite.COMPO\u017fITE", "off"),
                "long-s in an otherwise uppercase spelling is still unknown");
    }

    @Test
    void asciiSpellingsInAnyCaseStillResolve() {
        BufferBlendDirective lower = BufferBlendDirective.parse("blend.composite.composite", "off");
        assertNotNull(lower);
        assertEquals(3, lower.index());

        BufferBlendDirective upper = BufferBlendDirective.parse("BLEND.composite.COMPOSITE", "OFF");
        assertNotNull(upper);
        assertEquals(3, upper.index());

        BufferBlendDirective mixed = BufferBlendDirective.parse("blend.gbuffers_water.GcOlOr", "off");
        assertNotNull(mixed);
        assertEquals(0, mixed.index());
    }

    @Test
    void neighbouringTargetsAreUnchanged() {
        BufferBlendDirective colortex = BufferBlendDirective.parse("blend.composite.COLORTEX15", "off");
        assertNotNull(colortex);
        assertEquals(15, colortex.index());

        assertNull(BufferBlendDirective.parse("blend.composite.unknown", "off"), "unknown target");
        assertNull(BufferBlendDirective.parse("blend.composite.COLORTEX16", "off"),
                "index at the limit");
        assertNull(BufferBlendDirective.parse("blend.composite.COLORTEX01", "off"),
                "aliases colortex1");
    }
}
