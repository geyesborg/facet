package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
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
 * An identifier list value splits on whitespace between identifiers, not
 * inside an NBT bracket: a quoted display name with a space
 * ({@code [nbt.display.Name='My Stick']}) or a space after the predicate
 * comma was cut into bogus fragments, so the conditional item/entity id
 * never matched. Plain and double-quoted identifiers split as before.
 */
class IdMapBracketSpaceListContractTest {

    private static BlockRenderingSettings settings(Path tempDir, Map<String, String> files)
            throws IOException {
        for (var file : files.entrySet()) {
            Files.writeString(tempDir.resolve(file.getKey()), file.getValue(),
                    StandardCharsets.UTF_8);
        }
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void spacesInsideBracketsStayInTheIdentifier() {
        assertEquals(List.of("minecraft:stick[nbt.display.Name='My Stick']", "minecraft:stone"),
                IdMap.parseIdentifierList(
                        "minecraft:stick[nbt.display.Name='My Stick'] minecraft:stone",
                        "item.properties", "item.5"));
        assertEquals(List.of("minecraft:stick[nbt.a=1, nbt.b=2]", "minecraft:stone"),
                IdMap.parseIdentifierList(
                        "minecraft:stick[nbt.a=1, nbt.b=2] minecraft:stone",
                        "item.properties", "item.5"));
    }

    @Test
    void quotedNameWithSpaceMatchesEndToEnd(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("item.properties", """
                item.5=minecraft:stick[nbt.display.Name='My Stick']
                item.7=minecraft:stick
                """));

        assertEquals(5, settings.resolveItemId(id("stick"),
                Map.of("display.Name", "My Stick")::get));
        assertEquals(7, settings.resolveItemId(id("stick"),
                Map.of("display.Name", "Other Stick")::get));
    }

    @Test
    void plainAndQuotedIdentifiersSplitAsBefore() {
        assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
                IdMap.parseIdentifierList("minecraft:stone minecraft:dirt",
                        "block.properties", "block.1"));
        assertEquals(List.of("minecraft:stone block", "minecraft:dirt"),
                IdMap.parseIdentifierList("\"minecraft:stone block\" minecraft:dirt",
                        "block.properties", "block.1"));
    }
}
