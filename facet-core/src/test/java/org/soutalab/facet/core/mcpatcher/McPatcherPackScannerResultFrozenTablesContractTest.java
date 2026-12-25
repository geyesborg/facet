package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for {@link McPatcherPackScanner.Result}'s frozen tables.
 * <p>
 * The scanner built its result from frozen tables (the refusals copy keeping
 * alphabetical scan order for the caller's one-warning-per-refusal log
 * lines), but the public record retained the caller's {@code skipped},
 * {@code refusals} and {@code unsupported} tables and handed them back out
 * through its accessors. A caller keeping a source table, or any holder
 * reaching one through an accessor, could add, remove or reorder a skipped
 * path, refusal or unsupported feature after construction. The compact
 * constructor now freezes every table in the order it was built in.
 */
class McPatcherPackScannerResultFrozenTablesContractTest {

    private static McPatcherPackIndex emptyIndex() {
        return new McPatcherPackIndex(List.of(), List.of(), List.of());
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheResult() {
        List<String> skipped = new ArrayList<>(List.of(
                "assets/minecraft/optifine/ctm/a.properties",
                "assets/minecraft/optifine/ctm/b.properties"));
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("assets/minecraft/optifine/ctm/a.properties", "unsupported method");
        refusals.put("assets/minecraft/optifine/ctm/b.properties", "unparseable tiles");
        List<String> unsupported = new ArrayList<>(List.of("optifine: connectTiles"));

        McPatcherPackScanner.Result result =
                new McPatcherPackScanner.Result(emptyIndex(), skipped, refusals, unsupported);
        int hash = result.hashCode();

        skipped.clear();
        skipped.add("assets/minecraft/optifine/ctm/z.properties");
        refusals.clear();
        refusals.put("assets/minecraft/optifine/ctm/z.properties", "later");
        unsupported.clear();

        assertEquals(List.of(
                "assets/minecraft/optifine/ctm/a.properties",
                "assets/minecraft/optifine/ctm/b.properties"), result.skipped());
        assertEquals(List.of(
                "assets/minecraft/optifine/ctm/a.properties",
                "assets/minecraft/optifine/ctm/b.properties"),
                List.copyOf(result.refusals().keySet()));
        assertEquals("unsupported method",
                result.refusals().get("assets/minecraft/optifine/ctm/a.properties"));
        assertEquals(List.of("optifine: connectTiles"), result.unsupported());
        assertEquals(hash, result.hashCode());
    }

    @Test
    void accessorTablesRefuseWrites() {
        McPatcherPackScanner.Result result = new McPatcherPackScanner.Result(
                emptyIndex(),
                new ArrayList<>(List.of("assets/minecraft/optifine/ctm/a.properties")),
                new LinkedHashMap<>(Map.of(
                        "assets/minecraft/optifine/ctm/a.properties", "unsupported method")),
                new ArrayList<>(List.of("optifine: connectTiles")));

        assertThrows(UnsupportedOperationException.class, () -> result.skipped().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> result.skipped().add("assets/minecraft/optifine/ctm/z.properties"));
        assertThrows(UnsupportedOperationException.class, () -> result.refusals().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> result.refusals().put(
                        "assets/minecraft/optifine/ctm/z.properties", "later"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.refusals().remove("assets/minecraft/optifine/ctm/a.properties"));
        assertThrows(UnsupportedOperationException.class, () -> result.unsupported().clear());
        assertEquals(1, result.skipped().size());
        assertEquals(1, result.refusals().size());
        assertEquals(1, result.unsupported().size());
    }

    @Test
    void refusalsKeepTheOrderTheTableWasBuiltIn() {
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("assets/minecraft/optifine/ctm/c.properties", "third");
        refusals.put("assets/minecraft/optifine/ctm/a.properties", "first");
        refusals.put("assets/minecraft/optifine/ctm/b.properties", "second");

        McPatcherPackScanner.Result result = new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), refusals, List.of());

        assertEquals(List.of(
                "assets/minecraft/optifine/ctm/c.properties",
                "assets/minecraft/optifine/ctm/a.properties",
                "assets/minecraft/optifine/ctm/b.properties"),
                List.copyOf(result.refusals().keySet()));
    }

    @Test
    void twoArgumentConstructorFreezesTheSameWay() {
        List<String> skipped = new ArrayList<>(
                List.of("assets/minecraft/optifine/ctm/a.properties"));
        McPatcherPackScanner.Result result =
                new McPatcherPackScanner.Result(emptyIndex(), skipped);
        skipped.clear();

        assertEquals(List.of("assets/minecraft/optifine/ctm/a.properties"), result.skipped());
        assertTrue(result.refusals().isEmpty());
        assertTrue(result.unsupported().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> result.refusals().put(
                        "assets/minecraft/optifine/ctm/a.properties", "later"));
    }

    @Test
    void nullIndexTablesAndEntriesAreRefusedAtConstruction() {
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                null, List.of(), Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), null, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), null, List.of()));
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), Map.of(), null));

        List<String> nullSkipped = new ArrayList<>();
        nullSkipped.add(null);
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), nullSkipped, Map.of(), List.of()));

        Map<String, String> nullReason = new LinkedHashMap<>();
        nullReason.put("assets/minecraft/optifine/ctm/a.properties", null);
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), nullReason, List.of()));

        Map<String, String> nullPath = new LinkedHashMap<>();
        nullPath.put(null, "unsupported method");
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), nullPath, List.of()));

        List<String> nullUnsupported = new ArrayList<>();
        nullUnsupported.add(null);
        assertThrows(NullPointerException.class, () -> new McPatcherPackScanner.Result(
                emptyIndex(), List.of(), Map.of(), nullUnsupported));
    }
}
