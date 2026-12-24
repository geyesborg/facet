package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 97 (#1822): the committed model-mesh registry is keyed by the primitive
 * display-list id, the same table shape {@code ModelGeometryCache} already uses for the
 * renderer's own table. The contract the swap must keep: stamping registers one mesh per
 * list, a displaced mesh's later delete does not unregister its replacement (the old
 * conditional {@code remove(key, value)}), and deleting the registered mesh unregisters
 * it. List ids here are far outside any range the live paths allocate, and both meshes
 * are deleted again at the end so the static registry returns to its baseline.
 */
class VulkanDynamicMeshCommittedPrimitiveTableContractTest {

    private static final int LIST = 1_900_000_097;

    @Test
    void displacedMeshDeleteDoesNotUnregisterReplacement() throws Exception {
        int baseline = VulkanDynamicMesh.committed();
        VulkanDynamicMesh first = mesh();
        VulkanDynamicMesh second = mesh();
        try {
            first.stamp(LIST, 1);
            assertEquals(baseline + 1, VulkanDynamicMesh.committed(),
                    "premise: stamping registers the mesh");
            assertTrue(VulkanDynamicMesh.describeMesh(LIST).contains("committed=true"),
                    "premise: the registry answers for the stamped list");
            assertTrue(VulkanDynamicMesh.verifyModelMeshes().contains(LIST + ":meshGeneration=1"),
                    "the registry iteration still walks the stamped entry");

            // Mark the first mesh retired so the displacement stamp does not try to retire
            // it through a GPU queue this test does not have; the registry half is what is
            // under test.
            setField(first, "retired", Boolean.TRUE);
            second.stamp(LIST, 2);
            assertEquals(baseline + 1, VulkanDynamicMesh.committed(),
                    "one committed mesh per list: the replacement takes the same slot");

            first.delete();
            assertEquals(baseline + 1, VulkanDynamicMesh.committed(),
                    "deleting the displaced mesh must not unregister its replacement");
            assertTrue(VulkanDynamicMesh.describeMesh(LIST).contains("meshGeneration=2"),
                    "the replacement is still the registered mesh");

            second.delete();
            assertEquals(baseline, VulkanDynamicMesh.committed(),
                    "deleting the registered mesh unregisters it");
            assertTrue(VulkanDynamicMesh.describeMesh(LIST).contains("committed=false"));
        } finally {
            first.delete();
            second.delete();
        }
    }

    /** An unstamped mesh's shape: no buffers, owner fields at their constructor values. */
    private static VulkanDynamicMesh mesh() throws Exception {
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        setField(mesh, "ownerList", Integer.valueOf(-1));
        return mesh;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = VulkanDynamicMesh.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
