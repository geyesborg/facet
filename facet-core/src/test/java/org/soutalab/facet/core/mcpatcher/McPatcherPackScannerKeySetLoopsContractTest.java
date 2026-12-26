package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code McPatcherPackScanner} walked three property key sets with
 * stream pipelines at pack load: the CIT-global report's sorted key
 * list, the unimplemented-CTM-key refusal list ({@code name} /
 * {@code ctm.*} in any case, sorted), and the emissive declared
 * suffix clean-keys check (every key {@code suffix.emissive} in
 * ASCII case). All three are now plain loops through
 * {@code sortedKeys} / {@code unimplementedCtmKeys} /
 * {@code onlySuffixEmissiveKeys}; members, order, predicates and the
 * empty-file rulings are unchanged.
 */
class McPatcherPackScannerKeySetLoopsContractTest {

    @Test
    void sortedKeysKeepsNaturalOrderAndMembers() {
        assertEquals(List.of("cap", "fade", "method", "useGlint"),
                McPatcherPackScanner.sortedKeys(Set.of("method", "useGlint", "cap", "fade")));
        // Natural String order, exactly as Stream.sorted() ruled:
        // capitals before lowercase, no case folding.
        assertEquals(List.of("B", "a", "b"),
                McPatcherPackScanner.sortedKeys(Set.of("b", "a", "B")));
        assertEquals(List.of(), McPatcherPackScanner.sortedKeys(Set.of()));
        assertEquals(List.of("only"),
                McPatcherPackScanner.sortedKeys(Set.of("only")));
    }

    @Test
    void unimplementedCtmKeysKeepsPredicateAndOrder() {
        assertEquals(List.of("CTM.weight", "Name", "ctm.tile", "name"),
                McPatcherPackScanner.unimplementedCtmKeys(Set.of(
                        "tiles", "name", "ctm.tile", "method", "Name", "CTM.weight")));
        // Prefix, not substring: a key merely containing ctm. or
        // ending in name does not qualify, and bare ctm has no dot.
        assertEquals(List.of(),
                McPatcherPackScanner.unimplementedCtmKeys(Set.of(
                        "xctm.tile", "filename", "ctm", "names", "tiles")));
        assertEquals(List.of(),
                McPatcherPackScanner.unimplementedCtmKeys(Set.of()));
    }

    @Test
    void onlySuffixEmissiveKeysKeepsAsciiRuling() {
        assertTrue(McPatcherPackScanner.onlySuffixEmissiveKeys(Set.of()));
        assertTrue(McPatcherPackScanner.onlySuffixEmissiveKeys(
                Set.of("suffix.emissive")));
        assertTrue(McPatcherPackScanner.onlySuffixEmissiveKeys(
                Set.of("SUFFIX.EMISSIVE")));
        assertFalse(McPatcherPackScanner.onlySuffixEmissiveKeys(
                Set.of("suffix.emissive", "other")));
        assertFalse(McPatcherPackScanner.onlySuffixEmissiveKeys(
                Set.of("suffix.emissive2")));
        // ASCII-only, as before: a dotless-i spelling stays unknown
        // config, not a clean key.
        assertFalse(McPatcherPackScanner.onlySuffixEmissiveKeys(
                Set.of("suffix.em\u0131ss\u0131ve")));
    }
}
