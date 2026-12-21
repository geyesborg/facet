package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * Program-level {@code alphaTest.<pass>} and {@code blend.<pass>}
 * matched the raw value exact-lowercase {@code off}/{@code false}
 * only, so {@code alphaTest.composite=OFF} or
 * {@code blend.composite=OFF} fell into the multi-token forms,
 * logged an expected-values error and dropped the override, while
 * the single-token neighbours strip and case-fold. The off token
 * is recognised the same way; the function/reference and
 * four-factor forms and garbage handling are unchanged.
 */
class ShaderPropertiesPassOffSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void alphaTestOffAcceptsCaseAndTrailingSpace(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "alphaTest.composite=OFF\nalphaTest.final=False \nalphaTest.gbuffers_terrain=off\t\n");
        assertNotNull(p.getAlphaTestOverrides().get("composite"));
        assertNull(p.getAlphaTestOverrides().get("composite").getAlphaTest());
        assertNotNull(p.getAlphaTestOverrides().get("final"));
        assertNull(p.getAlphaTestOverrides().get("final").getAlphaTest());
        assertNotNull(p.getAlphaTestOverrides().get("gbuffers_terrain"));
        assertNull(p.getAlphaTestOverrides().get("gbuffers_terrain").getAlphaTest());
    }

    @Test
    void blendOffAcceptsCaseAndTrailingSpace(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "blend.composite=OFF\nblend.final=Off \n");
        assertNotNull(p.getBlendModeOverrides().get("composite"));
        assertTrue(p.getBlendModeOverrides().get("composite").isOff());
        assertNotNull(p.getBlendModeOverrides().get("final"));
        assertTrue(p.getBlendModeOverrides().get("final").isOff());
    }

    @Test
    void canonicalFormsAndGarbageAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "alphaTest.composite=off\nblend.composite=off\n"
                        + "alphaTest.final=maybe\nblend.final=maybe\nblend.gbuffers_terrain=false\n");
        assertNull(p.getAlphaTestOverrides().get("composite").getAlphaTest());
        assertTrue(p.getBlendModeOverrides().get("composite").isOff());
        assertFalse(p.getAlphaTestOverrides().containsKey("final"),
                "garbage alphaTest value keeps no override");
        assertFalse(p.getBlendModeOverrides().containsKey("final"),
                "garbage blend value keeps no override");
        assertFalse(p.getBlendModeOverrides().containsKey("gbuffers_terrain"),
                "blend has no false form, only off");
    }
}
