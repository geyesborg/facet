package org.soutalab.facet.glcompat.gtnh.client.renderer.cel.model.quad.properties;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ModelQuadFacing}'s four public tables are frozen lists in
 * declaration order, not bare arrays a holder could rewrite: COUNT/ALL
 * derive from VALUES, and {@code ModelQuadUtil.findNormalFace} walks
 * DIRECTIONS in order with a strict greater-than, so the first closest
 * facing wins a tie. Members and order are pinned on the tables
 * themselves and through the derived constants.
 */
class ModelQuadFacingFrozenTablesContractTest {

    @SuppressWarnings("unchecked")
    private static <T> List<T> table(String name) throws Exception {
        Field field = ModelQuadFacing.class.getField(name);
        Object value = field.get(null);
        assertInstanceOf(List.class, value,
                name + " must be a frozen list, not a writable array");
        return (List<T>) value;
    }

    @Test
    void tablesAreFrozenInDeclarationOrder() throws Exception {
        List<ModelQuadFacing> values = table("VALUES");
        List<ModelQuadFacing> directions = table("DIRECTIONS");
        List<ModelQuadFacing> horizontal = table("HORIZONTAL_DIRECTIONS");
        List<ModelQuadFacing.Axis> axes = table("AXES");

        assertEquals(List.of(
                ModelQuadFacing.POS_X, ModelQuadFacing.POS_Y, ModelQuadFacing.POS_Z,
                ModelQuadFacing.NEG_X, ModelQuadFacing.NEG_Y, ModelQuadFacing.NEG_Z,
                ModelQuadFacing.UNASSIGNED), values);
        // Every direction, UNASSIGNED excluded, declaration order kept.
        assertEquals(List.of(
                ModelQuadFacing.POS_X, ModelQuadFacing.POS_Y, ModelQuadFacing.POS_Z,
                ModelQuadFacing.NEG_X, ModelQuadFacing.NEG_Y, ModelQuadFacing.NEG_Z),
                directions);
        // The Y pair drops out of the horizontal table, order kept.
        assertEquals(List.of(
                ModelQuadFacing.POS_X, ModelQuadFacing.POS_Z,
                ModelQuadFacing.NEG_X, ModelQuadFacing.NEG_Z), horizontal);
        assertEquals(List.of(
                ModelQuadFacing.Axis.X, ModelQuadFacing.Axis.Y, ModelQuadFacing.Axis.Z),
                axes);

        assertThrows(UnsupportedOperationException.class,
                () -> values.set(0, ModelQuadFacing.UNASSIGNED));
        assertThrows(UnsupportedOperationException.class,
                () -> directions.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> horizontal.add(ModelQuadFacing.POS_Y));
        assertThrows(UnsupportedOperationException.class, () -> axes.clear());
    }

    @Test
    void derivedConstantsAndFacingRulingUnchanged() {
        assertEquals(7, ModelQuadFacing.COUNT);
        assertEquals(0, ModelQuadFacing.NONE);
        assertEquals((1 << 7) - 1, ModelQuadFacing.ALL);
        for (ModelQuadFacing facing : ModelQuadFacing.VALUES) {
            assertEquals(facing != ModelQuadFacing.UNASSIGNED, facing.isDirection(),
                    facing.name());
            assertEquals(facing, facing.getOpposite().getOpposite(), facing.name());
        }
        assertEquals(ModelQuadFacing.UNASSIGNED,
                ModelQuadFacing.UNASSIGNED.getOpposite());
        assertEquals(ModelQuadFacing.POS_X,
                ModelQuadFacing.Axis.X.getFacing(true));
        assertEquals(ModelQuadFacing.NEG_Y,
                ModelQuadFacing.Axis.Y.getFacing(false));
        assertEquals(ModelQuadFacing.POS_Z,
                ModelQuadFacing.Axis.Z.getFacing(true));
        for (ModelQuadFacing facing : ModelQuadFacing.HORIZONTAL_DIRECTIONS) {
            assertTrue(facing.getAxis() != ModelQuadFacing.Axis.Y, facing.name());
        }
    }
}
