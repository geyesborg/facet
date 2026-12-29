package org.soutalab.facet.glcompat.ffp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;

/**
 * The client-array lookup contract of {@link VAOManager}: {@code clientArrayField} and
 * {@code pnameToConventional} resolve a conventional pname/cap to its slot (and field)
 * or -1 when the name is not a conventional client array. The 35 field pnames sit in
 * three dense GL pname clusters, so {@code clientArrayField} indexes a small
 * {@code int[]} per cluster (texcoord rows tagged, their slot taken from the
 * client-active unit) instead of probing a texcoord map and then a conventional map;
 * the cap lookup keeps its single {@code get} against a -1 default. Both are only
 * exact because every stored value is >= 0 - including the plain 0 stored for the
 * position size field, the texcoord size field and the vertex-array cap. Those zero
 * rows are pinned here beside their neighbours, and the cluster census below pins
 * every filled and gap cell, so a future row cannot silently become
 * indistinguishable from absent or land outside its cluster.
 */
class VAOManagerClientArrayFieldContractTest {

    @Test
    void storedZeroRowsResolveInsteadOfReadingAsAbsent() {
        assertEquals(VAOManager.CONV_POSITION | VAOManager.FIELD_SIZE,
                VAOManager.clientArrayField(GL11.GL_VERTEX_ARRAY_SIZE, 0),
                "position size is slot 0 | field 0, a stored plain 0");
        assertEquals((VAOManager.CONV_TEX0 + 2) | VAOManager.FIELD_SIZE,
                VAOManager.clientArrayField(GL11.GL_TEXTURE_COORD_ARRAY_SIZE, 2),
                "texcoord size stores field 0 and takes its slot from the client-active unit");
        assertEquals(VAOManager.CONV_POSITION,
                VAOManager.pnameToConventional(GL11.GL_VERTEX_ARRAY, 0),
                "the vertex-array cap is slot 0, a stored plain 0");
    }

    @Test
    void everyConventionalFieldRowResolvesToItsSlotAndField() {
        assertEquals(VAOManager.CONV_POSITION | VAOManager.FIELD_POINTER,
                VAOManager.clientArrayField(GL11.GL_VERTEX_ARRAY_POINTER, 0));
        assertEquals(VAOManager.CONV_NORMAL | VAOManager.FIELD_TYPE,
                VAOManager.clientArrayField(GL11.GL_NORMAL_ARRAY_TYPE, 0));
        assertEquals(VAOManager.CONV_COLOR | VAOManager.FIELD_STRIDE,
                VAOManager.clientArrayField(GL11.GL_COLOR_ARRAY_STRIDE, 0));
        assertEquals(VAOManager.CONV_INDEX | VAOManager.FIELD_BINDING,
                VAOManager.clientArrayField(GL15.GL_INDEX_ARRAY_BUFFER_BINDING, 0));
        assertEquals(VAOManager.CONV_EDGE_FLAG | VAOManager.FIELD_POINTER,
                VAOManager.clientArrayField(GL11.GL_EDGE_FLAG_ARRAY_POINTER, 0));
        assertEquals(VAOManager.CONV_SECONDARY_COLOR | VAOManager.FIELD_SIZE,
                VAOManager.clientArrayField(GL14.GL_SECONDARY_COLOR_ARRAY_SIZE, 0));
        assertEquals(VAOManager.CONV_FOG_COORD | VAOManager.FIELD_TYPE,
                VAOManager.clientArrayField(GL14.GL_FOG_COORDINATE_ARRAY_TYPE, 0));
        assertEquals((VAOManager.CONV_TEX0 + 3) | VAOManager.FIELD_POINTER,
                VAOManager.clientArrayField(GL11.GL_TEXTURE_COORD_ARRAY_POINTER, 3),
                "texcoord rows resolve against the client-active unit, not a fixed slot");
        assertEquals((VAOManager.CONV_TEX0 + 1) | VAOManager.FIELD_BINDING,
                VAOManager.clientArrayField(GL15.GL_TEXTURE_COORD_ARRAY_BUFFER_BINDING, 1));
    }

    @Test
    void everyConventionalCapResolvesToItsSlot() {
        assertEquals(VAOManager.CONV_NORMAL,
                VAOManager.pnameToConventional(GL11.GL_NORMAL_ARRAY, 0));
        assertEquals(VAOManager.CONV_COLOR,
                VAOManager.pnameToConventional(GL11.GL_COLOR_ARRAY, 0));
        assertEquals(VAOManager.CONV_SECONDARY_COLOR,
                VAOManager.pnameToConventional(GL14.GL_SECONDARY_COLOR_ARRAY, 0));
        assertEquals(VAOManager.CONV_FOG_COORD,
                VAOManager.pnameToConventional(GL14.GL_FOG_COORDINATE_ARRAY, 0));
        assertEquals(VAOManager.CONV_INDEX,
                VAOManager.pnameToConventional(GL11.GL_INDEX_ARRAY, 0));
        assertEquals(VAOManager.CONV_EDGE_FLAG,
                VAOManager.pnameToConventional(GL11.GL_EDGE_FLAG_ARRAY, 0));
        assertEquals(VAOManager.CONV_TEX0 + 3,
                VAOManager.pnameToConventional(GL11.GL_TEXTURE_COORD_ARRAY, 3),
                "the texcoord cap takes its slot from the client-active unit");
    }

