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
 * {@code ItemFlatteningMap} had no rows for two plain modern item
 * renames, so a pack naming them in {@code item.properties} registered
 * them by identity and the held 1.12.2 items reported no material id:
 * {@code wheat_seeds} was the plain {@code seeds} item (the melon,
 * pumpkin and beetroot seeds already carried their modern names), and
 * {@code popped_chorus_fruit} was {@code chorus_fruit_popped} until
 * the flattening swapped the participle to the front.
 */
class ItemFlatteningWheatSeedChorusContractTest {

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
    void wheatSeedsAndPoppedChorusFruitResolveToLegacyNames(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10043=minecraft:wheat_seeds minecraft:popped_chorus_fruit\n");

        assertEquals(10043, itemId(idMap, "seeds"));
        assertEquals(10043, itemId(idMap, "chorus_fruit_popped"));
        // The other seeds and the unpopped fruit already carried
        // their modern names; naming these two must not claim them,
        // and wheat itself is a different item from its seed.
        assertEquals(-1, itemId(idMap, "melon_seeds"));
        assertEquals(-1, itemId(idMap, "pumpkin_seeds"));
        assertEquals(-1, itemId(idMap, "beetroot_seeds"));
        assertEquals(-1, itemId(idMap, "chorus_fruit"));
        assertEquals(-1, itemId(idMap, "wheat"));
    }
}
