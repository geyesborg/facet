package org.soutalab.facet.core.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The polygon-mode field (bits 8..9) names exactly three modes - fill, line,
 * point - and the builder refuses anything else, but the record constructor
 * used to accept the fourth encoding (3). Every reader switch defaults that
 * value to fill, so such a key rendered as fill while hashing and comparing
 * as a distinct state: a duplicate pipeline-cache entry for the fill state,
 * and a state register that disagreed with the raster state it described.
 * The constructor now refuses it beside the spare-bit guard.
 */
class RenderStateKeyPolygonModeContractTest {

    @Test
    void theFourthPolygonEncodingIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new RenderStateKey(3 << 8),
                "polygon mode 3 has no name and no reader: it must not construct");
    }

    @Test
    void theFourthPolygonEncodingIsRefusedBesideOtherFields() {
        int loaded = RenderStateKey.DEFAULT.value() | (3 << 8) | (15 << 14);
        assertThrows(IllegalArgumentException.class, () -> new RenderStateKey(loaded),
                "a fully loaded key carrying polygon mode 3 is refused the same way");
    }

    @Test
    void theThreeNamedModesStillConstructDirectly() {
        assertEquals(RenderStateKey.POLYGON_FILL, new RenderStateKey(0).polygonMode());
        assertEquals(RenderStateKey.POLYGON_LINE, new RenderStateKey(1 << 8).polygonMode());
        assertEquals(RenderStateKey.POLYGON_POINT, new RenderStateKey(2 << 8).polygonMode());
        assertEquals(RenderStateKey.POLYGON_POINT,
                new RenderStateKey(0x3FEFF).polygonMode(),
                "the fully loaded documented key (every field at maximum) still constructs");
    }

    @Test
    void builderAndDirectConstructionAgreeOnTheField() {
        for (int mode = RenderStateKey.POLYGON_FILL; mode <= RenderStateKey.POLYGON_POINT; mode++) {
            assertEquals(mode, RenderStateKey.builder().polygonMode(mode).build().polygonMode());
        }
        assertThrows(IllegalArgumentException.class,
                () -> RenderStateKey.builder().polygonMode(3),
                "the builder already refused mode 3; the constructor now matches it");
    }
}
