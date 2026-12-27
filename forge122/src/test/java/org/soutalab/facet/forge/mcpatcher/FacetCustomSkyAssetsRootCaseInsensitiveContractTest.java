package org.soutalab.facet.forge.mcpatcher;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.SkyLayer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The Custom Sky scanner keeps the pack's actual {@code ASSETS/} root
 * spelling, so the install-time conversion must recognise the leading
 * segment in any ASCII case and strip only that segment, keeping the
 * author's namespace and path spelling. Exact lowercase, non-assets
 * fallbacks and blank/namespace-less paths stay unchanged; Unicode
 * fold spellings do not convert.
 */
class FacetCustomSkyAssetsRootCaseInsensitiveContractTest {

    @AfterEach
    void resetRuntime() {
        FacetCustomSky.clear();
    }

    @Test
    void uppercaseAndMixedCaseAssetsRootsConvert() {
        assertEquals(new ResourceLocation("minecraft", "optifine/sky/world0/sky1.png"),
                FacetCustomSky.toResourceLocation(
                        "ASSETS/minecraft/optifine/sky/world0/sky1.png"));
        assertEquals(new ResourceLocation("mymod", "mcpatcher/sky/world-1/moon.png"),
                FacetCustomSky.toResourceLocation(
                        "Assets/mymod/mcpatcher/sky/world-1/moon.png"));
        assertEquals(new ResourceLocation("MyMod", "Optifine/Sky/World0/sky1.PNG"),
                FacetCustomSky.toResourceLocation(
                        "ASSETS/MyMod/Optifine/Sky/World0/sky1.PNG"),
                "only the assets segment case-folds; namespace and path spelling stay the author's");
        assertEquals(new ResourceLocation("mymod", "optifine/sky/world-1/moon.png"),
                FacetCustomSky.toResourceLocation(
                        "ASSETS\\mymod\\optifine\\sky\\world-1\\moon.png"),
                "backslashes normalize before the root segment is read");
    }

    @Test
    void lowercaseNonAssetsAndUnconvertiblePathsStayUnchanged() {
        assertEquals(new ResourceLocation("minecraft", "optifine/sky/world0/sky1.png"),
                FacetCustomSky.toResourceLocation(
                        "assets/minecraft/optifine/sky/world0/sky1.png"));
        assertEquals(new ResourceLocation("minecraft", "optifine/sky/world0/sky1.png"),
                FacetCustomSky.toResourceLocation("optifine/sky/world0/sky1.png"));
        assertEquals(new ResourceLocation("minecraft", "assetsx/minecraft/sky/sun.png"),
                FacetCustomSky.toResourceLocation("assetsx/minecraft/sky/sun.png"),
                "a longer first segment is not the assets root");
        assertNull(FacetCustomSky.toResourceLocation("assets/"));
        assertNull(FacetCustomSky.toResourceLocation("ASSETS/"));
        assertNull(FacetCustomSky.toResourceLocation("assets/minecraft/"));
        assertNull(FacetCustomSky.toResourceLocation("ASSETS/minecraft/"));
        assertNull(FacetCustomSky.toResourceLocation("ASSETS/sun.png"));
    }

    @Test
    void unicodeFoldAssetsSegmentStaysDead() {
        assertEquals(new ResourceLocation("minecraft", "a\u017fsets/minecraft/sky/sun.png"),
                FacetCustomSky.toResourceLocation("a\u017fsets/minecraft/sky/sun.png"),
                "ASCII-only matching keeps a long-s assets segment literal");
    }

    @Test
    void uppercaseAssetsRootLoadsThroughProductionInstall() {
        String validG5 = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
        Map<String, byte[]> files = new LinkedHashMap<>();
        String skyDir = "ASSETS/minecraft/optifine/sky/world0/";
        files.put(skyDir + "sky1.properties", validG5.getBytes(StandardCharsets.UTF_8));
        files.put(skyDir + "sky1.png", new byte[] {1});
        String sunDir = "ASSETS/minecraft/mcpatcher/sky/world0/";
        files.put(sunDir + "sun.properties", "fade=false\n".getBytes(StandardCharsets.UTF_8));
        files.put(sunDir + "sun.png", new byte[] {1});

        FacetCustomSky.install(PackResourceSource.ofMap(files));

        SkyLayer layer = FacetCustomSky.currentResult().layersFor(0).get(0);
        assertEquals(new ResourceLocation("minecraft", "optifine/sky/world0/sky1.png"),
                FacetCustomSky.layerTexture(layer));
        ResourceLocation vanillaSun =
                new ResourceLocation("minecraft", "textures/environment/sun.png");
        assertEquals(new ResourceLocation("minecraft", "mcpatcher/sky/world0/sun.png"),
                FacetCustomSky.sunTexture(0, vanillaSun));
    }
}
