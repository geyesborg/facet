package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The indexed {@link VertexKey} readers answer only for the seats the key
 * packs: lights {@code [0, FFP_LIGHT_COUNT)} and units {@code [0, MAX_UNITS)}.
 * An index outside its field must read as the absent seat it is, not as the
 * neighbouring field's bit (light 2 aliased directional light 0, unit 4
 * aliased hasVertexColor), matching {@code hasUnitVertexTexCoord}'s existing
 * out-of-range answer.
 */
class VertexKeyIndexedReaderContractTest {

    // Bit layout, mirroring VertexKey's field order.
    private static final long LIGHTING = 1L;
    private static final long LIGHT_0 = 1L << 1;
    private static final long LIGHT_1 = 1L << 2;
    private static final long DIRECTIONAL_0 = 1L << 3;
    private static final long COLOR_MATERIAL = 1L << 5;
    private static final long RESCALE_NORMALS = 1L << 11;
    private static final long UNIT_TEX_0 = 1L << 12;
    private static final long UNIT_TEX_3 = 1L << 15;
    private static final long HAS_VERTEX_COLOR = 1L << 16;
    private static final long LINE_QUADS = 1L << 36;
    private static final long UNIT_TEXMAT_0 = 1L << 37;
    private static final long UNIT_TEXMAT_3 = 1L << 40;
    private static final long UNIT23_UV_FROM_UNIT0 = 1L << 41;

    @Test
    void inRangeSeatsReadTheirOwnBits() {
        VertexKey key = VertexKey.fromPacked(LIGHT_0 | DIRECTIONAL_0 | UNIT_TEX_3 | UNIT_TEXMAT_0);
        assertTrue(key.lightEnabled(0));
        assertFalse(key.lightEnabled(1));
        assertTrue(key.lightDirectional(0));
        assertFalse(key.lightDirectional(1));
        assertFalse(key.unitTexCoordEnabled(0));
        assertTrue(key.unitTexCoordEnabled(3));
        assertTrue(key.unitTexMatEnabled(0));
        assertFalse(key.unitTexMatEnabled(3));
        assertTrue(VertexKey.fromPacked(LIGHT_1).lightEnabled(1));
        assertTrue(VertexKey.fromPacked(UNIT_TEX_0).unitTexCoordEnabled(0));
        assertTrue(VertexKey.fromPacked(UNIT_TEXMAT_3).unitTexMatEnabled(3));
    }

    @Test
    void aLightOutsideThePackedFieldDoesNotAliasItsNeighbours() {
        assertFalse(VertexKey.fromPacked(LIGHTING).lightEnabled(-1));
        assertFalse(VertexKey.fromPacked(DIRECTIONAL_0).lightEnabled(VertexKey.FFP_LIGHT_COUNT));
        assertFalse(VertexKey.fromPacked(COLOR_MATERIAL).lightDirectional(VertexKey.FFP_LIGHT_COUNT));
        assertFalse(VertexKey.fromPacked(LIGHT_1).lightDirectional(-1));
        VertexKey all = VertexKey.fromPacked(~0L);
        assertFalse(all.lightEnabled(-1));
        assertFalse(all.lightEnabled(VertexKey.FFP_LIGHT_COUNT));
        assertFalse(all.lightDirectional(-1));
        assertFalse(all.lightDirectional(VertexKey.FFP_LIGHT_COUNT));
    }

    @Test
    void aUnitOutsideThePackedFieldDoesNotAliasItsNeighbours() {
        assertFalse(VertexKey.fromPacked(RESCALE_NORMALS).unitTexCoordEnabled(-1));
        assertFalse(VertexKey.fromPacked(HAS_VERTEX_COLOR).unitTexCoordEnabled(VertexKey.MAX_UNITS));
        assertFalse(VertexKey.fromPacked(LINE_QUADS).unitTexMatEnabled(-1));
        assertFalse(VertexKey.fromPacked(UNIT23_UV_FROM_UNIT0).unitTexMatEnabled(VertexKey.MAX_UNITS));
        VertexKey all = VertexKey.fromPacked(~0L);
        assertFalse(all.unitTexCoordEnabled(-1));
        assertFalse(all.unitTexCoordEnabled(VertexKey.MAX_UNITS));
        assertFalse(all.unitTexMatEnabled(-1));
        assertFalse(all.unitTexMatEnabled(VertexKey.MAX_UNITS));
    }
}
