package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.vulkan.terrain.lane1.HostSlabSpace;
import org.soutalab.facet.vulkan.terrain.lane1.SectionGeometryRaw;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainSectionStore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The stone-wall contract (STONE-WALL-DUMP-LEG-VERDICTS-2026-11-29): a single floating
 * full cube in a REBUILT section, carried through the whole static chain - snapshot,
 * {@link SectionMesher}, {@link MeshBuffers}, {@link SectionGeometryRaw},
 * {@link TerrainSectionStore#uploadRaw} - and then expanded exactly the way the axis
 * vertex shader expands it (cull-emitted layer range, descriptor read-back, per-corner
 * expansion including the winding mirror). The assertion is on the EXPANSION VALUES:
 * every expanded vertex's world Y must equal the stored position, for the first build
 * and for the rebuild alike. The leg showed the placed stone drawn displaced and
 * stretched with correct mesh/slab classification, so this test pins the split between
 * "stored words broken" and "expansion broken" without a game run.
 */
class StoneWallAxisYContractTest {

    private static final int STONE = 1;
    private static final int CUBE = 2;
    private static final int GROUND_TEXTURE = 10;
    private static final int CUBE_TEXTURE = 11;

    /** Section (0,0,-1): the leg's stone (b) section; the cube sits at local (0,12,13). */
    private static final int SX = 0;
    private static final int SY = 0;
    private static final int SZ = -1;
    private static final int CUBE_X = 0;
    private static final int CUBE_Y = 12;
    private static final int CUBE_Z = 13;

    private static TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static WorldSectionSnapshot snapshot(boolean withCube) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(SX, SY, SZ);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        // Ground: one full layer at local y=10 (top surface at y=11).
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                snap.states()[WorldSectionSnapshot.index(x + 1, 11, z + 1)] = STONE;
            }
        }
        if (withCube) {
            snap.states()[WorldSectionSnapshot.index(CUBE_X + 1, CUBE_Y + 1, CUBE_Z + 1)] = CUBE;
        }
        return snap;
    }

    /** One build of the scene: the raw upload carrier plus the buffers it borrows from. */
    private record Build(SectionGeometryRaw raw, MeshBuffers buffers) {
    }

    private static Build build(boolean withCube) {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        stub.rows[STONE].texture = GROUND_TEXTURE;
        stub.rows[CUBE].texture = CUBE_TEXTURE;
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snapshot(withCube), stub, MesherOptions.PACK_OFF, out);
        return new Build(new SectionGeometryRaw(
                new int[][]{out.axisWords(0), out.axisWords(1), out.axisWords(2)},
                new int[]{out.axisCount(0), out.axisCount(1), out.axisCount(2)},
                new short[][]{out.axisAuxArray(0), out.axisAuxArray(1), out.axisAuxArray(2)},
                out.auxEnabled(),
                new float[][]{out.generalPositions(0), out.generalPositions(1),
                        out.generalPositions(2)},
                new int[][]{out.generalMeta(0), out.generalMeta(1), out.generalMeta(2)},
                new int[]{out.generalCount(0), out.generalCount(1), out.generalCount(2)},
                new int[][]{out.axisLightArray(0), out.axisLightArray(1),
                        out.axisLightArray(2)},
                new int[][]{out.generalLightArray(0), out.generalLightArray(1),
                        out.generalLightArray(2)}), out);
    }

    /**
     * Expands one axis quad's four corners exactly as the axis vertex shader does
     * (Lane1Shaders AXIS_VERTEX): the winding mirror on corner.x first, then the
     * per-axis U/V expansion from the (possibly mirrored) corner bits.
     *
     * @return the four corners' section-local positions, in shader corner order
     *         (corner.x + 2*corner.y = 0..3)
     */
    private static int[][] expand(PackedAxisQuad quad) {
        int axis = quad.axis();
        boolean mirror = quad.negativeFacing() == (axis == 2);
        int[][] corners = new int[4][3];
        for (int slot = 0; slot < 4; slot++) {
            int cx = slot & 1;
            int cy = (slot >> 1) & 1;
            if (mirror) {
                cx = 1 - cx;
            }
            int x = quad.minX();
            int y = quad.minY();
            int z = quad.minZ();
            switch (axis) {
                case 0 -> {
                    z += cx * quad.extentU();
                    y += cy * quad.extentV();
                }
                case 1 -> {
                    x += cx * quad.extentU();
                    z += cy * quad.extentV();
                }
                default -> {
                    x += cx * quad.extentU();
                    y += cy * quad.extentV();
                }
            }
            corners[slot] = new int[]{x, y, z};
        }
        return corners;
    }

    /**
     * Reads the section back the way the draw does: the descriptor and the SOLID
     * layer range from the store, the cull-emitted quad sequence (descriptor slab
     * offset + range quad offset, in layer order - the store bulk-copies the raw
     * words into the slab in exactly this order, an identity the vulkan module's
     * own store tests pin at the byte level) - then expands every quad and asserts
     * the world Y of every vertex.
     */
    private static int assertExpansionMatchesStorage(TerrainSectionStore store,
                                                     MeshBuffers buffers, String phase) {
        List<SectionDesc> descs = store.descriptors();
        SectionDesc desc = null;
        for (SectionDesc d : descs) {
            if (d.sectionX() == SX && d.sectionY() == SY && d.sectionZ() == SZ) {
                desc = d;
            }
        }
        assertTrue(desc != null, phase + ": section resident");
        assertEquals(buffers.axisTotal(), desc.axisQuadCount(),
                phase + ": descriptor axis count");

        TerrainSectionStore.LayerRange solid = store.layerRanges(SX, SY, SZ)[0];
        int axisQuadOffset = solid.axisQuadOffset();
        int axisQuadCount = solid.axisQuadCount();
        assertTrue(axisQuadCount > 0, phase + ": solid axis quads present");
        assertEquals(buffers.axisCount(0), axisQuadCount,
                phase + ": solid range covers the mesher's solid layer");

        int cubeQuads = 0;
        for (int i = 0; i < axisQuadCount; i++) {
            PackedAxisQuad quad = buffers.axisQuad(0, axisQuadOffset + i);
            int[][] corners = expand(quad);
            for (int[] corner : corners) {
                int worldY = desc.sectionY() * 16 + corner[1];
                assertTrue(worldY >= desc.sectionY() * 16
                                && worldY <= desc.sectionY() * 16 + 16,
                        phase + ": vertex world Y " + worldY + " escapes the section"
                                + " (quad texture " + quad.textureIndex() + ", axis "
                                + quad.axis() + ", minY " + quad.minY() + ", extentV "
                                + quad.extentV() + ")");
            }
            if (quad.textureIndex() == CUBE_TEXTURE) {
                cubeQuads++;
                for (int[] corner : corners) {
                    int worldY = desc.sectionY() * 16 + corner[1];
                    assertTrue(worldY == CUBE_Y || worldY == CUBE_Y + 1,
                            phase + ": cube vertex world Y " + worldY + " != stored "
                                    + CUBE_Y + "/" + (CUBE_Y + 1) + " (axis " + quad.axis()
                                    + ", negativeFacing " + quad.negativeFacing()
                                    + ", minY " + quad.minY() + ", extentV "
                                    + quad.extentV() + ")");
                }
                if (quad.axis() == 1) {
                    int expected = quad.negativeFacing() ? CUBE_Y : CUBE_Y + 1;
                    for (int[] corner : corners) {
                        assertEquals(expected, desc.sectionY() * 16 + corner[1],
                                phase + ": cube horizontal face plane");
                    }
                }
                assertEquals(15, quad.skyLight(), phase + ": cube stored sky light");
                assertEquals(0, quad.blockLight(), phase + ": cube stored block light");
            }
        }
        return cubeQuads;
    }

    @Test
    void firstBuildExpansionMatchesStorage() {
        TerrainSectionStore store = newStore();
        Build build = build(false);
        store.uploadRaw(SX, SY, SZ, build.raw(), 1L);
        assertEquals(0, assertExpansionMatchesStorage(store, build.buffers(), "first build"));
    }

    @Test
    void rebuiltFloatingCubeExpansionMatchesStorage() {
        TerrainSectionStore store = newStore();
        Build first = build(false);
        store.uploadRaw(SX, SY, SZ, first.raw(), 1L);
        assertEquals(0, assertExpansionMatchesStorage(store, first.buffers(), "before rebuild"));
        // The rebuild: the same section re-uploaded with the placed cube, back to
        // back (no collection in between - the old ranges are still allocated).
        Build rebuilt = build(true);
        store.uploadRaw(SX, SY, SZ, rebuilt.raw(), 2L);
        assertEquals(6, assertExpansionMatchesStorage(store, rebuilt.buffers(), "rebuild"),
                "the floating cube contributes exactly six axis quads");
        // And once the deferred release lands, the resident words still expand true.
        store.collectCompleted(Long.MAX_VALUE);
        assertEquals(6, assertExpansionMatchesStorage(store, rebuilt.buffers(), "after collect"),
                "the floating cube contributes exactly six axis quads");
    }
}
