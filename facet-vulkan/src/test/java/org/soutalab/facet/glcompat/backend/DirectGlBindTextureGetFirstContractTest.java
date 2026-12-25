package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 114 under #1822: {@code DirectGlResourceStore.bindTexture} created
 * the adopted-name texture record through {@code textures.computeIfAbsent}.
 * The table is a fastutil {@code Int2ObjectOpenHashMap}, but fastutil 7.1.0
 * (the compile floor) has no primitive {@code computeIfAbsent}, so the call
 * bound to {@code Map}'s default method and boxed the texture id into an
 * {@code Integer} on every bind. The probe is now get-first with an explicit
 * put on absence. These cases pin the semantics that swap relies on: first
 * bind of an unknown name installs a record carrying the bind target, later
 * binds keep the same record and never overwrite a standing target, binding
 * name 0 installs nothing, and a generated texture's record is untouched.
 */
final class DirectGlBindTextureGetFirstContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_1D = 0x0DE0;

    @Test
    void firstBindOfUnknownNameInstallsRecordWithBindTarget() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        assertFalse(store.isTexture(424242));
        store.bindTexture(GL_TEXTURE_2D, 424242);
        assertTrue(store.isTexture(424242));
        assertEquals(GL_TEXTURE_2D, store.textures.get(424242).target);
    }

    @Test
    void laterBindsKeepSameRecordAndStandingTarget() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        store.bindTexture(GL_TEXTURE_2D, 777);
        DirectGlRecords.Texture first = store.textures.get(777);
        store.bindTexture(GL_TEXTURE_1D, 777);
        assertSame(first, store.textures.get(777),
                "a known name must not be re-created on rebind");
        assertEquals(GL_TEXTURE_2D, first.target,
                "a standing target is not overwritten by a later bind");
    }

    @Test
    void bindingNameZeroInstallsNothing() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        store.bindTexture(GL_TEXTURE_2D, 0);
        assertFalse(store.isTexture(0));
        assertTrue(store.textures.isEmpty());
    }

    @Test
    void generatedTextureRecordSurvivesBind() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int id = store.createTextures(GL_TEXTURE_1D);
        DirectGlRecords.Texture generated = store.textures.get(id);
        store.bindTexture(GL_TEXTURE_2D, id);
        assertSame(generated, store.textures.get(id));
        assertEquals(GL_TEXTURE_1D, generated.target);
    }
}
