package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code ofMap} copies the caller's map and clones on {@code read()},
 * but the arrays themselves were shared with the caller: mutating a
 * buffer after construction silently rewrote the pack's bytes. The
 * source now clones each array in as well, so it is a snapshot of the
 * pack as handed over.
 */
class PackResourceSourceOfMapCopyContractTest {

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void mutatingCallerArrayAfterConstructionDoesNotRewritePack() throws IOException {
        byte[] glass = bytes("method=ctm\n");
        Map<String, byte[]> files = new HashMap<>();
        files.put("assets/minecraft/mcpatcher/ctm/glass.properties", glass);
        PackResourceSource source = PackResourceSource.ofMap(files);

        glass[0] = 'X';
        files.put("assets/minecraft/mcpatcher/ctm/stone.properties", bytes("method=fixed\n"));
        files.remove("assets/minecraft/mcpatcher/ctm/glass.properties");

        assertEquals(List.of("assets/minecraft/mcpatcher/ctm/glass.properties"),
                source.paths());
        assertArrayEquals(bytes("method=ctm\n"),
                source.read("assets/minecraft/mcpatcher/ctm/glass.properties"));
    }

    @Test
    void mutatingReadResultDoesNotRewritePack() throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(Map.of(
                "pack.mcmeta", bytes("{}")));

        byte[] read = source.read("pack.mcmeta");
        read[0] = '[';

        assertArrayEquals(bytes("{}"), source.read("pack.mcmeta"));
        assertNull(source.read("absent.properties"));
    }

    @Test
    void nullValueStillReadsAsAbsentAndPathsStaySorted() throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put("b.properties", null);
        files.put("a.properties", bytes("a"));
        PackResourceSource source = PackResourceSource.ofMap(files);

        assertEquals(List.of("a.properties", "b.properties"), source.paths());
        assertNull(source.read("b.properties"));
        assertArrayEquals(bytes("a"), source.read("a.properties"));
    }
}
