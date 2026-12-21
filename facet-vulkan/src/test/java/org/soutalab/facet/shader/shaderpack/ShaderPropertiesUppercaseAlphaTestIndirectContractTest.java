package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.AlphaTestOverride;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code alphaTest.} and {@code indirect.} prefixed families
 * matched exact-case only, so {@code ALPHATEST.composite=off} and
 * {@code INDIRECT.compute=0 0} were dropped as unknown keys while
 * {@code BLEND.} already parses in any case. The known prefix
 * tokens now fold case; pass names keep theirs.
 */
class ShaderPropertiesUppercaseAlphaTestIndirectContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseAlphaTestAndIndirectPrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                ALPHATEST.composite=off
                AlphaTest.deferred=GREATER 0.1
                INDIRECT.compute=0 0
                Indirect.prepare=8 16
                """);
        assertEquals(AlphaTestOverride.OFF, p.getAlphaTestOverrides().get("composite"));
        assertNotNull(p.getAlphaTestOverrides().get("deferred"));
        assertEquals(0, p.getIndirectPointers().get("compute").buffer());
        assertEquals(0L, p.getIndirectPointers().get("compute").offset());
        assertEquals(8, p.getIndirectPointers().get("prepare").buffer());
        assertEquals(16L, p.getIndirectPointers().get("prepare").offset());
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void namesKeepCaseAndLaterLineWins(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                alphaTest.Composite=GREATER 0.1
                ALPHATEST.Composite=off
                INDIRECT.Compute=1 12
                """);
        assertEquals(AlphaTestOverride.OFF, p.getAlphaTestOverrides().get("Composite"),
                "later alternate spelling wins like a duplicate");
        assertFalse(p.getAlphaTestOverrides().containsKey("composite"),
                "pass names keep their case");
        assertEquals(1, p.getIndirectPointers().get("Compute").buffer());
        assertFalse(p.getIndirectPointers().containsKey("compute"),
                "pass names keep their case");
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalInvalidAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                alphaTest.composite=off
                indirect.compute=0 0
                ALPHATEST.bad=GREATER NaN
                INDIRECT.bad=9 0
                alphates.deferred=off
                indirec.prepare=0 0
                """);
        assertEquals(AlphaTestOverride.OFF, p.getAlphaTestOverrides().get("composite"));
        assertEquals(0, p.getIndirectPointers().get("compute").buffer());
        assertFalse(p.getAlphaTestOverrides().containsKey("bad"),
                "a non-finite alpha reference still stores nothing");
        assertFalse(p.getIndirectPointers().containsKey("bad"),
                "a reserved indirect buffer still stores nothing");
        assertEquals(List.of("alphates.deferred", "indirec.prepare"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown");
    }
}
