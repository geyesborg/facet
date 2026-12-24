package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CompiledShaderPack}'s compact constructor froze its three table
 * components with {@code Map.copyOf} only. That copies the outer map, so the
 * inner binding lists and compute SPIR-V word arrays stayed the producer's
 * live objects: mutating a producer list or array after construction rewrote
 * the compiled pack, and a reader handed a list or array by an accessor
 * could rewrite it for every other reader. The binding lists are now frozen
 * with {@code List.copyOf} per entry and the word arrays cloned per entry,
 * with the {@code computeModules()} accessor deep-copying per call because
 * an {@code int[]} cannot be frozen in place. {@code IndirectPointer} is an
 * immutable record, so its map keeps the plain outer copy.
 * <p>
 * The behavioural tests drive the freeze helpers the constructor and the
 * accessor call; the source pin holds the constructor and accessor to those
 * helpers (constructing a whole pack needs six heavy components, so the
 * wiring is pinned structurally - AGENTS.md structural-pin label).
 */
class CompiledShaderPackFrozenTablesContractTest {

    private static NamedDescriptorBinding binding(String name, int slot) {
        return new NamedDescriptorBinding(name, slot,
                DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER);
    }

    private static String compiledShaderPack() throws IOException {
        Path[] candidates = {
                Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/CompiledShaderPack.java"),
                Paths.get("src/main/java/org/soutalab/facet/shader/compiler/CompiledShaderPack.java"),
                Paths.get("../facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/CompiledShaderPack.java"),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    @Test
    void constructorAndAccessorRouteThroughTheFreezeHelpers() throws IOException {
        String source = compiledShaderPack();
        assertEquals(1, source.split("namedBindings = freezeNamedBindings\\(namedBindings\\);", -1).length - 1,
                "the compact constructor must deep-freeze the binding lists");
        assertEquals(1, source.split("computeModules = freezeComputeModules\\(computeModules\\);", -1).length - 1,
                "the compact constructor must clone the compute word arrays");
        assertEquals(1, source.split("return freezeComputeModules\\(computeModules\\);", -1).length - 1,
                "the computeModules accessor must hand out a deep copy, never the stored arrays");
        assertEquals(0, source.split("Map\\.copyOf\\(namedBindings\\)", -1).length - 1,
                "the outer-only copy of namedBindings must not come back");
        assertEquals(0, source.split("Map\\.copyOf\\(computeModules\\)", -1).length - 1,
                "the outer-only copy of computeModules must not come back");
    }

    @Test
    void producerBindingListMutationDoesNotRewriteTheFrozenTable() {
        List<NamedDescriptorBinding> producer = new ArrayList<>(
                List.of(binding("colortex0", 0), binding("shadowtex0", 1)));
        Map<String, List<NamedDescriptorBinding>> table = new LinkedHashMap<>();
        table.put("composite", producer);
        table.put("final", new ArrayList<>(List.of(binding("colortex1", 0))));

        Map<String, List<NamedDescriptorBinding>> frozen =
                CompiledShaderPack.freezeNamedBindings(table);
        producer.clear();
        producer.add(binding("depthtex0", 7));
        table.put("shadow", new ArrayList<>());

        assertEquals(List.of(binding("colortex0", 0), binding("shadowtex0", 1)),
                frozen.get("composite"));
        assertEquals(List.of(binding("colortex1", 0)), frozen.get("final"));
        assertEquals(2, frozen.size());
        assertNotSame(producer, frozen.get("composite"));
    }

    @Test
    void frozenBindingListsAndOuterMapRefuseMutation() {
        Map<String, List<NamedDescriptorBinding>> frozen = CompiledShaderPack.freezeNamedBindings(
                Map.of("composite", new ArrayList<>(List.of(binding("colortex0", 0)))));
        assertThrows(UnsupportedOperationException.class,
                () -> frozen.get("composite").add(binding("shadowtex0", 1)));
        assertThrows(UnsupportedOperationException.class,
                () -> frozen.put("final", List.of()));
        assertTrue(CompiledShaderPack.freezeNamedBindings(null).isEmpty(),
                "null still reads as the empty table");
        Map<String, List<NamedDescriptorBinding>> nullList = new LinkedHashMap<>();
        nullList.put("composite", null);
        assertThrows(NullPointerException.class,
                () -> CompiledShaderPack.freezeNamedBindings(nullList),
                "a null list is rejected, as Map.copyOf rejected a null value");
        List<NamedDescriptorBinding> nullElement = new ArrayList<>();
        nullElement.add(null);
        assertThrows(NullPointerException.class,
                () -> CompiledShaderPack.freezeNamedBindings(Map.of("composite", nullElement)));
    }

    @Test
    void producerWordArrayMutationDoesNotRewriteTheFrozenTable() {
        int[] producer = {0x07230203, 0x00010000, 42};
        Map<String, int[]> table = new LinkedHashMap<>();
        table.put("setup", producer);
        table.put("setup1", new int[]{7, 8});

        Map<String, int[]> frozen = CompiledShaderPack.freezeComputeModules(table);
        producer[2] = -1;
        table.put("shadowcomp", new int[]{1});

        assertArrayEquals(new int[]{0x07230203, 0x00010000, 42}, frozen.get("setup"));
        assertArrayEquals(new int[]{7, 8}, frozen.get("setup1"));
        assertEquals(2, frozen.size());
        assertNotSame(producer, frozen.get("setup"));
    }

    @Test
    void handedOutWordArraysAreCopiesNotTheStoredOnes() {
        // The accessor deep-copies the stored table per call; simulate two
        // readers by freezing the stored table twice.
        Map<String, int[]> stored = CompiledShaderPack.freezeComputeModules(
                Map.of("setup", new int[]{1, 2, 3}));
        Map<String, int[]> firstReader = CompiledShaderPack.freezeComputeModules(stored);
        Map<String, int[]> secondReader = CompiledShaderPack.freezeComputeModules(stored);
        firstReader.get("setup")[0] = 99;

        assertArrayEquals(new int[]{1, 2, 3}, stored.get("setup"));
        assertArrayEquals(new int[]{1, 2, 3}, secondReader.get("setup"));
        assertNotSame(firstReader.get("setup"), secondReader.get("setup"));
        assertThrows(UnsupportedOperationException.class,
                () -> firstReader.put("setup1", new int[0]));
        assertTrue(CompiledShaderPack.freezeComputeModules(null).isEmpty(),
                "null still reads as the empty table");
        Map<String, int[]> nullWords = new LinkedHashMap<>();
        nullWords.put("setup", null);
        assertThrows(NullPointerException.class,
                () -> CompiledShaderPack.freezeComputeModules(nullWords),
                "a null word array is rejected, as Map.copyOf rejected a null value");
        assertEquals("[1, 2, 3]", Arrays.toString(secondReader.get("setup")));
    }
}
