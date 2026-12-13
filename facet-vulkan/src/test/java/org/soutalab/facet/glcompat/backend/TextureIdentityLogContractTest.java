package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for the #1608 class-identity instrument's classification: identity is
 * the concrete class name alone. These cases execute the production classifier
 * (a device-free pure extraction) and judge by return value. The regression being
 * pinned is the q-1651..q-1657 misidentification, where a 512x512 static
 * {@code SimpleTexture} (JourneyMap's grid.png) was filed as a {@code RegionTexture}
 * because its upload shape matched - so lookalike classes and shape-adjacent
 * names must all classify negative, and only the exact class classifies positive.
 */
final class TextureIdentityLogContractTest {

    @Test
    void onlyTheExactRegionTextureClassIsARegionTexture() {
        assertTrue(TextureIdentityLog.isRegionTextureClass(
                "journeymap.client.texture.RegionTexture"));
        // The tex167 seat: a SimpleTexture is never a region texture, whatever it uploaded.
        assertFalse(TextureIdentityLog.isRegionTextureClass(
                "net.minecraft.client.renderer.texture.SimpleTexture"));
        assertFalse(TextureIdentityLog.isRegionTextureClass(
                "net.minecraft.client.renderer.texture.DynamicTexture"));
        // Same-package neighbours and name lookalikes do not leak in.
        assertFalse(TextureIdentityLog.isRegionTextureClass(
                "journeymap.client.texture.RegionTextureFake"));
        assertFalse(TextureIdentityLog.isRegionTextureClass(
                "journeymap.client.render.map.RegionTile"));
        assertFalse(TextureIdentityLog.isRegionTextureClass(null));
        assertFalse(TextureIdentityLog.isRegionTextureClass(""));
    }

    @Test
    void journeyMapScopeCoversThePackageAndNothingElse() {
        assertTrue(TextureIdentityLog.isJourneyMapClass(
                "journeymap.client.texture.RegionTexture"));
        assertTrue(TextureIdentityLog.isJourneyMapClass(
                "journeymap.client.render.map.RegionTile"));
        assertFalse(TextureIdentityLog.isJourneyMapClass(
                "net.minecraft.client.renderer.texture.SimpleTexture"));
        assertFalse(TextureIdentityLog.isJourneyMapClass(null));
    }

    @Test
    void unarmedUploadAttributionIsANoOp() {
        // The test JVM does not arm facet.debug.texIdentity, so the stack-resolving
        // upload hook must stay a no-op rather than attributing this very stack.
        assertFalse(TextureIdentityLog.noteUploadIfRegionCaller(
                "glTexImage2D", 167, 0, 0, 512, 512));
    }
}
