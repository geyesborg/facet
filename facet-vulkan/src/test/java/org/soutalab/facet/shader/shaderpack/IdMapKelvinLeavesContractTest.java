package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A Kelvin-sign leaves token used to trigger the modded extra-leaves
 * widening: {@code IdMap.mentionsVanillaLeaves} lower-cased each
 * {@code block.properties} value token with {@code String.toLowerCase},
 * which folds the Kelvin sign (U+212A) to {@code k}, so
 * {@code minecraf\\u212a:leaves} (the {@code Properties} escape form)
 * widened as if it named {@code minecraft:leaves} instead of missing
 * like any other non-ASCII spelling. ASCII-only lowercasing in that
 * seat; ASCII any-case spellings still widen and {@code leaves2}
 * still does not.
 */
class IdMapKelvinLeavesContractTest {

    private static final NamespacedId MODDED_LEAVES = new NamespacedId("example", "modded_leaves");

    @AfterEach
    void resetExtraLeaves() {
        IdMap.setExtraLeavesSupplier(null);
    }

    private static IdMap load(Path tempDir, String blockProperties) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), blockProperties,
                StandardCharsets.ISO_8859_1);
        IdMap.setExtraLeavesSupplier(() -> List.of(MODDED_LEAVES));
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static List<NamespacedId> ids(IdMap idMap, int blockId) {
        return idMap.getBlockProperties().get(blockId).stream().map(entry -> entry.getId()).toList();
    }

    @Test
    void kelvinLeavesTokenDoesNotWiden(@TempDir Path tempDir) throws IOException {
        IdMap idMap = load(tempDir, "block.100=minecraf\\u212a:leaves\n");

        assertEquals(List.of(new NamespacedId("minecraf\u212a", "leaves")), ids(idMap, 100));
    }

    @Test
    void asciiAnyCaseLeavesStillWidens(@TempDir Path tempDir) throws IOException {
        IdMap idMap = load(tempDir,
                "block.100=Minecraft:Leaves\nblock.101=leaves\nblock.102=:leaves\n");

        assertEquals(List.of(new NamespacedId("minecraft", "leaves"), MODDED_LEAVES), ids(idMap, 100));
        assertEquals(List.of(new NamespacedId("minecraft", "leaves"), MODDED_LEAVES), ids(idMap, 101));
        assertEquals(List.of(new NamespacedId("minecraft", "leaves"), MODDED_LEAVES), ids(idMap, 102));
    }

    @Test
    void leaves2StillDoesNotWiden(@TempDir Path tempDir) throws IOException {
        IdMap idMap = load(tempDir, "block.100=minecraft:leaves2\n");

        assertEquals(List.of(new NamespacedId("minecraft", "leaves2")), ids(idMap, 100));
    }
}
