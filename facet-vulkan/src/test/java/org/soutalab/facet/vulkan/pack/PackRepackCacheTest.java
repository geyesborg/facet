/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PackRepackCacheTest {

    private static List<PackVertexRepack.Attribute> cloudsAttrs() {
        return List.of(
                new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0),
                new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT, 1),
                new PackVertexRepack.Attribute("iris_MultiTexCoord0", 2, PackVertexRepack.Scalar.FLOAT, 2),
                new PackVertexRepack.Attribute("iris_Normal", 3, PackVertexRepack.Scalar.FLOAT, 4),
                new PackVertexRepack.Attribute("mc_midTexCoord", 2, PackVertexRepack.Scalar.FLOAT, 5),
                new PackVertexRepack.Attribute("at_tangent", 4, PackVertexRepack.Scalar.FLOAT, 13)
        );
    }

    @Test
    void intraFrameHitDeduplicatesIdenticalDrawsAndClearsNextFrame() {
        try (PackRepackCache cache = new PackRepackCache(null, null, 2)) {
            byte[] src1 = new byte[28 * 120];
            for (int i = 0; i < src1.length; i++) src1[i] = (byte) (i * 31 + 7);
            byte[] src2 = src1.clone();
            var attrs = cloudsAttrs();
            var c = new PackVertexRepack.DrawConstants(new float[]{1, 1, 1, 1}, null, new float[]{240, 240});

            cache.beginFrame();
            var k1 = cache.buildKey(src1, 8, PackVertexRepack.GL_QUADS, -1, c, attrs);
            assertNull(cache.lookup(k1));
            cache.recordIntraFrame(k1, 0x1000L, 64L, 180);

            var k2 = cache.buildKey(src2, 8, PackVertexRepack.GL_QUADS, -1, c, attrs);
            var hit = cache.lookup(k2);
            assertNotNull(hit);
            assertEquals(0x1000L, hit.buffer());
            assertEquals(64L, hit.offset());
            assertEquals(180, hit.vertexCount());
            assertFalse(hit.persistent());
            assertEquals(1L, cache.intraFrameHits());

            // Next frame resets intra-frame cache.
            cache.beginFrame();
            assertNull(cache.lookup(k2));
        }
    }

    @Test
    void singleBitDifferenceOutsideSampledRegionsNeverFalseHits() {
        try (PackRepackCache cache = new PackRepackCache(null, null, 2)) {
            byte[] src1 = new byte[4096];
            for (int i = 0; i < src1.length; i++) src1[i] = (byte) (i * 13);
            byte[] src2 = src1.clone();
            // Flip a single bit at index 200 (between head 64B and mid 2048B) -> identical fastHash!
            src2[200] ^= 0x01;
            var attrs = cloudsAttrs();

            cache.beginFrame();
            var k1 = cache.buildKey(src1, 8, PackVertexRepack.GL_QUADS, -1, PackVertexRepack.DrawConstants.NONE, attrs);
            var k2 = cache.buildKey(src2, 8, PackVertexRepack.GL_QUADS, -1, PackVertexRepack.DrawConstants.NONE, attrs);
            assertEquals(k1.fastHash, k2.fastHash, "test requires same fastHash to verify full-byte guard");
            assertNotEquals(k1, k2);

            cache.recordIntraFrame(k1, 0x2000L, 0L, 100);
            assertNull(cache.lookup(k2), "full byte comparison must reject colliding hash");
        }
    }

    @Test
    void metadataDifferencesProduceDistinctKeys() {
        try (PackRepackCache cache = new PackRepackCache(null, null, 2)) {
            byte[] src = new byte[28 * 16];
            var attrs = cloudsAttrs();
            var c1 = new PackVertexRepack.DrawConstants(new float[]{1, 1, 1, 1}, null, new float[]{240, 240});
            var c2 = new PackVertexRepack.DrawConstants(new float[]{0.5f, 1, 1, 1}, null, new float[]{240, 240});

            cache.beginFrame();
            var kBase = cache.buildKey(src, 8, PackVertexRepack.GL_QUADS, -1, c1, attrs);
            cache.recordIntraFrame(kBase, 0x3000L, 0L, 24);

            assertNull(cache.lookup(cache.buildKey(src, 8, PackVertexRepack.GL_QUADS, 42, c1, attrs)));
            assertNull(cache.lookup(cache.buildKey(src, 8, PackVertexRepack.GL_TRIANGLES, -1, c1, attrs)));
            assertNull(cache.lookup(cache.buildKey(src, 8, PackVertexRepack.GL_QUADS, -1, c2, attrs)));
            assertNull(cache.lookup(cache.buildKey(src, 4, PackVertexRepack.GL_QUADS, -1, c1, attrs)));
            assertNotNull(cache.lookup(cache.buildKey(src.clone(), 8, PackVertexRepack.GL_QUADS, -1, c1, attrs)));
        }
    }
}
