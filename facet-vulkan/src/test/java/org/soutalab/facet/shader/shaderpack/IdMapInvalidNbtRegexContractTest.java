package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A pack typo in an NBT {@code regex:}/{@code iregex:} predicate reached
 * {@code String.matches} on the entity/item resolution path, where the
 * {@code PatternSyntaxException} was uncaught — one malformed line in
 * entity.properties crashed rendering instead of simply not matching.
 * The predicate now fails closed, with no per-frame log.
 */
class IdMapInvalidNbtRegexContractTest {

    private static BlockRenderingSettings load(Path tempDir) {
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void invalidRegexPredicateFailsClosed(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.5=minecraft:zombie[nbt.CustomName=regex:(]
                entity.7=minecraft:zombie
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.display.Name=iregex:[a-]
                item.7=minecraft:stick
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = load(tempDir);

        assertEquals(7, settings.resolveEntityId(new NamespacedId("minecraft", "zombie"),
                Map.of("CustomName", "Herald")::get),
                "the malformed regex entry does not match and does not throw");
        assertEquals(7, settings.resolveItemId(new NamespacedId("minecraft", "stick"),
                Map.of("display.Name", "Excalibur")::get));
    }

    @Test
    void validRegexPredicateStillMatches(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.5=minecraft:zombie[nbt.CustomName=regex:Her.*]
                entity.7=minecraft:zombie
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = load(tempDir);

        assertEquals(5, settings.resolveEntityId(new NamespacedId("minecraft", "zombie"),
                Map.of("CustomName", "Herald")::get));
        assertEquals(7, settings.resolveEntityId(new NamespacedId("minecraft", "zombie"),
                Map.of("CustomName", "Villager")::get));
    }
}
