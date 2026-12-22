package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code indirect.<pass>} was parsed and validated by ShaderProperties and
 * read by the compiler from each compute source, but ProgramSet never
 * passed the properties to the compute sources it read, so every pointer
 * was null and the directive silently did nothing. The dimension-qualified
 * spelling wins over the bare one, as for the other per-program directives.
 */
class IndirectDirectiveWiringContractTest {

    @Test
    void indirectPointersReachComputeSources(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Path world0 = shaders.resolve("world0");
        Files.createDirectories(world0);
        Files.writeString(shaders.resolve("shaders.properties"), String.join("\n",
                "indirect.composite = 1 16",
                "indirect.world0/composite_a = 2 32",
                "indirect.composite_a = 3 48",
                ""));
        Files.writeString(world0.resolve("composite.csh"),
                "#version 430\nlayout(local_size_x = 8) in;\nvoid main() {}\n");
        Files.writeString(world0.resolve("composite_a.csh"),
                "#version 430\nlayout(local_size_x = 8) in;\nvoid main() {}\n");
        Files.writeString(world0.resolve("composite_b.csh"),
                "#version 430\nlayout(local_size_x = 8) in;\nvoid main() {}\n");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ComputeSource[] compositeCompute = pack.getProgramSet("minecraft:overworld")
                .getCompositeCompute()[0];

        assertNotNull(compositeCompute[0].getIndirectPointer());
        assertEquals(1, compositeCompute[0].getIndirectPointer().buffer());
        assertEquals(16L, compositeCompute[0].getIndirectPointer().offset());
        // Qualified spelling wins over the bare one for the same pass.
        assertNotNull(compositeCompute[1].getIndirectPointer());
        assertEquals(2, compositeCompute[1].getIndirectPointer().buffer());
        assertEquals(32L, compositeCompute[1].getIndirectPointer().offset());
        assertNull(compositeCompute[2].getIndirectPointer());
    }
}
