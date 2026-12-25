package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Splash asset lookup reaches patterns compiled once on {@link ClsAssets}
 * instead of recompiling the same constant expressions for every options
 * line, image id, namespace check and path-segment check. The rulings are
 * unchanged: namespaces are ASCII letters, digits, {@code _}, {@code .} and
 * {@code -} after ASCII lower-casing, path segments split on {@code /} with
 * trailing empty segments kept, image ids split on the first {@code :} only,
 * and options lines split on any line break.
 */
class ClsAssetsCompiledPatternContractTest {

    private final List<String> seen = new ArrayList<>();

    private ClsAssets assets(Path game) throws IOException {
        return new ClsAssets(game, (namespace, path) -> {
            seen.add(namespace + ":" + path);
            return new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8));
        });
    }

    @Test
    void namespaceRulingsAreUnchanged() throws IOException {
        ClsAssets assets = assets(Files.createTempDirectory("cls-pattern-namespace"));
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals("ok", assets.text("minecraft", "x.png"));
            assertEquals("ok", assets.text("a_b.c-d9", "x.png"));
            assertEquals("ok", assets.text("MINECRAFT", "x.png"));
        }
        for (String namespace : List.of("", "mine craft", "min\u00e9craft",
                "mine/craft", "mine:craft", "mine+craft")) {
            assertThrows(IOException.class, () -> assets.text(namespace, "x.png"), namespace);
        }
        assertEquals(9, seen.size(), seen.toString());
    }

    @Test
    void pathSegmentRulingsAreUnchanged() {
        for (int repeat = 0; repeat < 3; repeat++) {
            assertTrue(ClsAssets.safe("textures/font/ascii.png"));
            assertTrue(ClsAssets.safe("a-b_c.d/e.png"));
            assertFalse(ClsAssets.safe(""));
            assertFalse(ClsAssets.safe("/a.png"));
            assertFalse(ClsAssets.safe("a.png/"));
            assertFalse(ClsAssets.safe("a//b.png"));
            assertFalse(ClsAssets.safe("a/./b.png"));
            assertFalse(ClsAssets.safe("a/../b.png"));
        }
    }

    @Test
    void optionsLinesAndImageIdsKeepTheirSplits() throws IOException {
        Path game = Files.createTempDirectory("cls-pattern-options");
        Path packAsset = game.resolve("resourcepacks/pack1/assets/minecraft/text.txt");
        Files.createDirectories(packAsset.getParent());
        Files.writeString(packAsset, "from pack", StandardCharsets.UTF_8);
        Files.writeString(game.resolve("options.txt"),
                "lang:en_US\r\nresourcePacks:[\"pack1\"]\rfoo:bar\n", StandardCharsets.UTF_8);
        ClsAssets assets = new ClsAssets(game, (namespace, path) -> null);
        assertEquals("from pack", assets.text("minecraft", "text.txt"));
        assertNull(assets.image("minecraft:missing.png"));
        assertNull(assets.image("missing.png"));
        assertThrows(IOException.class, () -> assets.image("a:b:c.png"));
    }
}
