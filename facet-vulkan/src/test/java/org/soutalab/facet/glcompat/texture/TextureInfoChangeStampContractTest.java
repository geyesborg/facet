package org.soutalab.facet.glcompat.texture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code TextureInfo.changeStamp} is documented to count every content or
 * sampler change so a holder of a copy can tell it is stale.
 * {@code setMinFilter}/{@code setMagFilter} bumped it, but the other
 * sampler setters reached from {@code GLSMTextures.updateTexParameteriCache}
 * / {@code updateTexParameterfCache} (wrap S/T, base/max level, min/max
 * LOD, LOD bias, max anisotropy) and the generate-mipmap / atlas-gutter
 * setters moved their field without moving the stamp, so a copy taken
 * before a wrap or anisotropy change still compared current.
 * {@code setTarget} stays unstamped: it is bind-time identity, rewritten
 * on every bind, and storage-changing uploads already bump through
 * {@code bumpUploadGeneration()}.
 */
class TextureInfoChangeStampContractTest {

    @Test
    @DisplayName("every sampler setter moves the change stamp")
    void samplerSettersMoveStamp() {
        TextureInfo info = new TextureInfo(7);
        int stamp = info.getChangeStamp();

        info.setWrapS(33071);
        assertEquals(++stamp, info.getChangeStamp(), "wrap S is a sampler change");
        info.setWrapT(33071);
        assertEquals(++stamp, info.getChangeStamp(), "wrap T is a sampler change");
        info.setBaseLevel(1);
        assertEquals(++stamp, info.getChangeStamp(), "base level is a sampler change");
        info.setMaxLevel(4);
        assertEquals(++stamp, info.getChangeStamp(), "max level is a sampler change");
        info.setMinLod(-2);
        assertEquals(++stamp, info.getChangeStamp(), "min LOD is a sampler change");
        info.setMaxLod(3);
        assertEquals(++stamp, info.getChangeStamp(), "max LOD is a sampler change");
        info.setLodBias(0.5f);
        assertEquals(++stamp, info.getChangeStamp(), "LOD bias is a sampler change");
        info.setMaxAnisotropy(8.0f);
        assertEquals(++stamp, info.getChangeStamp(), "anisotropy is a sampler change");
        info.setGenerateMipmap(true);
        assertEquals(++stamp, info.getChangeStamp(), "generate-mipmap is a sampler change");
        info.setAtlasGutter(2);
        assertEquals(++stamp, info.getChangeStamp(), "atlas gutter changes how the copy samples");
    }

    @Test
    @DisplayName("the stored values still read back as written")
    void valuesReadBack() {
        TextureInfo info = new TextureInfo(7);
        info.setWrapS(33071);
        info.setWrapT(10497);
        info.setBaseLevel(1);
        info.setMaxLevel(4);
        info.setMinLod(-2);
        info.setMaxLod(3);
        info.setLodBias(0.5f);
        info.setMaxAnisotropy(8.0f);
        info.setGenerateMipmap(true);
        info.setAtlasGutter(2);

        assertEquals(33071, info.getWrapS());
        assertEquals(10497, info.getWrapT());
        assertEquals(1, info.getBaseLevel());
        assertEquals(4, info.getMaxLevel());
        assertEquals(-2, info.getMinLod());
        assertEquals(3, info.getMaxLod());
        assertEquals(0.5f, info.getLodBias());
        assertEquals(8.0f, info.getMaxAnisotropy());
        assertTrue(info.isGenerateMipmap());
        assertEquals(2, info.getAtlasGutter());
    }

    @Test
    @DisplayName("filter setters keep bumping and bind-time target stays unstamped")
    void filtersBumpTargetDoesNot() {
        TextureInfo info = new TextureInfo(7);
        int stamp = info.getChangeStamp();

        info.setMinFilter(9729);
        assertEquals(++stamp, info.getChangeStamp());
        info.setMagFilter(9728);
        assertEquals(++stamp, info.getChangeStamp());

        info.setTarget(3553);
        assertEquals(stamp, info.getChangeStamp(),
                "target is rewritten on every bind and must not churn the stamp");
        assertEquals(3553, info.getTarget());
    }
}
