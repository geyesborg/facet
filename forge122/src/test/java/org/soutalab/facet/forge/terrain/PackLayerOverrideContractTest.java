package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainPassKind;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the {@code layer.<type>=<blocks>} (block.properties) consumption in
 * {@link ForgeBlockFaceData}: the pack's declared layer is a hard override on the face
 * table's layer bucket, consulted before the CCL cutout fallback and the
 * canRenderInLayer probe so a pack-forced placement actually changes the recorded row.
 * The id map already parses the directives into {@code resolvePassOverride}; the gap was
 * that no production seat ever called it, so {@code layer.*} silently did nothing.
 * <p>
 * The override precedence lives inside the live-game fillRow path, so - like the other
 * forge wiring pins - its placement is pinned by source shape; the kind-to-bucket
 * mapping executes exhaustively below (source-form pin allowed per AGENTS.md because
 * the hook placement itself is the contract).
 */
class PackLayerOverrideContractTest {

    private static final String FACE_DATA =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java";

    private static String source(String repoRelative) throws Exception {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative
                + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void mainPassKindsMapOntoTheThreeFaceLayers() {
        assertEquals(TerrainLayer.SOLID.ordinal(),
                ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.MAIN_SOLID));
        assertEquals(TerrainLayer.CUTOUT.ordinal(),
                ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.MAIN_CUTOUT));
        assertEquals(TerrainLayer.TRANSLUCENT.ordinal(),
                ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.MAIN_TRANSLUCENT));
    }

    @Test
    void shadowKindsAndAbsentOverrideMapToNoLayer() {
        // passOverrides can only ever carry the three main kinds; a stray kind falls
        // through to the vanilla probe instead of fabricating a bucket.
        assertEquals(-1, ForgeBlockFaceData.terrainLayerOrdinal(null));
        assertEquals(-1, ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.SHADOW_SOLID));
        assertEquals(-1, ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.SHADOW_CUTOUT));
        assertEquals(-1, ForgeBlockFaceData.terrainLayerOrdinal(TerrainPassKind.SHADOW_TRANSLUCENT));
    }

    @Test
    void fillRowConsultsThePackOverrideBeforeTheVanillaFallbacks() throws Exception {
        String src = source(FACE_DATA);
        int consult = src.indexOf("packLayerOverrideOrdinal(packSettings, block.getRegistryName())");
        int record = src.indexOf("t.layer[id] = (byte) (packLayer >= 0 ? packLayer");
        assertTrue(consult > 0, "fillRow no longer asks the pack settings for a layer override");
        assertTrue(record > consult, "the recorded layer does not take the pack override first");
        String row = src.substring(record, record + 320);
        assertTrue(row.contains("cclHandles(state.getRenderType())"),
                "the CCL cutout fallback must sit behind the pack override");
        assertTrue(row.contains("layerOf(state)"),
                "the canRenderInLayer probe must stay the last resort");
    }
}
