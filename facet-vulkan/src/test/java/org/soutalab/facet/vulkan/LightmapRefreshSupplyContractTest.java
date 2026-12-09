package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for q-facet-v040-0891 (the pack-off all-black terrain): the light map
 * mirror was established from an all-zero owner array and then frozen - the per-frame
 * refresh only re-registered it ({@code facet$establishAtlasImage}'s announcement-skip arm
 * answers from bookkeeping), and the announcement path's pixel hash is committed when an
 * upload is accepted, so no later supply could displace the zeros. These pins keep the
 * refresh seat supplying the owner's current pixels through the unconditional door, and
 * keep that door invalidating the upload cache before it delegates. The mechanism lives
 * inside device-bound methods, so - like {@link TextureUploadWiringContractTest} - these
 * pins are by source shape. The behavioural proof is the remeasure leg: with the fix, the
 * FACET_LIGHTMAP_CENSUS seats stay as measured (ownerSupply nonzero=0 at establishment,
 * announce/ownerCurrent nonzero=256/256) while the vanilla blackFraction leaves 0.813.
 */
class LightmapRefreshSupplyContractTest {

    private static final String READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String TEXTURE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static String window(String text, String anchor, int length) {
        int start = text.indexOf(anchor);
        assertTrue(start >= 0, "anchor is present: " + anchor);
        return text.substring(start, Math.min(text.length(), start + length));
    }

    @Test
    void theRefreshReSuppliesContentAfterReRegistering() throws IOException {
        String body = window(read(READ_SIDE), "private void refreshLightmapMirror()", 6000);
        int establish = body.indexOf("facet$establishAtlasImage(lightmapId, funnel.lightmapTexture");
        int resupply = body.indexOf("funnel.facet$refreshLightmapContent();");
        assertTrue(establish >= 0, "the refresh still re-registers the mirror");
        assertTrue(resupply > establish,
                "the refresh re-supplies the owner's current pixels after the re-register");
    }

    @Test
    void theRefreshSupplyReadsTheOwnerArrayAndGoesThroughTheUnconditionalDoor() throws IOException {
        String body = window(read(RECORDER), "boolean facet$refreshLightmapContent()", 1600);
        assertTrue(body.contains("LightmapIdSource.lightmapPixels()"),
                "the supply reads the owner's current array at the refresh seat");
        assertTrue(body.contains("facet$uploadLightmapOwnerPixels(this.lightmapTexture, ownerPixels, ownerSide, true)"),
                "the supply is the unconditional form, not the hash-skippable establishment form");
        String supply = window(read(RECORDER), "private boolean facet$uploadLightmapOwnerPixels(", 1800);
        assertTrue(supply.contains("image.uploadFromImageUnconditional(side, side, facet$argbToRgba(pixels))"),
                "the unconditional form uploads through the cache-invalidating door");
    }

    @Test
    void theUnconditionalDoorInvalidatesTheUploadCacheBeforeDelegating() throws IOException {
        String body = window(read(TEXTURE), "public boolean uploadFromImageUnconditional(", 600);
        int invalidate = body.indexOf("invalidateUploadCache();");
        int delegate = body.indexOf("return uploadFromImage(pixelWidth, pixelHeight, rgba);");
        assertTrue(invalidate >= 0 && delegate > invalidate,
                "the cache invalidation precedes the delegated upload, so the hash skip cannot answer");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
