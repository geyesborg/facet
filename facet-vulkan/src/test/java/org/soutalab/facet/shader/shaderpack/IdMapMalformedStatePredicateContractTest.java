package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.TagEntry;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A block state segment or a tag predicate that is not {@code key=value} used to
 * be skipped, so {@code minecraft:stone:facing=} mapped every state of stone and
 * {@code %minecraft:logs:axis} mapped every member of the tag. The entry is now
 * refused ({@link IllegalArgumentException}); {@code IdMap} already catches that
 * per entry, logs it and keeps the rest of the line and the file.
 */
class IdMapMalformedStatePredicateContractTest {

    @Test
    void malformedStateSegmentIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:facing="));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:=north"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stone:facing=north,broken="));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("stone:facing="));
    }

    @Test
    void malformedTagPredicateIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%minecraft:logs:axis"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%minecraft:logs:axis="));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:axis=y:too=many=parts"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%logs:axis=y:broken"));
    }

    @Test
    void validFormsAreUnchanged() {
        BlockEntry stone = BlockEntry.parse("minecraft:stone:variant=granite,facing=north");
        assertEquals(new NamespacedId("minecraft", "stone"), stone.getId());
        assertEquals(Map.of("variant", "granite", "facing", "north"), stone.getStateProperties());
        assertEquals(new NamespacedId("minecraft", "dirt"), BlockEntry.parse("minecraft:dirt").getId());
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "y")),
                TagEntry.parse("%forge:logs:axis=y"));
    }

    @Test
    void idMapDropsOnlyTheBadEntryAndKeepsTheRestOfTheFile(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=minecraft:stone:facing= minecraft:dirt %minecraft:logs:axis %forge:ores:kind=iron
                block.101=minecraft:gravel
                """, StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        List<BlockEntry> line100 = idMap.getBlockProperties().get(100);
        assertEquals(1, line100.size(), "only the well-formed block entry of the line survives");
        assertEquals(new NamespacedId("minecraft", "dirt"), line100.get(0).getId());
        assertEquals(List.of(new TagEntry(new NamespacedId("forge", "ores"), Map.of("kind", "iron"))),
                idMap.getTagEntries().get(100), "the malformed tag is gone, the valid tag stays");
        assertTrue(idMap.getBlockProperties().containsKey(101), "the next line is unaffected");
    }
}
