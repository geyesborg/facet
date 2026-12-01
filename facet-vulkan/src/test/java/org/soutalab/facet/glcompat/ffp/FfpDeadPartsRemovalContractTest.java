package org.soutalab.facet.glcompat.ffp;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;

/**
 * Slice 3 of the legacy-zero refactor lane: the FFP package keeps its live
 * machinery (ShaderManager, VAOManager, the shader generators), but five of its
 * classes had no reference anywhere in the tree - no production caller, no test,
 * no resource or string mention, not even each other (re-collated against main
 * 721186432 before removal). This contract pins that they stay gone, and that
 * the surviving neighbours they shared the package with stay resolvable, so a
 * future change cannot silently resurrect the dead parts or break the live
 * ones while removing them. What this does not prove: that no external mod
 * linked against these classes - they were internal conversion parts with no
 * production path inside the engine, which is the reachability that matters
 * here.
 */
final class FfpDeadPartsRemovalContractTest {

    private static final String PACKAGE = "org.soutalab.facet.glcompat.ffp.";

    private static final String[] REMOVED = {
        "CombinedGlint",
        "CubeParams",
        "FfpGlsl",
        "UnitCubeMesh",
        "WeatherQuadMesh",
    };

    private static final String[] SURVIVING = {
        "ShaderManager",
        "VAOManager",
        "Uniforms",
        "VertexShaderGenerator",
        "FragmentShaderGenerator",
        "WeatherParams",
        "ParticleQuadMesh",
    };

    @Test
    void removedFfpPartsDoNotResolve() {
        for (String name : REMOVED) {
            assertThrows(
                    ClassNotFoundException.class,
                    () -> Class.forName(PACKAGE + name, false, getClass().getClassLoader()),
                    name + " must stay removed");
        }
    }

    @Test
    void survivingFfpNeighboursStillResolve() {
        for (String name : SURVIVING) {
            try {
                Class.forName(PACKAGE + name, false, getClass().getClassLoader());
            } catch (ClassNotFoundException e) {
                fail(name + " is live FFP machinery and must stay resolvable", e);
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
