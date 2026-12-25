package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract & bit-exact parity tests for the wave-3 strictly lossless hot-path optimizations:
 * 1) PackedAxisQuad primitive packWord0..3 parity with PackedAxisQuad.of(),
 * 2) SectionMesher.axisCornerFields shared center+4-edge parity across all 6 directions,
 * 3) MeshBuffers.prepareFaceBuckets() sorted fast path vs unsorted scatter path.
 */
final class MesherHotPathWave3ContractTest {

    private static final int[] VANILLA_CORNER_A = {
            TerrainDirs.WEST, TerrainDirs.EAST,
            TerrainDirs.UP, TerrainDirs.WEST,
            TerrainDirs.UP, TerrainDirs.DOWN
    };
    private static final int[] VANILLA_CORNER_B = {
            TerrainDirs.SOUTH, TerrainDirs.SOUTH,
            TerrainDirs.EAST, TerrainDirs.DOWN,
            TerrainDirs.SOUTH, TerrainDirs.SOUTH
    };

    private static int dirComponent(int dir, int axis) {
        return switch (axis) {
            case 0 -> TerrainDirs.dx(dir);
            case 1 -> TerrainDirs.dy(dir);
            default -> TerrainDirs.dz(dir);
        };
    }

    private static int refCornerLightField(WorldSectionSnapshot snapshot, BlockFaceData data,
                                           int fx, int fy, int fz, int dir, int signA, int signB,
                                           int emission) {
        int a0 = VANILLA_CORNER_A[dir];
        int b0 = VANILLA_CORNER_B[dir];
        int sax = signA > 0 ? TerrainDirs.dx(a0) : -TerrainDirs.dx(a0);
        int say = signA > 0 ? TerrainDirs.dy(a0) : -TerrainDirs.dy(a0);
        int saz = signA > 0 ? TerrainDirs.dz(a0) : -TerrainDirs.dz(a0);
        int sbx = signB > 0 ? TerrainDirs.dx(b0) : -TerrainDirs.dx(b0);
        int sby = signB > 0 ? TerrainDirs.dy(b0) : -TerrainDirs.dy(b0);
        int sbz = signB > 0 ? TerrainDirs.dz(b0) : -TerrainDirs.dz(b0);
        int fIndex = WorldSectionSnapshot.index(fx, fy, fz);
        int eaIndex = WorldSectionSnapshot.index(fx + sax, fy + say, fz + saz);
        int ebIndex = WorldSectionSnapshot.index(fx + sbx, fy + sby, fz + sbz);
        int diagIndex = WorldSectionSnapshot.index(fx + sax + sbx, fy + say + sby, fz + saz + sbz);
        boolean diagUsed = data.isTranslucent(snapshot.stateAt(eaIndex))
                || data.isTranslucent(snapshot.stateAt(ebIndex));
        int center = snapshot.skyLightAt(fIndex) | (Math.max(snapshot.blockLightAt(fIndex), emission) << 8);
        int ea = snapshot.skyLightAt(eaIndex) | (Math.max(snapshot.blockLightAt(eaIndex), emission) << 8);
        int eb = snapshot.skyLightAt(ebIndex) | (Math.max(snapshot.blockLightAt(ebIndex), emission) << 8);
        int dg = diagUsed
                ? (snapshot.skyLightAt(diagIndex) | (Math.max(snapshot.blockLightAt(diagIndex), emission) << 8))
                : ea;
        if (ea == 0) ea = center;
        if (eb == 0) eb = center;
        if (dg == 0) dg = center;
        int skySum = (center & 0xFF) + (ea & 0xFF) + (eb & 0xFF) + (dg & 0xFF);
        int blockSum = (center >> 8) + (ea >> 8) + (eb >> 8) + (dg >> 8);
        float aoEa = data.aoLightValue(snapshot.stateAt(eaIndex));
        float aoSum = data.aoLightValue(snapshot.stateAt(fIndex)) + aoEa
                + data.aoLightValue(snapshot.stateAt(ebIndex))
                + (diagUsed ? data.aoLightValue(snapshot.stateAt(diagIndex)) : aoEa);
        int ao = Math.max(0, Math.min(15, Math.round(aoSum * 0.25f * 15.0f)));
        return skySum | (blockSum << 6) | (ao << 12);
    }

