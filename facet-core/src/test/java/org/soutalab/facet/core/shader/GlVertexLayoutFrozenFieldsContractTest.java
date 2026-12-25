package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link GlVertexLayout.Layout} is a public record and
 * {@link GlVertexLayout#layout(int)} hands out the shared built-in table,
 * so the field list must be frozen at construction: a retained caller
 * list would let one producer move a layout every later repack reads,
 * and {@code fields()} would hand that live list to every holder. The
 * built-in producers already pass {@code List.of}; the freeze is the
 * record's contract, not producer discipline.
 */
class GlVertexLayoutFrozenFieldsContractTest {

    private static GlVertexLayout.FieldSpec spec(
            GlVertexLayout.Field field, int offset, GlVertexLayout.Storage storage, int components) {
        return new GlVertexLayout.FieldSpec(field, offset, storage, components);
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheLayout() {
        List<GlVertexLayout.FieldSpec> fields = new ArrayList<>(List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                spec(GlVertexLayout.Field.COLOR, 12, GlVertexLayout.Storage.UBYTE8, 4)));
        GlVertexLayout.Layout layout = new GlVertexLayout.Layout(1, 16, fields);

        fields.set(0, spec(GlVertexLayout.Field.NORMAL, 0, GlVertexLayout.Storage.SBYTE8, 3));
        fields.add(spec(GlVertexLayout.Field.TEXCOORD, 16, GlVertexLayout.Storage.FLOAT32, 2));
        fields.remove(1);

        assertEquals(2, layout.fields().size());
        assertEquals(GlVertexLayout.Field.POSITION, layout.fields().get(0).field());
        assertEquals(GlVertexLayout.Field.COLOR, layout.fields().get(1).field());
        assertEquals(12, layout.field(GlVertexLayout.Field.COLOR).offsetBytes());
        assertNull(layout.field(GlVertexLayout.Field.TEXCOORD));
    }

    @Test
    void accessorHandsOutAnUnmodifiableTableInStorageOrder() {
        GlVertexLayout.Layout layout = new GlVertexLayout.Layout(3, 28, new ArrayList<>(List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                spec(GlVertexLayout.Field.TEXCOORD, 12, GlVertexLayout.Storage.FLOAT32, 2),
                spec(GlVertexLayout.Field.LIGHTMAP, 20, GlVertexLayout.Storage.SHORT16, 2),
                spec(GlVertexLayout.Field.NORMAL, 24, GlVertexLayout.Storage.SBYTE8, 3))));

        assertEquals(List.of(
                GlVertexLayout.Field.POSITION,
                GlVertexLayout.Field.TEXCOORD,
                GlVertexLayout.Field.LIGHTMAP,
                GlVertexLayout.Field.NORMAL),
                layout.fields().stream().map(GlVertexLayout.FieldSpec::field).toList());
        assertThrows(UnsupportedOperationException.class, () -> layout.fields().add(
                spec(GlVertexLayout.Field.COLOR, 0, GlVertexLayout.Storage.UBYTE8, 4)));
        assertThrows(UnsupportedOperationException.class, () -> layout.fields().remove(0));
        assertThrows(UnsupportedOperationException.class, () -> layout.fields().clear());
    }

    @Test
    void fieldAnswersFirstMatchAndNullWhenAbsent() {
        GlVertexLayout.Layout layout = new GlVertexLayout.Layout(13, 44, List.of(
                spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3),
                spec(GlVertexLayout.Field.TEXCOORD, 12, GlVertexLayout.Storage.FLOAT32, 2),
                spec(GlVertexLayout.Field.TEXCOORD, 20, GlVertexLayout.Storage.FLOAT32, 2)));

        assertEquals(12, layout.field(GlVertexLayout.Field.TEXCOORD).offsetBytes());
        assertNull(layout.field(GlVertexLayout.Field.COLOR));
        assertNull(layout.field(GlVertexLayout.Field.NORMAL));
    }

    @Test
    void builtInTableAnswersExactlyAsBefore() {
        GlVertexLayout.Layout positionColor = GlVertexLayout.layout(1);
        assertEquals(1, positionColor.formatId());
        assertEquals(16, positionColor.strideBytes());
        assertEquals(2, positionColor.fields().size());
        assertEquals(0, positionColor.field(GlVertexLayout.Field.POSITION).offsetBytes());
        assertEquals(12, positionColor.field(GlVertexLayout.Field.COLOR).offsetBytes());
        assertThrows(UnsupportedOperationException.class, () -> positionColor.fields().clear());

        GlVertexLayout.Layout modelList = GlVertexLayout.layout(GlVertexLayout.MODEL_LIST);
        assertEquals(28, modelList.strideBytes());
        assertEquals(24, modelList.field(GlVertexLayout.Field.NORMAL).offsetBytes());

        assertNull(GlVertexLayout.layout(0));
        assertNull(GlVertexLayout.layout(-1));
        assertNull(GlVertexLayout.layout(15));
    }

    @Test
    void nullTableAndNullFieldRefuseAtConstruction() {
        assertThrows(NullPointerException.class,
                () -> new GlVertexLayout.Layout(1, 16, null));
        List<GlVertexLayout.FieldSpec> withNull = new ArrayList<>();
        withNull.add(spec(GlVertexLayout.Field.POSITION, 0, GlVertexLayout.Storage.FLOAT32, 3));
        withNull.add(null);
        assertThrows(NullPointerException.class,
                () -> new GlVertexLayout.Layout(1, 16, withNull));
    }
}
