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
 * A UTF-8 BOM (Windows editors and PowerShell's utf8 encoding write one)
 * at the start of block/item/entity.properties glued itself to the first
 * key when read as ISO-8859-1, so that entry was silently dead, while
 * shaders/dimension.properties already strip it in
 * {@code ShaderPack.readProperties}. The id-map files strip it the same
 * way; a BOM before a leading conditional directive is a directive again.
 */
class IdMapBomPropertiesContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static void writeBom(Path file, String contents) throws IOException {
        byte[] body = contents.getBytes(StandardCharsets.ISO_8859_1);
        byte[] bytes = new byte[body.length + 3];
        bytes[0] = (byte) 0xEF;
        bytes[1] = (byte) 0xBB;
        bytes[2] = (byte) 0xBF;
        System.arraycopy(body, 0, bytes, 3, body.length);
        Files.write(file, bytes);
    }

    @Test
    void bomFirstEntryMapsInEveryIdFile(@TempDir Path tempDir) throws IOException {
        writeBom(tempDir.resolve("block.properties"), "block.100=minecraft:stone\nblock.101=minecraft:dirt\n");
        writeBom(tempDir.resolve("item.properties"), "item.5=minecraft:apple\n");
        writeBom(tempDir.resolve("entity.properties"), "entity.7=minecraft:pig\n");

        IdMap idMap = load(tempDir);

        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
        assertEquals(List.of(new NamespacedId("minecraft", "dirt")),
                idMap.getBlockProperties().get(101).stream().map(entry -> entry.getId()).toList());
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "pig")));
    }

    @Test
    void bomBeforeLeadingDirectiveStillPreprocesses(@TempDir Path tempDir) throws IOException {
        writeBom(tempDir.resolve("block.properties"),
                "#ifdef MC_VERSION\nblock.100=minecraft:stone\n#endif\n");

        IdMap idMap = load(tempDir);

        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
    }

    @Test
    void bomOnlyAndPlainFilesAreUnchanged(@TempDir Path tempDir) throws IOException {
        writeBom(tempDir.resolve("block.properties"), "");
        Files.writeString(tempDir.resolve("item.properties"), "item.5=minecraft:apple\n",
                StandardCharsets.ISO_8859_1);

        IdMap idMap = load(tempDir);

        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
    }
}