    private static long refAxisCornerFields(WorldSectionSnapshot snapshot, BlockFaceData data,
                                            int dir, int cellX, int cellY, int cellZ) {
        int uAxis = TerrainDirs.uAxis(dir);
        int a0 = VANILLA_CORNER_A[dir];
        int b0 = VANILLA_CORNER_B[dir];
        int axisA = TerrainDirs.axis(a0);
        int axisB = TerrainDirs.axis(b0);
        int compA = dirComponent(a0, axisA);
        int compB = dirComponent(b0, axisB);
        int x = cellX + 1;
        int y = cellY + 1;
        int z = cellZ + 1;
        int state = snapshot.stateAt(WorldSectionSnapshot.index(x, y, z));
        int emission = data.lightValue(state);
        long fields = 0L;
        for (int cv = 0; cv <= 1; cv++) {
            for (int cu = 0; cu <= 1; cu++) {
                int signU = cu == 1 ? 1 : -1;
                int signV = cv == 1 ? 1 : -1;
                int signA = (axisA == uAxis ? signU : signV) * compA;
                int signB = (axisB == uAxis ? signU : signV) * compB;
                int field = refCornerLightField(snapshot, data,
                        x + TerrainDirs.dx(dir), y + TerrainDirs.dy(dir), z + TerrainDirs.dz(dir),
                        dir, signA, signB, emission);
                fields |= (field & 0xFFFFL) << (16 * (cu + 2 * cv));
            }
        }
        return fields;
    }

    @Test
    void packWordHelpersMatchPackedAxisQuadOfBitForBit() {
        Random rng = new Random(0x5EED_3333L);
        for (int i = 0; i < 2000; i++) {
            int minX = rng.nextInt(64);
            int minY = rng.nextInt(64);
            int minZ = rng.nextInt(64);
            int axis = rng.nextInt(3);
            boolean neg = rng.nextBoolean();
            int extU = 1 + rng.nextInt(16);
            int extV = 1 + rng.nextInt(16);
            int tex = rng.nextInt(1 << 20);
            int cellU = rng.nextInt(1 << 12);
            int cellV = rng.nextInt(1 << 12);
            int sky = rng.nextInt(16);
            int block = rng.nextInt(16);
            int shade = rng.nextInt(256);
            int r = rng.nextInt(256);
            int g = rng.nextInt(256);
            int b = rng.nextInt(256);
            int flags = rng.nextBoolean() ? PackedAxisQuad.FLAG_TINT_PRESENT : 0;
            int alpha = rng.nextInt(256);

            PackedAxisQuad ref = PackedAxisQuad.of(minX, minY, minZ, axis, neg, extU, extV,
                    tex, cellU, cellV, sky, block, shade, r, g, b, flags, alpha);
            assertEquals(ref.word0(), PackedAxisQuad.packWord0(minX, minY, minZ, axis, neg, cellU, cellV, alpha));
            assertEquals(ref.word1(), PackedAxisQuad.packWord1(extU, extV, tex));
            assertEquals(ref.word2(), PackedAxisQuad.packWord2(cellU, cellV, sky, block, shade));
            assertEquals(ref.word3(), PackedAxisQuad.packWord3(r, g, b, flags, alpha));
        }
    }

