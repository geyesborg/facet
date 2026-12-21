/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Equivalence contracts for the prodwave20 allocation levers
 * (q-facet-v040-0779): the DedupKey probe refactor must keep value equality
 * byte-exact, and the NamespacedId hash rewrite must stay bit-identical to
 * the Objects.hash form it replaced.
 */
class ProdWave20LeverContractTest {

    private static PackGpuVertexRepack.DedupKey key(byte[] bytes, float[] color) {
        return new PackGpuVertexRepack.DedupKey(42, bytes.length, 1, 4, 7, -1, 99,
                List.of(new PackVertexRepack.Attribute(
                        "iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0)),
                color, null, null, bytes);
    }

    @Test
    void dedupKeyEqualityStaysByteExact() {
        byte[] bytes = {1, 2, 3, 4};
        var a = key(bytes, new float[]{1f, 0f, 0f, 1f});
        var b = key(bytes.clone(), new float[]{1f, 0f, 0f, 1f});
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals(42, a.hashCode());

        assertNotEquals(a, key(new byte[]{1, 2, 3, 5}, new float[]{1f, 0f, 0f, 1f}));
        assertNotEquals(a, key(bytes.clone(), new float[]{0f, 0f, 0f, 1f}));
        assertNotEquals(a, key(bytes.clone(), null));
    }

    @Test
    void dedupKeyRetentionCopyOwnsItsArrays() {
        byte[] bytes = {9, 8, 7};
        float[] color = {0.5f, 0.5f, 0.5f, 1f};
        var original = key(bytes, color);
        var retained = original.copyForRetention();
        assertTrue(retained.owned());
        assertEquals(original, retained);
        bytes[0] = 1;
        color[0] = 0f;
        // Mutating the borrowed capture arrays must not move the retained key.
        assertNotEquals(original, retained);
        assertEquals(retained, retained.copyForRetention());
    }

    @Test
    void namespacedIdHashMatchesObjectsHash() {
        String[][] cases = {
                {"minecraft", "stone"},
                {"minecraft", "entity/creeper"},
                {"somepack", "block/thing"},
                {"a", ""},
                {"", "b"},
        };
        for (String[] c : cases) {
            NamespacedId id = new NamespacedId(c[0], c[1]);
            // The hash formula is pinned against the stored fields, not the raw
            // constructor arguments: storage normalises (lowercase, empty
            // namespace -> minecraft) since #3067, so the raw spelling of the
            // {"", "b"} case no longer equals the stored one.
            assertEquals(Objects.hash(id.getNamespace(), id.getName()), id.hashCode(),
                    "hash drift for " + c[0] + ":" + c[1]);
            assertEquals(new NamespacedId(c[0], c[1]), id);
        }
    }
}
