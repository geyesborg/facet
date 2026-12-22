package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * An NBT bracket with no predicate in it used to flush nothing, so
 * {@code minecraft:stick[=16]} and {@code minecraft:stick[]} registered as
 * the plain item mapping for every stick — the opposite of the narrowing
 * the author wrote, and unlike the neighbouring malformed meta/state/tag
 * forms, which refuse the entry. The entry is now refused; IdMap logs and
 * drops only it.
 */
class IdMapEmptyNbtBracketContractTest {

    @Test
    void emptyNbtFormsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stick[]"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stick[=16]"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stick[,nbt.ench]"));
        assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse("minecraft:stick[nbt.ench,]"));
    }

    @Test
    void validNbtFormsAreUnchanged() {
        assertTrue(BlockEntry.parse("minecraft:stick[nbt.ench.0.id=16]").hasNbtProperties());
        assertTrue(BlockEntry.parse("minecraft:stick[nbt.ench]").hasNbtProperties());
        assertFalse(BlockEntry.parse("minecraft:stick").hasNbtProperties());
    }

    @Test
    void idMapDropsOnlyTheBadEntry(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.7=minecraft:stick
                item.5=minecraft:stick[=16] minecraft:apple
                """, StandardCharsets.UTF_8);

        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));

        assertEquals(7, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "stick")),
                "the malformed conditional entry does not claim every stick");
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")),
                "the well-formed entry on the same line survives");
    }
}
