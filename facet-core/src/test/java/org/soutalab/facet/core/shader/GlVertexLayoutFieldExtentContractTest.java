package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Readers size-check a source as {@code strideBytes * vertexCount} and then
 * read each field at its {@code offsetBytes} within every vertex, so a field
 * reaching past the stride reads the next vertex's bytes (and past the
 * checked end on the last vertex) instead of the field it names. The layout
 * must refuse that shape where it freezes, along with a field spec that names
 * no semantic/storage, a negative offset, or a component count no GL vertex
 * field carries. A repeated semantic stays legal: {@code field()} answers
 * the first match, which is how a multi-UV layout names only its first set.
 */
class GlVertexLayoutFieldExtentContractTest {

    private static GlVertexLayout.FieldSpec spec(
            GlVertexLayout.Field field, int offset, GlVertexLayout.Storage storage, int components) {
        return new GlVertexLayout.FieldSpec(field, offset, storage, components);
    }

    @Test
    void fieldExtendingPastTheStrideIsRefusedNamingTheField() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(1, 16, List.of(
                        spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                        spec(GlVertexLayout.Field.COLOR, 14, GlVertexLayout.Storage.UBYTE8, 4))));
        assertTrue(error.getMessage().contains("COLOR"), error.getMessage());
        assertTrue(error.getMessage().contains("16"), error.getMessage());
    }

    @Test
    void fieldStartingAtOrPastTheStrideIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(7, 12, List.of(
                        spec(GlVertexLayout.Field.POSITION, 12, GlVertexLayout.Storage.FLOAT32, 3))));
        assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(7, 12, List.of(
                        spec(GlVertexLayout.Field.POSITION, Integer.MAX_VALUE,
                                GlVertexLayout.Storage.FLOAT32, 3))));
    }

    @Test
    void malformedFieldSpecIsRefusedAtConstruction() {
        assertThrows(NullPointerException.class,
                () -> spec(null, 0, GlVertexLayout.Storage.FLOAT32, 3));
        assertThrows(NullPointerException.class,
                () -> spec(GlVertexLayout.Field.POSITION, 0, null, 3));
        assertThrows(IllegalArgumentException.class,
                () -> spec(GlVertexLayout.Field.POSITION, -4, GlVertexLayout.Storage.FLOAT32, 3));
        assertThrows(IllegalArgumentException.class,
                () -> spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 0));
        assertThrows(IllegalArgumentException.class,
                () -> spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 5));
    }

    @Test
    void nonPositiveStrideAndNegativeFormatIdAreRefused() {
        List<GlVertexLayout.FieldSpec> fields = List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3));
        assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(7, 0, fields));
        assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(7, -12, fields));
        assertThrows(IllegalArgumentException.class,
                () -> new GlVertexLayout.Layout(-1, 12, fields));
    }

    @Test
    void exactFitAndRepeatedSemanticStayLegal() {
        GlVertexLayout.Layout layout = new GlVertexLayout.Layout(13, 44, List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                spec(GlVertexLayout.Field.TEXCOORD, 12, GlVertexLayout.Storage.FLOAT32, 2),
                spec(GlVertexLayout.Field.TEXCOORD, 36, GlVertexLayout.Storage.FLOAT32, 2)));
        assertEquals(12, layout.field(GlVertexLayout.Field.TEXCOORD).offsetBytes());

        GlVertexLayout.Layout positionColor = new GlVertexLayout.Layout(1, 16, List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                spec(GlVertexLayout.Field.COLOR, 12, GlVertexLayout.Storage.UBYTE8, 4)));
        assertEquals(16, positionColor.strideBytes());
    }

    @Test
    void everyBuiltInLayoutFieldFitsItsStride() {
        for (int id = 1; id <= GlVertexLayout.MODEL_LIST; id++) {
            GlVertexLayout.Layout layout = GlVertexLayout.layout(id);
            if (layout == null) {
                continue;
            }
            assertTrue(layout.strideBytes() > 0, "layout " + id);
            for (GlVertexLayout.FieldSpec field : layout.fields()) {
                assertNotNull(field.field(), "layout " + id);
                int width = field.components() * switch (field.storage()) {
                    case FLOAT32 -> 4;
                    case SHORT16 -> 2;
                    case UBYTE8, SBYTE8 -> 1;
                };
                assertTrue(field.offsetBytes() >= 0, "layout " + id + " " + field.field());
                assertTrue(field.offsetBytes() + width <= layout.strideBytes(),
                        "layout " + id + " " + field.field() + " ends at "
                                + (field.offsetBytes() + width) + " past stride "
                                + layout.strideBytes());
            }
        }
    }
}