    @Test
    void axisCornerFieldsSharedEdgeSamplesMatchReferenceBitForBitAcrossAllSixDirs() {
        // State 0 = air (translucent, ao=1.0), State 1 = opaque stone (non-translucent, ao=0.2),
        // State 2 = translucent glass (translucent, ao=0.8), State 3 = emissive lamp (non-translucent, ao=0.5, emit=10)
        BlockFaceData data = new BlockFaceData() {
            @Override public boolean isAir(int state) { return state == 0; }
            @Override public boolean isFullCube(int state) { return state == 1 || state == 2 || state == 3; }
            @Override public boolean occludes(int state, int dir) { return state == 1 || state == 3; }
            @Override public int layer(int state) { return TerrainLayer.SOLID.ordinal(); }
            @Override public int faceTexture(int state, int dir) { return 10 + state; }
            @Override public int faceCell(int state, int dir) { return 0; }
            @Override public boolean isLeaves(int state) { return false; }
            @Override public boolean cullsSameState(int state) { return false; }
            @Override public boolean isTranslucent(int state) { return state == 0 || state == 2; }
            @Override public float aoLightValue(int state) {
                return switch (state) {
                    case 0 -> 1.0f;
                    case 1 -> 0.2f;
                    case 2 -> 0.8f;
                    default -> 0.5f;
                };
            }
            @Override public int lightValue(int state) { return state == 3 ? 10 : 0; }
            @Override public boolean modelAmbientOcclusion(int state) { return true; }
            @Override public short mcEntityId(int state) { return 0; }
            @Override public int sameBlockCullGroup(int state) { return 0; }
            @Override public int liquidMaterialGroup(int state) { return 0; }
            @Override public int generalQuadCount(int state) { return 0; }
            @Override public boolean noGreedyWhenPack(int state) { return false; }
            @Override public boolean isLiquid(int state) { return false; }
            @Override public boolean faceEscapesToGeneral(int state, int dir) { return false; }
            @Override public boolean isSideSolid(int state, int dir) { return state == 1 || state == 3; }
            @Override public int faceTintIndex(int state, int dir) { return -1; }
            @Override public int faceAlpha(int state, int dir) { return 255; }
            @Override public boolean isSpriteOpaque(int texture) { return true; }
            @Override public void spriteRect(int texture, float[] out) { out[0]=0; out[1]=0; out[2]=1; out[3]=1; }
            @Override public void readGeneralQuad(int state, int index, ModelQuadView out) {}
        };

        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 4, 0);
        Random rng = new Random(0xCAFE_BABEL);
        for (int y = 0; y < WorldSectionSnapshot.SIZE; y++) {
            for (int z = 0; z < WorldSectionSnapshot.SIZE; z++) {
                for (int x = 0; x < WorldSectionSnapshot.SIZE; x++) {
                    int idx = WorldSectionSnapshot.index(x, y, z);
                    int r = rng.nextInt(10);
                    int state = r < 5 ? 0 : (r < 8 ? 1 : (r == 8 ? 2 : 3));
                    int blockLight = rng.nextInt(5) == 0 ? 0 : rng.nextInt(16);
                    int skyLight = rng.nextInt(5) == 0 ? 0 : rng.nextInt(16);
                    snap.setCell(idx, state, blockLight, skyLight, WorldSectionSnapshot.NO_TINT);
                }
            }
        }

        SectionMesher mesher = new SectionMesher();
        MeshBuffers out = new MeshBuffers();
        // Disable greedy so every exposed 1x1 face emits with its own exact axisCornerFields
        MesherOptions opts = new MesherOptions(NativeLeafCulling.Mode.NONE, false,
                org.soutalab.facet.core.shader.TerrainVertexRequirements.NONE, false);
        mesher.mesh(snap, data, opts, out);

        int solidCount = out.axisCount(TerrainLayer.SOLID.ordinal());
        assertTrue(solidCount > 200, "expected substantial exposed faces in random 3D grid, got " + solidCount);
        int[] words = out.axisWords(TerrainLayer.SOLID.ordinal());
        int[] lights = out.axisLightArray(TerrainLayer.SOLID.ordinal());

