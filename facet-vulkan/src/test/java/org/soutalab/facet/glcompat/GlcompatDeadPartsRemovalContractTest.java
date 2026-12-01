package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;

/**
 * Slice 4 of the legacy-zero refactor lane: eight glcompat classes had no
 * reference anywhere in the tree - no production caller, no test, no resource
 * or string mention, not even each other (re-collated against main 721186432
 * before removal). Two of them were the whole of their subpackages
 * ({@code glcompat.loading} and {@code glcompat.context}), which therefore
 * disappear with them. This contract pins that the eight stay gone, and that
 * the live glcompat neighbours around them stay resolvable, so a future
 * change cannot silently resurrect the dead parts or break the live ones
 * while removing them. What this does not prove: that no external mod linked
 * against these classes - they were internal parts with no production path
 * inside the engine, which is the reachability that matters here.
 */
final class GlcompatDeadPartsRemovalContractTest {

    private static final String[] REMOVED = {
        "org.soutalab.facet.glcompat.GLESCaps",
        "org.soutalab.facet.glcompat.backend.BackendOptions",
        "org.soutalab.facet.glcompat.compat.FogHelper",
        "org.soutalab.facet.glcompat.context.NativeContextHandle",
        "org.soutalab.facet.glcompat.hooks.TextureUtilHooks",
        "org.soutalab.facet.glcompat.loading.DependencyVerifier",
        "org.soutalab.facet.glcompat.loading.EcosystemNarrowRules",
        "org.soutalab.facet.glcompat.loading.TransformerNarrower",
    };

    private static final String[] SURVIVING = {
        "org.soutalab.facet.glcompat.gtnh.bytebuf.Checks",
        "org.soutalab.facet.glcompat.backend.DirectGlStateTracker",
        "org.soutalab.facet.glcompat.backend.DirectGlRuntime",
        "org.soutalab.facet.glcompat.compat.FogDistanceModeBridge",
        "org.soutalab.facet.glcompat.hooks.GLSMHooks",
        "org.soutalab.facet.glcompat.hooks.VanillaStateLayer",
    };

    @Test
    void removedGlcompatPartsDoNotResolve() {
        for (String name : REMOVED) {
            assertThrows(
                    ClassNotFoundException.class,
                    () -> Class.forName(name, false, getClass().getClassLoader()),
                    name + " must stay removed");
        }
    }

    @Test
    void survivingGlcompatNeighboursStillResolve() {
        for (String name : SURVIVING) {
            try {
                Class.forName(name, false, getClass().getClassLoader());
            } catch (ClassNotFoundException e) {
                fail(name + " is live glcompat machinery and must stay resolvable", e);
            }
        }
    }

    @Test
    void removedSetAndSurvivingSetAreDisjoint() {
        for (String removed : REMOVED) {
            for (String surviving : SURVIVING) {
                assertTrue(!removed.equals(surviving), removed + " listed in both sets");
            }
        }
    }
}
