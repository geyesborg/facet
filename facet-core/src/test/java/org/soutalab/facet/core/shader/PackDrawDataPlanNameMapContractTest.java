package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The plan-name lookup behind {@link PackDrawData#field(String)} and
 * {@link PackDrawData#isDrawField(String)}: built by a plain loop over
 * {@link PackDrawData#FIELDS} instead of a stream collector, so every field
 * resolves to itself by its plan name, nothing else resolves, and the
 * whole-table header carries one define per field in record order. A
 * duplicate plan name in the table would refuse class initialisation, so
 * the table's names are pinned distinct here.
 */
class PackDrawDataPlanNameMapContractTest {

    @Test
    void everyFieldResolvesToItselfByPlanName() {
        Set<String> seen = new HashSet<>();
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            assertTrue(seen.add(field.planName()),
                    "duplicate plan name " + field.planName());
            assertSame(field, PackDrawData.field(field.planName()),
                    field.planName() + " does not resolve to its own field");
            assertTrue(PackDrawData.isDrawField(field.planName()),
                    field.planName() + " is not a draw field");
        }
        assertEquals(PackDrawData.FIELDS.size(), seen.size());
    }

    @Test
    void unknownAndNullNamesResolveToNothing() {
        for (String name : new String[]{"", "iris_ModelView", "entitycolor",
                "renderstage", "facetDrawIndex", "mv"}) {
            assertNull(PackDrawData.field(name), name + " resolved to a field");
            assertFalse(PackDrawData.isDrawField(name),
                    name + " became a draw field");
        }
        assertNull(PackDrawData.field(null));
        assertFalse(PackDrawData.isDrawField(null));
    }

    @Test
    void theWholeTableHeaderDefinesEveryFieldInRecordOrder() {
        String header = PackDrawData.headerGlsl();
        int previous = -1;
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            int at = header.indexOf("#define " + field.planName()
                    + " facetDrawData[facetDrawIndex]." + field.member());
            assertTrue(at > previous,
                    "define for " + field.planName() + " is missing or out of order");
            previous = at;
        }
        Set<String> all = new HashSet<>();
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            all.add(field.planName());
        }
        assertEquals(header, PackDrawData.headerGlsl(all),
                "the whole-table header differs from the all-names header");
    }

    @Test
    void aRestrictedHeaderDefinesOnlyTheNamedFields() {
        String header = PackDrawData.headerGlsl(Set.of("entityColor", "renderStage"));
        assertTrue(header.contains("#define entityColor"
                + " facetDrawData[facetDrawIndex].overlay"));
        assertTrue(header.contains("#define renderStage"
                + " facetDrawData[facetDrawIndex].renderStage"));
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            if (!field.planName().equals("entityColor")
                    && !field.planName().equals("renderStage")) {
                assertFalse(header.contains("#define " + field.planName() + " "),
                        field.planName() + " was defined despite the restriction");
            }
        }
        assertFalse(PackDrawData.headerGlsl(Set.of()).contains("#define "),
                "an empty restriction still defined a field");
    }
}
