package org.soutalab.facet.forge.mcpatcher;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.SkyLayer;
import org.soutalab.facet.core.mcpatcher.SkyPackScanner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 121 contract: an installed Custom Sky result's textures are
 * converted once at install, so the per-frame seats hand back the same
 * {@link ResourceLocation} instance instead of reconverting the pack path
 * every frame. Answers (values, vanilla fallback, clear/reinstall) are
 * exactly the per-frame conversion's.
 */
class FacetCustomSkyInstallTimeTexturesContractTest {

    @AfterEach
    void resetRuntime() {
        FacetCustomSky.clear();
    }

    @Test
    void celestialTexturesAreTheSameInstanceAcrossFramesAndDropOnClear() {
        ResourceLocation vanillaSun = new ResourceLocation("minecraft", "textures/environment/sun.png");
        ResourceLocation vanillaMoon = new ResourceLocation("minecraft", "textures/environment/moon_phases.png");
        FacetCustomSky.installResult(new SkyPackScanner.Result(
                Map.of(),
                Map.of(0, new SkyPackScanner.CelestialOverride(0,
                        "assets/minecraft/mcpatcher/sky/world0/sun.properties",
                        "assets/minecraft/mcpatcher/sky/world0/sun.png")),
                Map.of(-1, new SkyPackScanner.CelestialOverride(-1,
                        "assets/mymod/mcpatcher/sky/world-1/moon_phases.properties",
                        "assets/mymod/mcpatcher/sky/world-1/moon.png")),
                List.of()));

        ResourceLocation sun = FacetCustomSky.sunTexture(0, vanillaSun);
        assertEquals(new ResourceLocation("minecraft", "mcpatcher/sky/world0/sun.png"), sun);
        assertSame(sun, FacetCustomSky.sunTexture(0, vanillaSun),
                "the sun bind reads the install-time instance, not a fresh conversion");
        ResourceLocation moon = FacetCustomSky.moonTexture(-1, vanillaMoon);
        assertEquals(new ResourceLocation("mymod", "mcpatcher/sky/world-1/moon.png"), moon);
        assertSame(moon, FacetCustomSky.moonTexture(-1, vanillaMoon),
                "the moon bind reads the install-time instance, not a fresh conversion");
        // Dimensions without an override still pass the vanilla instance through.
        assertSame(vanillaSun, FacetCustomSky.sunTexture(-1, vanillaSun));
        assertSame(vanillaMoon, FacetCustomSky.moonTexture(0, vanillaMoon));

        FacetCustomSky.clear();
        assertSame(vanillaSun, FacetCustomSky.sunTexture(0, vanillaSun));
        assertSame(vanillaMoon, FacetCustomSky.moonTexture(-1, vanillaMoon));
    }

    @Test
    void unconvertibleOverrideFallsBackToVanillaAndReinstallReplaces() {
        ResourceLocation vanilla = new ResourceLocation("minecraft", "textures/environment/sun.png");
        FacetCustomSky.installResult(new SkyPackScanner.Result(
                Map.of(),
                Map.of(0, new SkyPackScanner.CelestialOverride(0,
                        "sun.properties", "assets/sun.png")),
                Map.of(), List.of()));
        assertSame(vanilla, FacetCustomSky.sunTexture(0, vanilla),
                "an assets path with no namespace segment does not convert, at install either");

        FacetCustomSky.installResult(new SkyPackScanner.Result(
                Map.of(),
                Map.of(0, new SkyPackScanner.CelestialOverride(0,
                        "sun.properties", "assets/minecraft/sky/sun2.png")),
                Map.of(), List.of()));
        assertEquals(new ResourceLocation("minecraft", "sky/sun2.png"),
                FacetCustomSky.sunTexture(0, vanilla),
                "reinstall replaces the converted table, no stale entry");
    }

    @Test
    void layerTextureIsConvertedAtInstallAndDropsOnClear() {
        String validG5 = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";
        FacetCustomSky.install(PackResourceSource.ofMap(Map.of(
                "assets/minecraft/optifine/sky/world0/sky1.properties",
                validG5.getBytes(StandardCharsets.UTF_8),
                "assets/minecraft/optifine/sky/world0/sky1.png", new byte[] {1})));
        SkyLayer layer = FacetCustomSky.currentResult().layersFor(0).get(0);

        ResourceLocation texture = FacetCustomSky.layerTexture(layer);
        assertEquals(new ResourceLocation("minecraft", "optifine/sky/world0/sky1.png"), texture);
        assertSame(texture, FacetCustomSky.layerTexture(layer),
                "renderSky reads the install-time instance per frame, not a fresh conversion");

        FacetCustomSky.clear();
        assertNull(FacetCustomSky.layerTexture(layer),
                "clear drops the converted layer table with the result");
    }
}
