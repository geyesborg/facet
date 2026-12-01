package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The earlyS7 fill-side light fingerprint: {@link ForgeSectionScanner} computes the
 * driver's fingerprint over the neighbourhood its fill gathered, so the build seat
 * stops re-walking the same light arrays out of the world. The contract is value
 * equality with the world-reading chain (FacetTerrainDriver.lightFingerprint): the
 * oracle below composes the documented chain independently - centre levels first,
 * then the eight neighbours in (dx, dz) order - from the same pinned primitives
 * ({@code fingerprintWords}, {@code stripHash}), so a reordered or re-sentinelled
 * production chain fails here.
 */
class ForgeSectionScannerFingerprintTest {

    private static final ForgeSectionScanner.HeightAt HEIGHTS =
            (gx, gz, lx, lz) -> 40 + gx * 7 + gz * 3 + lz * 16 + lx;

    /** A gathered neighbourhood: presence grids plus one patterned array per slot and kind. */
    private static final class Gathered {
        final boolean[][] chunkPresent = new boolean[3][3];
        final boolean[][][] storagePresent = new boolean[3][3][3];
        final byte[][][][] sky = new byte[3][3][3][];
        final byte[][][][] block = new byte[3][3][3][];

        Gathered() {
            for (int cx = 0; cx < 3; cx++) {
                for (int cz = 0; cz < 3; cz++) {
                    chunkPresent[cx][cz] = true;
                    for (int sy = 0; sy < 3; sy++) {
                        storagePresent[cx][cz][sy] = true;
                        sky[cx][cz][sy] = patterned(2048, cx * 100 + cz * 10 + sy);
                        block[cx][cz][sy] = patterned(2048, 500 + cx * 100 + cz * 10 + sy);
                    }
                }
            }
        }

        int fingerprint() {
            return ForgeSectionScanner.fingerprintFromGathered(chunkPresent[1][1],
                    chunkPresent, storagePresent, sky, block, HEIGHTS);
        }
    }

    private static byte[] patterned(int length, int seed) {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++) {
            data[i] = (byte) (i * 31 + (i >>> 3) + seed * 17);
        }
        return data;
    }

    @Test
    void gatheredFingerprintMatchesTheDocumentedChain() {
        Gathered g = new Gathered();
        assertEquals(oracle(g), g.fingerprint());
    }

    @Test
    void gatheredFingerprintMatchesTheChainWithAbsences() {
        Gathered g = new Gathered();
        // One neighbour chunk gone entirely, one centre level absent, one neighbour
        // level absent (its height strip joins), one present storage with no sky array.
        g.chunkPresent[0][2] = false;
        g.storagePresent[1][1][0] = false;
        g.storagePresent[2][1][1] = false;
        g.sky[1][0][2] = null;
        assertEquals(oracle(g), g.fingerprint());
    }

    @Test
    void absentCenterChunkIsZero() {
        Gathered g = new Gathered();
        g.chunkPresent[1][1] = false;
        assertEquals(0, g.fingerprint());
    }

    @Test
    void gatheredFingerprintSeesTheSameBytesTheWorldReadWould() {
        Gathered g = new Gathered();
        int before = g.fingerprint();
        byte[] changed = g.block[1][1][1].clone();
        changed[123] ^= 0x5A;
        g.block[1][1][1] = changed;
        assertNotEquals(before, g.fingerprint(),
                "a changed byte in the centre block array must change the fingerprint");
        // A neighbour strip reads only its own nibbles: a byte outside the west
        // plane of the east neighbour (dx = 1 -> strip x = 0) cannot leak in, and
        // one inside it must register. Byte 0 of the array is cell (0,0,0)'s byte;
        // the plane x = 0 covers it, x = 1 does not.
        Gathered east = new Gathered();
        int eastBefore = east.fingerprint();
        byte[] outside = east.sky[2][1][1].clone();
        // Cell (1, 0, 0): index 1, the high nibble of byte 0 - outside the x = 0 plane.
        outside[0] ^= 0x50;
        east.sky[2][1][1] = outside;
        assertEquals(eastBefore, east.fingerprint(),
                "a nibble outside the neighbour strip must not change the fingerprint");
        byte[] inside = east.sky[2][1][1].clone();
        // Cell (0, 0, 0): index 0, the low nibble of byte 0 - inside the plane.
        inside[0] ^= 0x05;
        east.sky[2][1][1] = inside;
        assertNotEquals(eastBefore, east.fingerprint(),
                "a nibble inside the neighbour strip must change the fingerprint");
    }

    // ------------------------------------------------------------------
    // The oracle: the documented chain, composed independently.
    // ------------------------------------------------------------------

    private static int oracle(Gathered g) {
        if (!g.chunkPresent[1][1]) {
            return 0;
        }
        int hash = 1;
        for (int sy = 0; sy < 3; sy++) {
            if (!g.storagePresent[1][1][sy]) {
                hash = hash * 31 + 7;
                continue;
            }
            hash = hash * 31 + part(g.sky[1][1][sy]);
            hash = hash * 31 + part(g.block[1][1][sy]);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                hash = hash * 31 + oracleNeighbor(g, dx, dz);
            }
        }
        return hash;
    }

    private static int oracleNeighbor(Gathered g, int dx, int dz) {
        int cx = dx + 1;
        int cz = dz + 1;
        if (!g.chunkPresent[cx][cz]) {
            return 11;
        }
        int x0 = dx < 0 ? 15 : 0;
        int x1 = dx > 0 ? 0 : 15;
        int z0 = dz < 0 ? 15 : 0;
        int z1 = dz > 0 ? 0 : 15;
        int hash = 1;
        boolean anyAbsent = false;
        for (int sy = 0; sy < 3; sy++) {
            if (!g.storagePresent[cx][cz][sy]) {
                hash = hash * 31 + 7;
                anyAbsent = true;
                continue;
            }
            hash = hash * 31 + stripPart(g.sky[cx][cz][sy], x0, x1, z0, z1);
            hash = hash * 31 + stripPart(g.block[cx][cz][sy], x0, x1, z0, z1);
        }
        if (anyAbsent) {
            int heightHash = 1;
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    heightHash = heightHash * 31 + HEIGHTS.height(cx, cz, x, z);
                }
            }
            hash = hash * 31 + heightHash;
        }
        return hash;
    }

    private static int part(byte[] data) {
        return data == null ? 3 : FacetTerrainDriver.fingerprintWords(data);
    }

    private static int stripPart(byte[] data, int x0, int x1, int z0, int z1) {
        return data == null ? 3 : FacetTerrainDriver.stripHash(data, x0, x1, z0, z1);
    }
}
