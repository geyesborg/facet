package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A remap naming the page itself as its atlas can never resolve ({@code remapFor} never answers
 * for the atlas texture), so registering one must store nothing instead of evicting the page's
 * live registration.
 */
class FontAtlasRegistrySelfRemapContractTest {

    @BeforeEach
    void reset() {
        FontAtlasRegistry.invalidate();
    }

    @AfterEach
    void clear() {
        FontAtlasRegistry.invalidate();
    }

    private static FontAtlasRemap remap(int atlasTexture) {
        return new FontAtlasRemap(atlasTexture, 0.5f, 0.25f, 0.5f, 0.0f);
    }

    @Test
    void aSelfRemapDoesNotEvictTheLiveRegistration() {
        FontAtlasRegistry.setCurrentAtlas(5);
        FontAtlasRemap live = remap(5);
        FontAtlasRegistry.register(100, live);
        FontAtlasRegistry.register(100, remap(100));
        assertSame(live, FontAtlasRegistry.remapFor(100));
    }

    @Test
    void aSelfRemapAloneStoresNothing() {
        FontAtlasRegistry.setCurrentAtlas(100);
        FontAtlasRegistry.register(100, remap(100));
        assertNull(FontAtlasRegistry.remapFor(100));
        // Nothing was stored for a later gate move to resurrect either: the page can still be
        // registered properly once a real atlas is current.
        FontAtlasRegistry.setCurrentAtlas(5);
        assertNull(FontAtlasRegistry.remapFor(100));
        FontAtlasRemap live = remap(5);
        FontAtlasRegistry.register(100, live);
        assertSame(live, FontAtlasRegistry.remapFor(100));
    }
}
