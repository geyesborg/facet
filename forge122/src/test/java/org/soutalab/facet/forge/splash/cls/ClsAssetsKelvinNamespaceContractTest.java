package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * A Kelvin-sign splash namespace used to fold to the plain one:
 * {@code ClsAssets.find} lower-cased the namespace with
 * {@code String.toLowerCase}, which folds the Kelvin sign (U+212A)
 * to {@code k}, so {@code minecraf\u212a} passed the
 * {@code [a-z0-9_.-]+} check as {@code minecraft} and read that
 * namespace's assets instead of being rejected as an invalid
 * resource path like any other non-ASCII namespace spelling.
 * ASCII-only lowercasing in that seat; ASCII any-case namespaces
 * still normalise to lower case.
 */
class ClsAssetsKelvinNamespaceContractTest {

    private final List<String> seen = new ArrayList<>();

    private ClsAssets assets() throws IOException {
        Path game = Files.createTempDirectory("cls-kelvin");
        return new ClsAssets(game, (namespace, path) -> {
            seen.add(namespace + ":" + path);
            return new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8));
        });
    }

    @Test
    void kelvinNamespaceIsRejected() throws IOException {
        ClsAssets assets = assets();
        assertThrows(IOException.class,
                () -> assets.text("minecraf\u212a", "textures/font/ascii.png"));
        assertThrows(IOException.class,
                () -> assets.text("MINECRAF\u212a", "textures/font/ascii.png"));
        assertTrue(seen.isEmpty(), seen.toString());
    }

    @Test
    void asciiAnyCaseNamespaceStillNormalises() throws IOException {
        ClsAssets assets = assets();
        assertEquals("ok", assets.text("MINECRAFT", "textures/font/ascii.png"));
        assertEquals("ok", assets.text("CustomLoadingScreen", "pixel.png"));
        assertEquals(List.of("minecraft:textures/font/ascii.png",
                "customloadingscreen:pixel.png"), seen);
    }

    @Test
    void otherInvalidNamespacesAreUnchanged() throws IOException {
        ClsAssets assets = assets();
        assertThrows(IOException.class, () -> assets.text("min\u00e9craft", "x.png"));
        assertThrows(IOException.class, () -> assets.text("mine craft", "x.png"));
        assertThrows(IOException.class, () -> assets.text("", "x.png"));
        assertTrue(seen.isEmpty(), seen.toString());
    }
}
