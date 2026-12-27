package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Splash image ids are read from the bounds of their first
 * {@code :} instead of through a pattern split that allocated the
 * segment array on every uncached lookup. The rulings are the old
 * limit-2 split's: no colon means the {@code minecraft} namespace
 * and the whole id as path, a leading colon keeps its empty
 * namespace, a trailing colon keeps its empty path, and later
 * colons stay in the path (where the path check then refuses them).
 */
class ClsAssetsImageIdBoundsContractTest {

    @Test
    void namespaceAndPathKeepTheLimitTwoSplitRulings() {
        assertEquals("minecraft", ClsAssets.imageNamespace("missing.png"));
        assertEquals("missing.png", ClsAssets.imagePath("missing.png"));
        assertEquals("minecraft", ClsAssets.imageNamespace(""));
        assertEquals("", ClsAssets.imagePath(""));
        assertEquals("customloadingscreen",
                ClsAssets.imageNamespace("customloadingscreen:image/logo.png"));
        assertEquals("image/logo.png",
                ClsAssets.imagePath("customloadingscreen:image/logo.png"));
        assertEquals("", ClsAssets.imageNamespace(":logo.png"));
        assertEquals("logo.png", ClsAssets.imagePath(":logo.png"));
        assertEquals("minecraft", ClsAssets.imageNamespace("minecraft:"));
        assertEquals("", ClsAssets.imagePath("minecraft:"));
        assertEquals("", ClsAssets.imageNamespace(":"));
        assertEquals("", ClsAssets.imagePath(":"));
        assertEquals("a", ClsAssets.imageNamespace("a:b:c.png"));
        assertEquals("b:c.png", ClsAssets.imagePath("a:b:c.png"));
    }

    @Test
    void imageLookupStillResolvesTheSameNamespaceAndPath() throws IOException {
        List<String> seen = new ArrayList<>();
        ClsAssets assets = new ClsAssets(Files.createTempDirectory("cls-image-id"),
                (namespace, path) -> {
                    seen.add(namespace + ":" + path);
                    return null;
                });
        assertNull(assets.image("missing.png"));
        assertNull(assets.image("customloadingscreen:image/logo.png"));
        assertEquals(List.of("minecraft:missing.png",
                "customloadingscreen:image/logo.png"), seen);
        // A second colon stays in the path and is refused there,
        // and an empty namespace is refused as before.
        assertThrows(IOException.class, () -> assets.image("a:b:c.png"));
        assertThrows(IOException.class, () -> assets.image(":logo.png"));
    }
}
