package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Splash asset lookup scans the options text by line bounds for the
 * first {@code resourcePacks:} line instead of splitting the whole
 * file into a line array with a copy per line. The rulings are the
 * old ones: every {@code \R} line-break spelling ends a line (CRLF
 * as one break), only a line starting with the literal key matches,
 * the first matching line wins even when its value does not parse,
 * and no matching line means no packs.
 */
class ClsAssetsOptionsLineScanContractTest {

    private ClsAssets assetsWithOptions(String options) throws IOException {
        Path game = Files.createTempDirectory("cls-options-scan");
        Path packAsset = game.resolve("resourcepacks/pack1/assets/minecraft/text.txt");
        Files.createDirectories(packAsset.getParent());
        Files.writeString(packAsset, "from pack", StandardCharsets.UTF_8);
        if (options != null) {
            Files.writeString(game.resolve("options.txt"), options, StandardCharsets.UTF_8);
        }
        return new ClsAssets(game, (namespace, path) -> null);
    }

    @Test
    void everyLineBreakSpellingEndsALine() throws IOException {
        for (String separator : List.of("\n", "\r\n", "\r", "\u000b", "\f",
                "\u0085", "\u2028", "\u2029")) {
            ClsAssets assets = assetsWithOptions(
                    "lang:en_US" + separator
                            + "resourcePacks:[\"pack1\"]" + separator
                            + "foo:bar" + separator);
            assertEquals("from pack", assets.text("minecraft", "text.txt"),
                    "separator " + (int) separator.charAt(0));
        }
        // The matching line needs no trailing break, and may be first.
        assertEquals("from pack",
                assetsWithOptions("resourcePacks:[\"pack1\"]").text("minecraft", "text.txt"));
    }

    @Test
    void onlyTheLiteralKeyAtLineStartMatches() throws IOException {
        for (String options : List.of(
                " resourcePacks:[\"pack1\"]\n",
                "resourcePacksExtra:[\"pack1\"]\n",
                "ResourcePacks:[\"pack1\"]\n",
                "xresourcePacks:[\"pack1\"]\n",
                "lang:resourcePacks:[\"pack1\"]\n",
                "",
                "\n\r\n\u0085")) {
            assertNull(assetsWithOptions(options).text("minecraft", "text.txt"), options);
        }
        assertNull(assetsWithOptions(null).text("minecraft", "text.txt"));
    }

    @Test
    void firstMatchingLineWinsEvenWhenUnparsable() throws IOException {
        // A broken first value clears the packs and the scan does not
        // fall through to the second, valid line.
        assertNull(assetsWithOptions(
                "resourcePacks:not-json\nresourcePacks:[\"pack1\"]\n")
                .text("minecraft", "text.txt"));
        assertEquals("from pack", assetsWithOptions(
                "resourcePacks:[\"pack1\"]\nresourcePacks:[]\n")
                .text("minecraft", "text.txt"));
    }
}
