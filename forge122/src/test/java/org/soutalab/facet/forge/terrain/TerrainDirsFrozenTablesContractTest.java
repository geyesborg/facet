package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The six direction tables behind {@link TerrainDirs} are shared by the mesher, the
 * snapshot and the scanner, so they must not be reachable as mutable arrays: one stray
 * write would move every reader at once. The accessors are the only read path and must
 * return the canonical EnumFacing-order values, refusing out-of-range directions
 * exactly as array indexing did.
 */
final class TerrainDirsFrozenTablesContractTest {

    @Test
    void accessorsReturnTheCanonicalTables() {
        int[] dx = {0, 0, 0, 0, -1, 1};
        int[] dy = {-1, 1, 0, 0, 0, 0};
        int[] dz = {0, 0, -1, 1, 0, 0};
        int[] axis = {1, 1, 2, 2, 0, 0};
        boolean[] negative = {true, false, true, false, true, false};
        int[] shade = {128, 255, 204, 204, 153, 153};
        for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
            assertEquals(dx[dir], TerrainDirs.dx(dir), "dx " + dir);
            assertEquals(dy[dir], TerrainDirs.dy(dir), "dy " + dir);
            assertEquals(dz[dir], TerrainDirs.dz(dir), "dz " + dir);
            assertEquals(axis[dir], TerrainDirs.axis(dir), "axis " + dir);
            assertEquals(negative[dir], TerrainDirs.negative(dir), "negative " + dir);
            assertEquals(shade[dir], TerrainDirs.shade(dir), "shade " + dir);
            // The offset is a unit step along the direction's own axis, signed by
            // negative(), so the tables cannot disagree with each other.
            int[] offset = {TerrainDirs.dx(dir), TerrainDirs.dy(dir), TerrainDirs.dz(dir)};
            for (int a = 0; a < 3; a++) {
                int expected = a == TerrainDirs.axis(dir) ? (TerrainDirs.negative(dir) ? -1 : 1) : 0;
                assertEquals(expected, offset[a], "offset dir " + dir + " axis " + a);
            }
            assertEquals(dir ^ 1, TerrainDirs.opposite(dir), "opposite " + dir);
            assertFalse(TerrainDirs.negative(TerrainDirs.opposite(dir)) == TerrainDirs.negative(dir),
                    "opposite flips sign " + dir);
        }
    }

    @Test
    void tablesAreNotReachableAsMutableArrays() {
        for (Field field : TerrainDirs.class.getDeclaredFields()) {
            if (field.getType().isArray()) {
                assertTrue(Modifier.isPrivate(field.getModifiers()),
                        field.getName() + " must stay private");
                assertTrue(Modifier.isFinal(field.getModifiers()),
                        field.getName() + " must stay final");
            }
        }
        for (Field field : TerrainDirs.class.getFields()) {
            assertFalse(field.getType().isArray(),
                    "public field " + field.getName() + " hands out a mutable table");
        }
    }

    @Test
    void outOfRangeDirectionsRefuseAsArrayIndexingDid() {
        for (int dir : new int[]{-1, TerrainDirs.COUNT}) {
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.dx(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.dy(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.dz(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.axis(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.negative(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.shade(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.uAxis(dir));
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> TerrainDirs.vAxis(dir));
        }
    }
}
