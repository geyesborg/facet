package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The three pack-source factories took their table/root argument
 * unchecked: {@code ofDirectory(null)} built a source that only blew
 * up unnamed on first use, and {@code ofZip(null)} / {@code ofMap(null)}
 * (or a null path key) died as an unnamed NPE. Each argument is now
 * refused by name at construction; a null byte value in {@code ofMap}
 * stays legal and reads as absent, as pinned before.
 */
class PackResourceSourceFrozenEntryContractTest {

    @Test
    void nullFactoryArgumentsAreRefusedByName() {
        assertEquals("root", assertThrows(NullPointerException.class,
                () -> PackResourceSource.ofDirectory(null)).getMessage());
        assertEquals("zipPath", assertThrows(NullPointerException.class,
                () -> PackResourceSource.ofZip(null)).getMessage());
        assertEquals("files", assertThrows(NullPointerException.class,
                () -> PackResourceSource.ofMap(null)).getMessage());
        Map<String, byte[]> nullKey = new HashMap<>();
        nullKey.put(null, new byte[0]);
        assertEquals("files key", assertThrows(NullPointerException.class,
                () -> PackResourceSource.ofMap(nullKey)).getMessage());
    }

    @Test
    void ordinaryMapStillWorksAndNullValueReadsAbsent() throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put("pack.mcmeta", "{}".getBytes(StandardCharsets.UTF_8));
        files.put("absent.properties", null);
        PackResourceSource source = PackResourceSource.ofMap(files);
        assertEquals(List.of("absent.properties", "pack.mcmeta"), source.paths());
        assertNull(source.read("absent.properties"));
        assertEquals("{}", new String(source.read("pack.mcmeta"), StandardCharsets.UTF_8));
    }
}
