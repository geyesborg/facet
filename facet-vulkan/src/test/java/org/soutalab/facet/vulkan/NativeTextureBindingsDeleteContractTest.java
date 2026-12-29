package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A texture deletion must settle every reference the native binding ledger holds to
 * the name: the per-unit 2D slots, the other-target slots, and the manager route's
 * last-bound name. The last-bound name is the fallback the upload, parameter and
 * copy paths file under when no per-unit binding answers, and it survived deletion:
 * a manager bind of one texture followed by a raw rebind of the unit left the
 * last-bound name naming the first texture with no slot holding it, so deleting it
 * early-returned and later fallback filing still named the dead (recycled) name.
 * An other-target-only binding likewise survived {@code delete} itself and relied
 * on every caller pairing it with {@code forgetBoundTexture}.
 */
class NativeTextureBindingsDeleteContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_CUBE_MAP = 0x8513;

    private static NativeTextureBindings ledger(int[] flushes) {
        NativeRasterState raster = new NativeRasterState();
        raster.beforeChange(() -> flushes[0]++);
        return new NativeTextureBindings(raster);
    }

    @Test
    void deletingTheLastBoundNameClearsTheFallbackEvenWhenNoSlotHoldsIt() {
        int[] flushes = {0};
        NativeTextureBindings bindings = ledger(flushes);

        // Manager route binds 41 (slot and last-bound name), then a raw bind moves
        // the slot to 42 without moving the last-bound name.
        bindings.noteBoundTexture(GL_TEXTURE_2D, 41);
        bindings.bindTexture(GL_TEXTURE_2D, 42);
        assertEquals(42, bindings.texture2d(0));
        assertEquals(41, bindings.lastBoundTexture());
        int flushesBeforeDelete = flushes[0];

        bindings.delete(41);

        assertEquals(-1, bindings.lastBoundTexture(),
                "the fallback must not keep naming a deleted texture");
        assertEquals(42, bindings.texture2d(0), "the live slot is untouched");
        assertEquals(flushesBeforeDelete, flushes[0],
                "no binding slot moved, so no boundary flush is owed");
    }

    @Test
    void deletingABoundTextureClearsEverySlotAndTheFallback() {
        int[] flushes = {0};
        NativeTextureBindings bindings = ledger(flushes);

        bindings.activeUnit(3);
        bindings.noteBoundTexture(GL_TEXTURE_2D, 51);
        bindings.activeUnit(0);
        bindings.bindTexture(GL_TEXTURE_CUBE_MAP, 51);
        bindings.bindTexture(GL_TEXTURE_2D, 52);
        int flushesBeforeDelete = flushes[0];

        bindings.delete(51);

        assertEquals(0, bindings.texture2d(3), "the 2D slot on its unit is cleared");
        assertEquals(-1, bindings.boundTexture(GL_TEXTURE_CUBE_MAP),
                "the other-target slot is cleared by delete itself");
        assertEquals(-1, bindings.lastBoundTexture());
        assertEquals(52, bindings.texture2d(0), "another texture's slot is untouched");
        assertEquals(flushesBeforeDelete + 1, flushes[0],
                "removing binding slots flushes the prior boundary once");

        // The paired forget call existing routes make finds nothing left.
        bindings.forgetBoundTexture(51);
        assertEquals(-1, bindings.boundTexture(GL_TEXTURE_CUBE_MAP));
    }

    @Test
    void deletingAnUnreferencedOrDefaultNameMovesNothing() {
        int[] flushes = {0};
        NativeTextureBindings bindings = ledger(flushes);

        bindings.noteBoundTexture(GL_TEXTURE_2D, 61);
        int flushesBeforeDelete = flushes[0];

        bindings.delete(62);
        bindings.delete(0);
        bindings.delete(-1);

        assertEquals(61, bindings.texture2d(0));
        assertEquals(61, bindings.lastBoundTexture());
        assertEquals(flushesBeforeDelete, flushes[0]);
    }
}
