package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * Perfnext4 census seat (2026-12-15): the resource store's texture-binding
 * ledger is read once per sampler per submitting draw
 * ({@code DirectGlDrawAssembler#samplerGuestNames}) and written on every
 * texture bind and excursion seed. As a {@code Long2ObjectOpenHashMap<Integer>}
 * every write boxed the texture id in a fresh {@code Integer}. The ledger now
 * stores primitive ints; the contract below pins the one semantic the swap
 * relies on - every production reader already collapsed "absent" and
 * "bound name 0" into "unbound" - plus the delete sweep over the primitive
 * entry set. The field-type assertion is structural by necessity, because the
 * contract it pins is an allocation-shape negative no execution can observe
 * directly.
 */
final class DirectGlBoundTexturesPrimitiveContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;

    @Test
    void boundTexturesFieldIsAPrimitiveLongToIntMap() throws Exception {
        Field f = DirectGlResourceStore.class.getDeclaredField("boundTextures");
        assertEquals(Long2IntOpenHashMap.class, f.getType());
    }

    @Test
    void bindReadAndAbsentSemanticsSurviveThePrimitiveSwap() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlResourceStore store = runtime.resourceStore;
        long key = DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D);

        assertFalse(store.boundTextures.containsKey(key), "absent before any bind");
        assertEquals(0, store.boundTextures.getOrDefault(key, 0),
                "absent reads as 0, the unbound name every reader already used");

        store.bindTexture(GL_TEXTURE_2D, 12345);
        assertEquals(12345, store.boundTextures.getOrDefault(key, 0));

        store.bindTexture(GL_TEXTURE_2D, 0);
        assertTrue(store.boundTextures.containsKey(key),
                "an explicit bind of name 0 stays present, distinct from absent for the cold diagnostic");
        assertEquals(0, store.boundTextures.getOrDefault(key, 0),
                "bound 0 reads as unbound on the hot path, exactly as the boxed null/0 collapse did");
    }

    @Test
    void deleteTexturesSweepsOnlyTheDeletedName() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlResourceStore store = runtime.resourceStore;
        store.bindTexture(GL_TEXTURE_2D, 777);
        store.activeTexture(0x84C1); // GL_TEXTURE1
        store.bindTexture(GL_TEXTURE_2D, 888);

        store.deleteTextures(777);

        assertFalse(store.boundTextures.containsKey(
                DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D)),
                "the deleted texture's binding slot is swept");
        assertEquals(888, store.boundTextures.getOrDefault(
                DirectGlStateTracker.textureKey(1, GL_TEXTURE_2D), 0),
                "other units' bindings survive the sweep");
    }
}
