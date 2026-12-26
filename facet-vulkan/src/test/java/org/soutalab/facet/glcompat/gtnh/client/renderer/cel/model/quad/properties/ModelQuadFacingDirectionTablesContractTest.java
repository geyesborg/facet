package org.soutalab.facet.glcompat.gtnh.client.renderer.cel.model.quad.properties;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ModelQuadFacing#DIRECTIONS} and
 * {@link ModelQuadFacing#HORIZONTAL_DIRECTIONS} are built with plain
 * loops at class load instead of stream pipelines. The contract is the
 * same frozen tables the streams produced: every direction in
 * declaration order (UNASSIGNED excluded), the horizontal table without
 * the Y pair, and no way for a holder to rewrite either table.
 * {@code ModelQuadUtil.findNormalFace} walks DIRECTIONS in order, so
 * order is part of the contract, not an implementation detail.
 */
class ModelQuadFacingDirectionTablesContractTest {

    @Test
    void directionsAreEveryDirectionInDeclarationOrder() {
        List<ModelQuadFacing> expected = new ArrayList<>();
        for (ModelQuadFacing facing : ModelQuadFacing.values()) {
            if (facing.isDirection()) {
                expected.add(facing);
            }
        }
        assertEquals(expected, ModelQuadFacing.DIRECTIONS);
        assertEquals(List.of(
                ModelQuadFacing.POS_X, ModelQuadFacing.POS_Y, ModelQuadFacing.POS_Z,
                ModelQuadFacing.NEG_X, ModelQuadFacing.NEG_Y, ModelQuadFacing.NEG_Z),
                ModelQuadFacing.DIRECTIONS);
    }

    @Test
    void horizontalDirectionsDropOnlyTheYPair() {
        List<ModelQuadFacing> expected = new ArrayList<>();
        for (ModelQuadFacing facing : ModelQuadFacing.DIRECTIONS) {
            if (facing.getAxis() != ModelQuadFacing.Axis.Y) {
                expected.add(facing);
            }
        }
        assertEquals(expected, ModelQuadFacing.HORIZONTAL_DIRECTIONS);
        assertEquals(List.of(
                ModelQuadFacing.POS_X, ModelQuadFacing.POS_Z,
                ModelQuadFacing.NEG_X, ModelQuadFacing.NEG_Z),
                ModelQuadFacing.HORIZONTAL_DIRECTIONS);
        for (ModelQuadFacing facing : ModelQuadFacing.HORIZONTAL_DIRECTIONS) {
            assertTrue(facing.isDirection(), facing.name());
        }
    }

    @Test
    void bothTablesStayFrozen() {
        assertThrows(UnsupportedOperationException.class,
                () -> ModelQuadFacing.DIRECTIONS.add(ModelQuadFacing.UNASSIGNED));
        assertThrows(UnsupportedOperationException.class,
                () -> ModelQuadFacing.DIRECTIONS.set(0, ModelQuadFacing.UNASSIGNED));
        assertThrows(UnsupportedOperationException.class,
                () -> ModelQuadFacing.HORIZONTAL_DIRECTIONS.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> ModelQuadFacing.HORIZONTAL_DIRECTIONS.clear());
    }

    @Test
    void tablesAgreeWithValuesAndDerivedConstants() {
        assertEquals(ModelQuadFacing.VALUES.size() - 1,
                ModelQuadFacing.DIRECTIONS.size());
        assertEquals(ModelQuadFacing.DIRECTIONS.size() - 2,
                ModelQuadFacing.HORIZONTAL_DIRECTIONS.size());
        assertEquals(7, ModelQuadFacing.COUNT);
        assertEquals((1 << 7) - 1, ModelQuadFacing.ALL);
        // Every direction appears exactly once, at its declaration slot.
        for (int i = 0; i < ModelQuadFacing.DIRECTIONS.size(); i++) {
            assertEquals(ModelQuadFacing.VALUES.get(i),
                    ModelQuadFacing.DIRECTIONS.get(i));
        }
    }
}
