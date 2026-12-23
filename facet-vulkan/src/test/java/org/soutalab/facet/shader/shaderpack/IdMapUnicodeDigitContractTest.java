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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins ASCII-only digits in {@code block.}/{@code item.}/
 * {@code entity.} material ids: {@code Integer.parseInt} also accepts
 * Unicode decimal digits, so a Properties-escaped Arabic-Indic or
 * fullwidth spelling installed as the canonical id (and a signed
 * Unicode zero slipped past the signed-zero refusal as id 0) instead
 * of dropping as garbled like any other mistyped id. Plain
 * {@code block.0}, leading zeros and the deliberate {@code block.+100}
 * alternate spelling keep working.
 */
class IdMapUnicodeDigitContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void unicodeDigitIdsAreRefused(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.\\u0661\\u0660\\u0660=minecraft:stone
                block.\\uff11\\uff10\\uff11=minecraft:dirt
                block.-\\u0660=minecraft:gravel
                block.102=minecraft:sand
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.+\\u0667=minecraft:apple
                item.5=minecraft:golden_apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.\\u0967\\u0966\\u0966=minecraft:zombie
                entity.7=minecraft:skeleton
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertFalse(idMap.getBlockProperties().containsKey(100));
        assertFalse(idMap.getBlockProperties().containsKey(101));
        assertFalse(idMap.getBlockProperties().containsKey(0));
        assertTrue(idMap.getBlockProperties().containsKey(102));
        assertFalse(idMap.getItemIdMap().containsKey(new NamespacedId("minecraft", "apple")));
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "golden_apple")));
        assertFalse(idMap.getEntityIdMap().containsKey(new NamespacedId("minecraft", "zombie")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "skeleton")));
    }

    @Test
    void asciiSpellingsAreUnchanged(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.0=minecraft:stone
                block.0101=minecraft:dirt
                block.+102=minecraft:gravel
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"),
                "item.0=minecraft:apple\n", StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertTrue(idMap.getBlockProperties().containsKey(0));
        assertTrue(idMap.getBlockProperties().containsKey(101));
        assertTrue(idMap.getBlockProperties().containsKey(102));
        assertEquals(0, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
    }
}
