package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Colored Lux integration seat pins (q-facet-v041-0062): the coloured-light
 * seat cannot be exercised without a live device and Lux installed, so its
 * implemented form is pinned here - the FacetBackend contract, the adapter's
 * owned copy, and the merge into the Lane 1 frame preparation's light list
 * (the grid seat Facet's own dynamic lights feed). A future edit that drops
 * the merge or reroutes the seat through the GL converter fails here.
 */
class LuxColoredLightSeatContractTest {

    @Test
    void backendDeclaresTheColoredLightSeat() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FacetBackend.java"));
        assertTrue(source.contains("default void facet$setColoredLightSources(float[] packed, int count)"),
                "the backend contract carries the coloured-light seat as a default method");
    }

    @Test
    void adapterCopiesPublishesAndMergesThemInPrepareFrame() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java"));
        assertTrue(source.contains("public void facet$setColoredLightSources(float[] packed, int count)"),
                "the adapter overrides the seat");
        assertTrue(source.contains("System.arraycopy(packed, 0, this.coloredLightSources, 0, floats);"),
                "the adapter keeps an owned copy, never the caller's array");
        assertTrue(source.contains("int coloredCount = this.coloredLightCount;"),
                "the frame preparation reads the seat");
        assertTrue(source.contains("colored[base + 4], colored[base + 5], colored[base + 6], colored[base + 7]"),
                "the merge maps record offsets 4..7 to the PointLight colour and intensity");
        assertTrue(source.contains("lights.add(new org.soutalab.facet.vulkan.terrain.lane1.LightGridBuilder.PointLight("),
                "the merge builds grid PointLights");
        assertTrue(source.contains("colored[base], colored[base + 1], colored[base + 2], radius,"),
                "the merge passes world position and radius (offset 3) to the PointLight");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
