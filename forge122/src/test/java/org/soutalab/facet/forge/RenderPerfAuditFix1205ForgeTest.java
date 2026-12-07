package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.forge.lod.ColumnarSpan;
import org.soutalab.facet.forge.lod.LodColumnIngester;
import org.soutalab.facet.forge.lod.LodPalette;
import org.soutalab.facet.forge.lod.LodTileMesher;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for forge122 rendering and performance fixes:
 * LodTileMesher water depth under overhangs/bridges, LodColumnIngester section-boundary lighting,
 * ShaderFrameStateFeeder weatherEffects lightning scan, and SectionMesher fluidlogged alpha.
 */
final class RenderPerfAuditFix1205ForgeTest {

    @Test
    void lodWaterDepthIgnoresOpaqueBridgeAboveWaterSurface() {
        LodPalette palette = new LodPalette();
        int stoneId = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int waterId = palette.registerSynthetic(0x2F66B8, 46,
                ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT, LodQuad.MATERIAL_WATER, false);

        int w = 32;
        int h = 80;
        int[] matsWithBridge = new int[w * h * w];
        int[] matsOpen = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                // Deep ocean floor at y=0..49, water at y=50..61 (depth 12)
                for (int y = 0; y < 50; y++) {
                    int idx = (y * w + z) * w + x;
                    matsWithBridge[idx] = stoneId;
                    matsOpen[idx] = stoneId;
                }
                for (int y = 50; y < 62; y++) {
                    int idx = (y * w + z) * w + x;
                    matsWithBridge[idx] = waterId;
                    matsOpen[idx] = waterId;
                }
                // Opaque bridge deck at y=70 above the water
                matsWithBridge[(70 * w + z) * w + x] = stoneId;
            }
        }

        LodTileMesher.Scratch scratch = new LodTileMesher.Scratch();
        LodTileMesher.MeshedTile openTile = LodTileMesher.mesh(
                LodColumnIngester.ingestDenseGrid(w, h, matsOpen, null, null, null, palette),
                palette, scratch);
        LodTileMesher.MeshedTile bridgeTile = LodTileMesher.mesh(
                LodColumnIngester.ingestDenseGrid(w, h, matsWithBridge, null, null, null, palette),
                palette, scratch);

        assertTrue(openTile.translucentQuadCount() > 0);
        assertEquals(openTile.translucentQuadCount(), bridgeTile.translucentQuadCount());
        LodQuad openWater = new LodQuad(
                openTile.translucentWords()[0], openTile.translucentWords()[1], openTile.translucentWords()[2]);
        LodQuad bridgeWater = new LodQuad(
                bridgeTile.translucentWords()[0], bridgeTile.translucentWords()[1], bridgeTile.translucentWords()[2]);
        assertEquals(openWater.colorR(), bridgeWater.colorR(),
                "opaque bridge above water must not overwrite waterFloorY and lighten deep water");
        assertEquals(openWater.alpha6(), bridgeWater.alpha6(),
                "opaque bridge above water must not reset water depth alpha absorption");
    }

    @Test
    void shaderFrameStateFeederScansWeatherEffectsForLightning() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java"));
        int idx = src.indexOf("private static void fillLightning(");
        assertTrue(idx > 0);
        String body = src.substring(idx, src.indexOf("static Vector4f lightningBoltPositionOf", idx));
        assertTrue(body.contains("for (Entity entity : world.weatherEffects)"),
                "fillLightning must iterate world.weatherEffects where EntityLightningBolt lives");
        assertFalse(body.contains("for (Entity entity : world.loadedEntityList)"),
                "fillLightning must not iterate world.loadedEntityList");
    }

    @Test
    void lodColumnIngesterSamplesCrossSectionLightAndFourthFootprintCell() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/forge/lod/LodColumnIngester.java"));
        assertTrue(src.contains("ebs.getBlockLight(bx + 1, sy, bz + 1)"),
                "2x2 emissive light propagation must include (bx+1, sy, bz+1)");
        assertTrue(src.contains("above.getSkyLight(bx, 0, bz)"),
                "sy == 15 section boundary must read sky light from the section above");
    }

    @Test
    void sectionMesherEmitFluidsPreservesFluidAlpha() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/forge/terrain/SectionMesher.java"));
        int idx = src.indexOf("private void emitFluids(");
        assertTrue(idx > 0);
        String body = src.substring(idx, src.indexOf("private void writeFluidFace(", idx));
        assertTrue(body.contains("data.fluidAlpha(fluid)"),
                "emitFluids must pass data.fluidAlpha(fluid) into addGeneralQuad");
    }
}
