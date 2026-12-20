package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemPackScanner;

/**
 * Executes {@link FacetCem#skippedWarnOnce} - the dedupe behind the reload-time
 * "Rejected invalid CEM .jem" warning. A rejected .jem is named once per JVM: a
 * resource reload rescans the same broken pack and must not warn again, while a
 * different rejection still warns.
 */
class FacetCemSkippedWarnOnceContractTest {

    private static CemPackScanner.SkippedModel skippedModel(String name, String reason) {
        return new CemPackScanner.SkippedModel(
                "assets/minecraft/optifine/cem/" + name + ".jem", reason);
    }

    @Test
    void eachRejectionWarnsOnceAcrossReloads() {
        List<CemPackScanner.SkippedModel> entries = List.of(
                skippedModel("warnonce", "Field 'scale' must be a finite number, got 1.0E39"));

        List<String> first = FacetCem.skippedWarnOnce(entries);
        assertEquals(1, first.size());
        assertTrue(first.get(0).contains("warnonce.jem"), first.get(0));
        assertTrue(first.get(0).contains("'scale'"), first.get(0));

        assertTrue(FacetCem.skippedWarnOnce(entries).isEmpty(),
                "the same model and reason must not warn again on the next reload");

        List<String> other = FacetCem.skippedWarnOnce(List.of(
                skippedModel("warnonce",
                        "Field 'textureSize' must be a number inside the int range, got 1.0E20")));
        assertEquals(1, other.size(),
                "a different rejection for the same model still warns once");
    }
}