        int prevFace = 0;
        for (int q = 0; q < solidCount; q++) {
            int w0 = words[q * 4];
            int cornerX = w0 & 0x3F;
            int cornerY = (w0 >>> 6) & 0x3F;
            int cornerZ = (w0 >>> 12) & 0x3F;
            int axis = (w0 >>> 18) & 3;
            boolean neg = ((w0 >>> 20) & 1) != 0;

            // Verify emitAxisFaces outputs SOLID quads in monotonic face-bucket order 0..5
            int face = axis * 2 + (neg ? 1 : 0);
            assertTrue(face >= prevFace, "SOLID axis quads must arrive in monotonic face-bucket order");
            prevFace = face;

            int dir = switch (face) {
                case 0 -> TerrainDirs.EAST;
                case 1 -> TerrainDirs.WEST;
                case 2 -> TerrainDirs.UP;
                case 3 -> TerrainDirs.DOWN;
                case 4 -> TerrainDirs.SOUTH;
                default -> TerrainDirs.NORTH;
            };
            int cellX = (axis == 0 && !neg) ? cornerX - 1 : cornerX;
            int cellY = (axis == 1 && !neg) ? cornerY - 1 : cornerY;
            int cellZ = (axis == 2 && !neg) ? cornerZ - 1 : cornerZ;

            long expected = refAxisCornerFields(snap, data, dir, cellX, cellY, cellZ);
            long actual = (lights[q * 2] & 0xFFFFFFFFL) | ((long) lights[q * 2 + 1] << 32);
            assertEquals(expected, actual,
                    "Mismatch at quad " + q + " dir=" + dir + " cell=(" + cellX + "," + cellY + "," + cellZ + ")");
        }
    }

    @Test
    void prepareFaceBucketsFastPathMatchesUnsortedScatterPath() {
        MeshBuffers sortedBuf = new MeshBuffers();
        MeshBuffers unsortedBuf = new MeshBuffers();
        sortedBuf.reset(true, true, true);
        unsortedBuf.reset(true, true, true);

        int[] faceOrder = {0, 1, 2, 3, 4, 5};
        int[] shuffledOrder = {5, 2, 0, 4, 1, 3};

        for (int face : faceOrder) {
            int axis = face / 2;
            boolean neg = (face & 1) != 0;
            PackedAxisQuad q = PackedAxisQuad.of(face, face, face, axis, neg, 1, 1,
                    100 + face, 0, 0, 15, face, 200, 10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT, 255);
            sortedBuf.addAxisQuad(TerrainLayer.SOLID.ordinal(), q, (short) (face + 1),
                    face * 11, face * 17, face * 0.1f, face * 0.2f,
                    new int[]{face, face + 1, face + 2, face + 3});
        }
        for (int face : shuffledOrder) {
            int axis = face / 2;
            boolean neg = (face & 1) != 0;
            PackedAxisQuad q = PackedAxisQuad.of(face, face, face, axis, neg, 1, 1,
                    100 + face, 0, 0, 15, face, 200, 10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT, 255);
            unsortedBuf.addAxisQuad(TerrainLayer.SOLID.ordinal(), q, (short) (face + 1),
                    face * 11, face * 17, face * 0.1f, face * 0.2f,
                    new int[]{face, face + 1, face + 2, face + 3});
        }

        sortedBuf.prepareFaceBuckets();
        unsortedBuf.prepareFaceBuckets();

        assertArrayEquals(sortedBuf.preparedFaceCounts(), unsortedBuf.preparedFaceCounts());
        int layer = TerrainLayer.SOLID.ordinal();
        int n = sortedBuf.axisCount(layer);
        assertEquals(6, n);
        for (int i = 0; i < n * 4; i++) {
            assertEquals(sortedBuf.axisWords(layer)[i], unsortedBuf.axisWords(layer)[i]);
            assertEquals(sortedBuf.axisMidBlockArray(layer)[i], unsortedBuf.axisMidBlockArray(layer)[i]);
        }
        for (int i = 0; i < n * 2; i++) {
            assertEquals(sortedBuf.axisLightArray(layer)[i], unsortedBuf.axisLightArray(layer)[i]);
            assertEquals(sortedBuf.axisMidArray(layer)[i], unsortedBuf.axisMidArray(layer)[i]);
        }
        for (int i = 0; i < n; i++) {
            assertEquals(sortedBuf.axisAuxArray(layer)[i], unsortedBuf.axisAuxArray(layer)[i]);
        }
    }
}
