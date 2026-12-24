package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code Result.refusals} iterates in the alphabetical scan order the
 * refusals were found in. The scanner built that order in a
 * {@code LinkedHashMap} (candidates are sorted before the scan) and then
 * stored {@code Map.copyOf(refusals)}, whose iteration order is
 * unspecified and varies per run -- so the caller's
 * one-warning-per-refusal log lines came out scrambled against the scan
 * order and against {@code skipped}, which keeps it, and two reloads of
 * one pack warned in different orders. Every case runs the production
 * scanner and judges by what it returns.
 */
class McPatcherRefusalsScanOrderContractTest {

    private static final String REFUSED =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\ndamage=abc\n";
    private static final String VALID =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\ndamage=100-\n";
    private static final String DIR = "assets/minecraft/optifine/cit/";

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        Map<String, byte[]> pack = new LinkedHashMap<>();
        files.forEach((name, text) ->
                pack.put(DIR + name + ".properties", text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void refusalsIterateInAlphabeticalScanOrder() throws IOException {
        // Twelve refused rules, handed over in reverse alphabetical order,
        // with one valid rule sorting between them: refusals must come
        // back in scan (alphabetical) order, the valid rule must not
        // appear, and skipped must agree entry for entry.
        List<String> names = List.of(
                "a01", "b02", "c03", "d04", "e05", "f06",
                "g07", "h08", "i09", "j10", "k11", "z12");
        Map<String, String> files = new LinkedHashMap<>();
        for (int i = names.size() - 1; i >= 0; i--) {
            files.put(names.get(i), REFUSED);
        }
        files.put("f06ok", VALID);

        McPatcherPackScanner.Result result = scan(files);

        List<String> expected = new ArrayList<>();
        for (String name : names) {
            expected.add(DIR + name + ".properties");
        }
        assertEquals(expected, List.copyOf(result.refusals().keySet()),
                "refusals iterate in alphabetical scan order");
        assertEquals(expected, result.skipped(),
                "skipped and refusals name the same paths in the same order");
        assertEquals(1, result.index().citRules().size(), "the valid rule still installs");
        for (String path : expected) {
            assertTrue(result.refusals().get(path).contains("damage="),
                    path + " keeps its refusal reason: " + result.refusals().get(path));
        }
    }

    @Test
    void refusalsStayUnmodifiableAndEmptyWhenNothingIsRefused() throws IOException {
        McPatcherPackScanner.Result refused = scan(Map.of("only", REFUSED));
        assertEquals(List.of(DIR + "only.properties"),
                List.copyOf(refused.refusals().keySet()));
        assertThrows(UnsupportedOperationException.class,
                () -> refused.refusals().put(DIR + "x.properties", "no"),
                "the ordered copy is still unmodifiable, as Map.copyOf was");

        McPatcherPackScanner.Result clean = scan(Map.of("ok", VALID));
        assertTrue(clean.refusals().isEmpty(), "no refusals, no entries");
        assertTrue(clean.skipped().isEmpty(), "nothing skipped either");
    }
}
