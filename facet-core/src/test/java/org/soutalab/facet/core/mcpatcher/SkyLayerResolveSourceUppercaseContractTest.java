package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Uppercase {@code ASSETS}/root segments in {@link SkyLayer#resolveSource}:
 * the scanners accept {@code ASSETS/minecraft/OPTIFINE/SKY/WORLD0/} folders
 * and carry the pack's actual spelling into the properties path, so a
 * {@code ~/} or {@code /} source must resolve inside that spelling instead
 * of the dead lowercase {@code assets/minecraft/mcpatcher/...} path, and a
 * raw {@code ASSETS/...} source must not be doubled under the namespace.
 * The namespace and file stem stay exact, and traversal still refuses.
 */
class SkyLayerResolveSourceUppercaseContractTest {

    private static final String UPPER_PROPS =
            "ASSETS/minecraft/OPTIFINE/SKY/WORLD0/sky1.properties";
    private static final String LOWER_PROPS =
            "assets/minecraft/optifine/sky/world0/sky1.properties";

    @Test
    void tildeSourceKeepsUppercaseAssetsAndRootSpelling() {
        assertEquals("ASSETS/minecraft/OPTIFINE/sky/world0/custom.png",
                SkyLayer.resolveSource("~/sky/world0/custom.png", UPPER_PROPS));
        assertEquals("assets/minecraft/MCPATCHER/sky/world0/custom.png",
                SkyLayer.resolveSource("~/sky/world0/custom.png",
                        "assets/minecraft/MCPATCHER/sky/world0/sky1.properties"));
    }

    @Test
    void slashAndNamespaceSourcesKeepUppercaseAssetsSpelling() {
        assertEquals("ASSETS/minecraft/textures/sky/custom.png",
                SkyLayer.resolveSource("/textures/sky/custom.png", UPPER_PROPS));
        assertEquals("ASSETS/minecraft/textures/sky/custom.png",
                SkyLayer.resolveSource("minecraft:textures/sky/custom.png", UPPER_PROPS));
        assertEquals("ASSETS/minecraft/optifine/sky/custom.png",
                SkyLayer.resolveSource("optifine/sky/custom.png", UPPER_PROPS));
        // Another namespace keeps the canonical assets spelling: its folder
        // may ship lowercase beside this pack's ASSETS twin.
        assertEquals("assets/examplemod/textures/sky/custom.png",
                SkyLayer.resolveSource("examplemod:textures/sky/custom.png", UPPER_PROPS));
    }

    @Test
    void rawUppercaseAssetsSourceIsNotDoubled() {
        assertEquals("ASSETS/minecraft/OPTIFINE/sky/world0/custom.png",
                SkyLayer.resolveSource(
                        "ASSETS/minecraft/OPTIFINE/sky/world0/custom.png", LOWER_PROPS));
    }

    @Test
    void lowercaseControlsAndTraversalUnchanged() {
        assertEquals("assets/minecraft/optifine/sky/world0/custom.png",
                SkyLayer.resolveSource("~/sky/world0/custom.png", LOWER_PROPS));
        assertEquals("assets/minecraft/textures/sky/custom.png",
                SkyLayer.resolveSource("/textures/sky/custom.png", LOWER_PROPS));
        assertEquals("assets/minecraft/optifine/sky/world0/custom.png",
                SkyLayer.resolveSource(
                        "assets/minecraft/optifine/sky/world0/custom.png", UPPER_PROPS));
        assertNull(SkyLayer.resolveSource("~/../custom.png", UPPER_PROPS));
        assertNull(SkyLayer.resolveSource("ASSETS/../custom.png", UPPER_PROPS));
    }
}