    @Test
    void nonConventionalNamesReadAsAbsent() {
        assertEquals(-1, VAOManager.clientArrayField(GL11.GL_VERTEX_ARRAY, 0),
                "a cap is not a query field");
        assertEquals(-1, VAOManager.clientArrayField(GL11.GL_TEXTURE_COORD_ARRAY, 0),
                "the texcoord cap is not a query field");
        assertEquals(-1, VAOManager.clientArrayField(GL14.GL_FOG_COORDINATE_ARRAY, 0),
                "a cap inside the 0x8454 cluster gap is not a query field");
        assertEquals(-1, VAOManager.clientArrayField(GL14.GL_SECONDARY_COLOR_ARRAY, 0),
                "the secondary-colour cap just past the 0x8454 cluster is not a query field");
        assertEquals(-1, VAOManager.clientArrayField(0x807D, 0),
                "a gap cell inside the 0x807A cluster reads as absent");
        assertEquals(-1, VAOManager.clientArrayField(0x8895, 0),
                "just below the buffer-binding cluster reads as absent");
        assertEquals(-1, VAOManager.clientArrayField(0x889E, 0),
                "just past the buffer-binding cluster reads as absent");
        assertEquals(-1, VAOManager.clientArrayField(GL11.GL_TEXTURE_2D, 0));
        assertEquals(-1, VAOManager.clientArrayField(0, 0));
        assertEquals(-1, VAOManager.clientArrayField(-1, 0));
        assertEquals(-1, VAOManager.pnameToConventional(GL11.GL_VERTEX_ARRAY_SIZE, 0),
                "a query field is not a cap");
        assertEquals(-1, VAOManager.pnameToConventional(GL11.GL_LIGHTING, 0));
        assertEquals(-1, VAOManager.pnameToConventional(0, 0));
        assertEquals(-1, VAOManager.pnameToConventional(-1, 0));
    }
    @Test
    void fieldRowsLiveInThreeDenseClustersWithTexcoordRowsTagged() throws Exception {
        // Census literals, not derived from the tables: 26/10/8 cells, of which
        // 20/7/8 hold a field row (35 total) and 5 rows carry the texcoord tag.
        final int[] cluster80 = table("CLIENT_ARRAY_FIELDS_80");
        final int[] cluster84 = table("CLIENT_ARRAY_FIELDS_84");
        final int[] cluster88 = table("CLIENT_ARRAY_FIELDS_88");
        assertEquals(26, cluster80.length);
        assertEquals(10, cluster84.length);
        assertEquals(8, cluster88.length);
        assertEquals(20, filled(cluster80), "filled cells in the 0x807A cluster");
        assertEquals(7, filled(cluster84), "filled cells in the 0x8454 cluster");
        assertEquals(8, filled(cluster88), "every buffer-binding cell is a field row");
        final int tag = 1 << 16;
        int tagged = 0;
        for (final int[] cluster : new int[][] {cluster80, cluster84, cluster88}) {
            for (final int value : cluster) {
                if (value >= tag) {
                    tagged++;
                    assertEquals(tag, value & tag, "texcoord rows store the tag plus a field");
                }
            }
        }
        assertEquals(5, tagged, "the five texcoord field rows are tagged");
        assertEquals(0, cluster80[GL11.GL_VERTEX_ARRAY_SIZE - 0x807A],
                "the position size row is a stored plain 0, not a gap");
        assertEquals(tag | VAOManager.FIELD_SIZE, cluster80[GL11.GL_TEXTURE_COORD_ARRAY_SIZE - 0x807A],
                "the texcoord size row is the tag plus field 0");
        assertThrows(NoSuchFieldException.class,
                () -> VAOManager.class.getDeclaredField("TEXCOORD_FIELDS"),
                "the texcoord probe map is gone; one cluster index answers the query");
    }

    private static int[] table(String name) throws Exception {
        final java.lang.reflect.Field field = VAOManager.class.getDeclaredField(name);
        field.setAccessible(true);
        return ((int[]) field.get(null)).clone();
    }

    private static int filled(int[] cluster) {
        int count = 0;
        for (final int value : cluster) {
            if (value != -1) count++;
        }
        return count;
    }
}
