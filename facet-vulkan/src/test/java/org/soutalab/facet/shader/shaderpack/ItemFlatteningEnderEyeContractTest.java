package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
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
 * {@code ItemFlatteningMap} had no row for the modern {@code ender_eye}
 * item name: the held item was {@code eye_of_ender} in 1.12.2 and was
 * renamed with the flattening, so a pack naming {@code ender_eye} in
 * {@code item.properties} registered it by identity and the held eye
 * reported no material id. {@code eye_of_ender} is the modern entity
 * name, which is {@code EntityFlatteningMap}'s seat, not the item's.
 */
class ItemFlatteningEnderEyeContractTest {

    private static IdMap idMap(Path tempDir, String itemProperties) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), itemProperties,
                StandardCharsets.UTF_8);
        return new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static int itemId(IdMap idMap, String name) {
        return idMap.getItemIdMap().getInt(new NamespacedId("minecraft", name));
    }

    @Test
    void enderEyeResolvesToLegacyEyeOfEnder(@TempDir Path tempDir) throws IOException {
        IdMap idMap = idMap(tempDir, "item.10043=minecraft:ender_eye\n");

        assertEquals(10043, itemId(idMap, "eye_of_ender"));
        // The pearl kept its name in both eras; naming the eye must
        // not claim it.
        assertEquals(-1, itemId(idMap, "ender_pearl"));
    }

    @Test
    void explicitLegacyEyeEntryWinsOverRename(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10043=minecraft:ender_eye\n"
                        + "item.10044=minecraft:eye_of_ender\n");

        assertEquals(10044, itemId(idMap, "eye_of_ender"));
    }
}
