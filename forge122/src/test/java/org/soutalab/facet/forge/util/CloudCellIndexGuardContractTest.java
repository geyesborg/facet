package org.soutalab.facet.forge.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The wrapped-index table's input guards. {@code axisIndices} promises
 * element {@code k} is {@code floorMod(offset + from + k, period)} — an index
 * into a mask row or column — so a period that is not a possible mask
 * dimension must be refused at the call: a negative period makes
 * {@code floorMod} answer negative indices that later index the mask, and a
 * negative count is a {@code NegativeArraySizeException} naming no parameter.
 * The offset sum must also wrap as written instead of overflowing the int
 * first. {@code textureOffsetCorrection} likewise divides by both texture
 * sizes, so a non-positive size is refused rather than dividing by zero or
 * correcting for a texture that cannot exist. The one production caller
 * passes loaded mask dimensions and Forge's texture size, all positive, and
 * world-bounded offsets, so no live path changes.
 */
class CloudCellIndexGuardContractTest {

    @Test
    void aNonPositivePeriodIsRefusedInsteadOfWrappingNegative() {
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.axisIndices(0, -1, 4, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.axisIndices(0, -1, 4, -256));
    }

    @Test
    void aNegativeCountIsRefusedByName() {
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.axisIndices(0, -1, -1, 256));
        assertArrayEquals(new int[0], CloudCellIndex.axisIndices(0, -1, 0, 256));
    }

    @Test
    void offsetsNearTheIntEndsWrapAsWritten() {
        // Period 96, not a power of two: with 256 the int overflow is
        // congruent modulo the period and the wrap would look right anyway.
        int[] nearMax = CloudCellIndex.axisIndices(Integer.MAX_VALUE - 1, 0, 4, 96);
        for (int k = 0; k < nearMax.length; k++) {
            assertEquals(Math.floorMod((long) Integer.MAX_VALUE - 1 + k, 96L), nearMax[k]);
        }
        int[] nearMin = CloudCellIndex.axisIndices(Integer.MIN_VALUE, -2, 4, 96);
        for (int k = 0; k < nearMin.length; k++) {
            assertEquals(Math.floorMod((long) Integer.MIN_VALUE - 2 + k, 96L), nearMin[k]);
        }
    }

    @Test
    void nonPositiveTextureSizesAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.textureOffsetCorrection(3, 0, 256));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.textureOffsetCorrection(3, 256, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.textureOffsetCorrection(3, -256, 256));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.textureOffsetCorrection(3, 256, -256));
    }
}
