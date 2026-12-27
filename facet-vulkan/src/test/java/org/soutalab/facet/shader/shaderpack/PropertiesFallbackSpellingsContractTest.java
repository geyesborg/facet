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
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code IdMap.readProperties} and {@code ShaderPack.readProperties}
 * built every case spelling of a {@code <stem>.properties} name (stem
 * copy, upper-cased stem, three concatenations, a list) before trying
 * the exact name, which is the spelling packs normally ship. The
 * fallback spellings are now built only after the exact name misses.
 * The ruling is unchanged: exact first, then uppercase extension,
 * uppercase stem, both uppercase; only absence falls through, and a
 * name without the extension has no fallback.
 */
class PropertiesFallbackSpellingsContractTest {

    @Test
    void fallbackOrderIsUnchangedInBothReaders() {
        List<String> expected = List.of(
                "block.PROPERTIES", "BLOCK.properties", "BLOCK.PROPERTIES");
        assertEquals(expected, IdMap.propertiesFallbackSpellings("block.properties"));
        assertEquals(expected, ShaderPack.propertiesFallbackSpellings("block.properties"));
        assertEquals(List.of("shaders.PROPERTIES", "SHADERS.properties", "SHADERS.PROPERTIES"),
                ShaderPack.propertiesFallbackSpellings("shaders.properties"));
    }

    @Test
    void degenerateStemsKeepTheOldSpellings() {
        // An already-uppercase stem repeats spellings, exactly as the
        // old list did; the duplicates just miss (or hit) twice.
        List<String> repeated = List.of(
                "BLOCK.PROPERTIES", "BLOCK.properties", "BLOCK.PROPERTIES");
        assertEquals(repeated, IdMap.propertiesFallbackSpellings("BLOCK.properties"));
        assertEquals(repeated, ShaderPack.propertiesFallbackSpellings("BLOCK.properties"));
        assertEquals(List.of(".PROPERTIES", ".properties", ".PROPERTIES"),
                IdMap.propertiesFallbackSpellings(".properties"));
        // The upper-casing is still Locale.ROOT whole-stem, so a
        // sharp s expands the way it did before.
        assertEquals(List.of("straße.PROPERTIES", "STRASSE.properties", "STRASSE.PROPERTIES"),
                ShaderPack.propertiesFallbackSpellings("straße.properties"));
    }

    @Test
    void nameWithoutTheExtensionHasNoFallback() {
        assertEquals(List.of(), IdMap.propertiesFallbackSpellings("notes.txt"));
        assertEquals(List.of(), ShaderPack.propertiesFallbackSpellings("notes.txt"));
        assertEquals(List.of(), ShaderPack.propertiesFallbackSpellings("block.PROPERTIES"));
        assertEquals(List.of(), IdMap.propertiesFallbackSpellings("properties"));
    }

    @Test
    void shaderPackReaderStillFallsThroughOnAbsenceOnly(@TempDir Path tempDir) throws IOException {
        assertNull(ShaderPack.readProperties(tempDir, "shaders.properties"));

        Files.writeString(tempDir.resolve("SHADERS.PROPERTIES"), "both=1\n",
                StandardCharsets.ISO_8859_1);
        assertEquals("both=1\n", ShaderPack.readProperties(tempDir, "shaders.properties"));

        Files.writeString(tempDir.resolve("notes.txt"), "plain=1\n",
                StandardCharsets.ISO_8859_1);
        assertEquals("plain=1\n", ShaderPack.readProperties(tempDir, "notes.txt"));
        assertNull(ShaderPack.readProperties(tempDir, "missing.txt"));
    }

    @Test
    void idMapStillLoadsAnUppercaseStemFile(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("BLOCK.properties"), "block.100=minecraft:stone\n",
                StandardCharsets.ISO_8859_1);

        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));

        assertEquals(List.of(new NamespacedId("minecraft", "stone")),
                idMap.getBlockProperties().get(100).stream().map(entry -> entry.getId()).toList());
    }
}
