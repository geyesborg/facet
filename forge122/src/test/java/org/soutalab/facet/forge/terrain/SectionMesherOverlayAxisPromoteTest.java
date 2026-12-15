package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import java.lang.reflect.Proxy;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies Wave 24's 2-quad canonical axis overlay promotion:
 * full-cube faces with a baked overlay (e.g. {@code grass_side} + {@code grass_side_overlay})
 * emit a {@link TerrainLayer#SOLID} base quad and a {@link TerrainLayer#CUTOUT} overlay quad
 * on the packed 16-byte axis path, and greedy-merge splits when overlay texture or tint differs.
 */
class SectionMesherOverlayAxisPromoteTest {

    private static final int GRASS_STATE = 10;
    private static final int GRASS_ALT_OVERLAY = 11;
    private static final int GRASS_ALT_ALPHA = 12;

    private static final int TEX_BASE = 80;
    private static final int TEX_OVERLAY_A = 81;
    private static final int TEX_OVERLAY_B = 82;

    private static final int SOLID = TerrainLayer.SOLID.ordinal();
    private static final int CUTOUT = TerrainLayer.CUTOUT.ordinal();

    private static final MesherOptions VANILLA_DEFAULT =
            new MesherOptions(NativeLeafCulling.Mode.DEFAULT, true, TerrainVertexRequirements.NONE, false);

    /** Pack-off, greedy merging on: the only arm that reaches the merge keys. */
    private static final MesherOptions GREEDY =
            new MesherOptions(NativeLeafCulling.Mode.DEFAULT, false, TerrainVertexRequirements.NONE, true);

    private static BlockFaceData overlayFaceData() {
        SectionMesherTest.Stub delegate = new SectionMesherTest.Stub();

        delegate.rows[GRASS_STATE].fullCube = true;
        delegate.rows[GRASS_STATE].occludes = true;
        delegate.rows[GRASS_STATE].layer = SOLID;
        delegate.rows[GRASS_STATE].texture = TEX_BASE;

        delegate.rows[GRASS_ALT_OVERLAY].fullCube = true;
        delegate.rows[GRASS_ALT_OVERLAY].occludes = true;
        delegate.rows[GRASS_ALT_OVERLAY].layer = SOLID;
        delegate.rows[GRASS_ALT_OVERLAY].texture = TEX_BASE;

        delegate.rows[GRASS_ALT_ALPHA].fullCube = true;
        delegate.rows[GRASS_ALT_ALPHA].occludes = true;
        delegate.rows[GRASS_ALT_ALPHA].layer = SOLID;
        delegate.rows[GRASS_ALT_ALPHA].texture = TEX_BASE;

        return (BlockFaceData) Proxy.newProxyInstance(
                BlockFaceData.class.getClassLoader(),
                new Class<?>[]{BlockFaceData.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (args != null && args.length == 2) {
                        int state = (Integer) args[0];
                        int dir = (Integer) args[1];
                        boolean isSide = dir >= 2 && (state == GRASS_STATE || state == GRASS_ALT_OVERLAY
                                || state == GRASS_ALT_ALPHA);
                        if ("faceOverlayTexture".equals(name)) {
                            if (!isSide) {
                                return -1;
                            }
                            return state == GRASS_ALT_OVERLAY ? TEX_OVERLAY_B : TEX_OVERLAY_A;
                        }
                        if ("faceOverlayCell".equals(name)) {
                            return 0;
                        }
                        if ("faceOverlayTintIndex".equals(name)) {
                            return isSide ? 0 : -1;
                        }
                        if ("faceOverlayAlpha".equals(name)) {
                            return state == GRASS_ALT_ALPHA ? 128 : 255;
                        }
                    }
                    return method.invoke(delegate, args);
                });
    }

    @Test
    void bakedOverlayFaceEmitsSolidBaseAndCutoutOverlayAxisQuads() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        snap.setCell(WorldSectionSnapshot.index(9, 9, 9), GRASS_STATE, 0, 15, 0x44AA33);

        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, overlayFaceData(), VANILLA_DEFAULT, out);

        assertEquals(6, out.axisCount(SOLID), "all 6 faces should emit SOLID axis base quads");
        assertEquals(4, out.axisCount(CUTOUT), "4 side faces should emit CUTOUT axis overlay quads");
        assertEquals(0, out.generalCount(SOLID));
        assertEquals(0, out.generalCount(CUTOUT));

        int[] cutoutWords = out.axisWords(CUTOUT);
        PackedAxisQuad quad = new PackedAxisQuad(cutoutWords[0], cutoutWords[1], cutoutWords[2], cutoutWords[3]);
        assertEquals(TEX_OVERLAY_A, quad.textureIndex());
        assertEquals(PackedAxisQuad.FLAG_TINT_PRESENT, quad.flags() & PackedAxisQuad.FLAG_TINT_PRESENT);
        assertEquals(0x44, quad.tintR());
        assertEquals(0xAA, quad.tintG());
        assertEquals(0x33, quad.tintB());
    }

    @Test
    void greedyMergeSplitsWhenBakedOverlayTextureDiffers() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        snap.setCell(WorldSectionSnapshot.index(8, 9, 9), GRASS_STATE, 0, 15, 0x44AA33);
        snap.setCell(WorldSectionSnapshot.index(9, 9, 9), GRASS_ALT_OVERLAY, 0, 15, 0x44AA33);

        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, overlayFaceData(), VANILLA_DEFAULT, out);

        assertEquals(6, out.axisCount(CUTOUT), "different baked overlay textures must prevent greedy merge");
    }

    @Test
    void greedyMergeSplitsWhenBakedOverlayAlphaDiffers() {
        // Same base, same overlay texture and tint; only the overlay's baked
        // alpha differs. The merged overlay quad carries one alpha byte (the
        // merge corner's), so these faces must not merge - the same discipline
        // gridKeyB applies to the base face's alpha (WATER-02).
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        snap.setCell(WorldSectionSnapshot.index(8, 9, 9), GRASS_STATE, 0, 15, 0x44AA33);
        snap.setCell(WorldSectionSnapshot.index(9, 9, 9), GRASS_ALT_ALPHA, 0, 15, 0x44AA33);

        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, overlayFaceData(), GREEDY, out);

        assertEquals(6, out.axisCount(CUTOUT), "different baked overlay alphas must prevent greedy merge");
    }

    @Test
    void greedyMergeStillMergesWhenBakedOverlayAlphaAgrees() {
        // Control for the alpha-split test above: with greedy merging actually
        // on, two identical overlay faces do merge (6 side overlays -> 4), so
        // the split there is the alpha key at work, not merging being off.
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        snap.setCell(WorldSectionSnapshot.index(8, 9, 9), GRASS_STATE, 0, 15, 0x44AA33);
        snap.setCell(WorldSectionSnapshot.index(9, 9, 9), GRASS_STATE, 0, 15, 0x44AA33);

        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, overlayFaceData(), GREEDY, out);

        assertEquals(4, out.axisCount(CUTOUT), "identical baked overlays must still greedy-merge");
    }
}
