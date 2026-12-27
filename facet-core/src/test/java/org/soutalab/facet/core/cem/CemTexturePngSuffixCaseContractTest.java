package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * CEM {@code texture} values ending in {@code .png} in any ASCII case
 * ({@code .PNG}, {@code .Png}, ...) keep the authored spelling instead of
 * having a second {@code .png} appended. Only a four-character suffix on
 * the resolved tail counts: short names, directory segments named
 * {@code .png}, trailing slashes, other extensions and ASCII pads follow
 * the existing resolution unchanged.
 */
class CemTexturePngSuffixCaseContractTest {

    private static String resolve(String raw) {
        return CemProgram.resolveTexturePath(raw);
    }

    @Test
    void uppercaseAndMixedCasePngSuffixIsKeptAsAuthored() {
        assertEquals("assets/minecraft/optifine/cem/zombie.PNG", resolve("zombie.PNG"));
        assertEquals("assets/minecraft/optifine/cem/zombie.Png", resolve("zombie.Png"));
        assertEquals("assets/minecraft/optifine/cem/zombie.pNg", resolve("zombie.pNg"));
        assertEquals("assets/minecraft/optifine/cem/zombie.pnG", resolve("zombie.pnG"));
        assertEquals("assets/minecraft/optifine/cem/zombie.png", resolve("zombie.png"));
        assertEquals("assets/minecraft/optifine/cem/skins/zombie.PNG",
                resolve("./skins/zombie.PNG"));
        assertEquals("assets/minecraft/optifine/skins/zombie.PNG",
                resolve("~/skins/zombie.PNG"));
        assertEquals("assets/minecraft/skins/zombie.PNG", resolve("skins/zombie.PNG"));
        assertEquals("assets/mymod/textures/zombie.PNG",
                resolve("mymod:textures/zombie.PNG"));
        assertEquals("assets/minecraft/textures/entity/zombie/zombie.PNG",
                resolve("textures/entity/zombie/zombie.PNG"));
    }

    @Test
    void extensionlessAndOtherExtensionsStillGetPngAppended() {
        assertEquals("assets/minecraft/optifine/cem/zombie.png", resolve("zombie"));
        assertEquals("assets/minecraft/optifine/cem/zombie.jpeg.png", resolve("zombie.jpeg"));
        assertEquals("assets/minecraft/optifine/cem/zombie.jpg.png", resolve("zombie.jpg"));
        assertEquals("assets/minecraft/optifine/cem/zombie.PNGX.png", resolve("zombie.PNGX"));
    }

    @Test
    void suffixOnlyCountsAtTheEndOfTheTail() {
        // A directory segment named .png is not a suffix.
        assertEquals("assets/minecraft/dir.png/file.png", resolve("dir.png/file"));
        assertEquals("assets/minecraft/optifine/cem/dir.png/file.png",
                resolve("./dir.png/file"));
        // A trailing slash leaves the name without a suffix.
        assertEquals("assets/minecraft/zombie.png/.png", resolve("zombie.png/"));
        assertEquals("assets/minecraft/optifine/cem/.png", resolve("./"));
    }

    @Test
    void shortNamesAndExactSuffixBoundary() {
        assertEquals("assets/minecraft/optifine/cem/a.png", resolve("a"));
        assertEquals("assets/minecraft/optifine/cem/ab.png", resolve("ab"));
        assertEquals("assets/minecraft/optifine/cem/png.png", resolve("png"));
        assertEquals("assets/minecraft/optifine/cem/a.p.png", resolve("a.p"));
        assertEquals("assets/minecraft/optifine/cem/a.pn.png", resolve("a.pn"));
        assertEquals("assets/minecraft/optifine/cem/.PNG", resolve(".PNG"));
        assertEquals("assets/minecraft/optifine/cem/.png", resolve(".png"));
        assertEquals("assets/minecraft/optifine/cem/a.PNG", resolve("a.PNG"));
    }

    @Test
    void padsAndBackslashesKeepTheAuthoredSuffix() {
        assertEquals("assets/minecraft/optifine/cem/zombie.PNG", resolve(" zombie.PNG "));
        assertEquals("assets/minecraft/optifine/cem/zombie.PNG", resolve("\tzombie.PNG\r\n"));
        assertEquals("assets/minecraft/optifine/cem/skins/zombie.PNG",
                resolve(".\\skins\\zombie.PNG"));
        assertEquals("assets/mymod/textures/zombie.PNG",
                resolve("mymod:textures\\zombie.PNG"));
    }
}
