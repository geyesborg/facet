package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unicode case-fold spellings in {@link SkyLayer#resolveSource}: the
 * {@code assets/} source prefix, the {@code .properties} suffix and the
 * {@code assets}/{@code mcpatcher}/{@code optifine} properties-path
 * segments are fixed ASCII spellings recognised in any ASCII case, but
 * {@code regionMatches(ignoreCase)}/{@code equalsIgnoreCase} also fold
 * Unicode case, so a long-s {@code aſsets/...} source was treated as a
 * full pack path and {@code aſsets}/{@code optıfine} properties-path
 * spellings were reused as the live assets/root instead of staying
 * mistyped like any other misspelling. ASCII spellings in any case
 * keep resolving exactly as before.
 */
class SkyLayerSourceUnicodeCaseFoldContractTest {

    private static final String LOWER_PROPS =
            "assets/minecraft/optifine/sky/world0/sky1.properties";

    @Test
    void unicodeFoldAssetsSourceIsNotAFullPackPath() {
        // Mistyped relative path under the namespace, like any other
        // misspelling, instead of the live full pack path.
        assertEquals("assets/minecraft/aſsets/minecraft/optifine/sky/custom.png",
                SkyLayer.resolveSource(
                        "aſsets/minecraft/optifine/sky/custom.png", LOWER_PROPS));
        assertEquals("ASSETS/minecraft/OPTIFINE/sky/custom.png",
                SkyLayer.resolveSource(
                        "ASSETS/minecraft/OPTIFINE/sky/custom.png", LOWER_PROPS));
        assertEquals("assets/minecraft/optifine/sky/custom.png",
                SkyLayer.resolveSource(
                        "assets/minecraft/optifine/sky/custom.png", LOWER_PROPS));
    }

    @Test
    void unicodeFoldPropertiesSegmentsAreNotReused() {
        assertEquals("assets/minecraft/mcpatcher/sky/custom.png",
                SkyLayer.resolveSource("~/sky/custom.png",
                        "aſsets/minecraft/optifine/sky/world0/sky1.properties"));
        assertEquals("assets/minecraft/mcpatcher/sky/custom.png",
                SkyLayer.resolveSource("~/sky/custom.png",
                        "assets/minecraft/optıfine/sky/world0/sky1.properties"));
        // ASCII spellings in any case still carry the pack's spelling.
        assertEquals("ASSETS/minecraft/OPTIFINE/sky/custom.png",
                SkyLayer.resolveSource("~/sky/custom.png",
                        "ASSETS/minecraft/OPTIFINE/sky/world0/sky1.properties"));
        assertEquals("assets/minecraft/optifine/sky/custom.png",
                SkyLayer.resolveSource("~/sky/custom.png", LOWER_PROPS));
    }

    @Test
    void unicodeFoldPropertiesSuffixDoesNotNameTheSiblingPng() {
        assertNull(SkyLayer.resolveSource(null,
                "assets/minecraft/optifine/sky/world0/sky1.propertıes"));
        assertEquals("assets/minecraft/optifine/sky/world0/sky1.png",
                SkyLayer.resolveSource(null,
                        "assets/minecraft/optifine/sky/world0/sky1.PROPERTIES"));
    }
}
