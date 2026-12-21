package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * The {@code texture.}/{@code flip.} two-arg prefixed families
 * matched exact-case only, so {@code TEXTURE.deferred.mysampler}
 * and {@code FLIP.composite.colortex0} were dropped as unknown
 * keys while {@code BLEND.composite} already parses in any case.
 * The known prefix tokens now fold case; stage/pass/sampler/
 * buffer names and values keep theirs.
 */
class ShaderPropertiesUppercaseTextureFlipContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseTextureAndFlipPrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                TEXTURE.deferred.MySampler=/tex.png
                Flip.composite.colortex0=false
                FLIP.composite1.colortex1=TRUE
                """);
        assertEquals(1, p.getCustomTexturePatching().size());
        assertTrue(p.getCustomTexturePatching().keySet().toString().contains("MySampler"),
                "sampler name keeps its case: " + p.getCustomTexturePatching().keySet());
        assertFalse(p.getCustomTexturePatching().keySet().toString().contains("mysampler"));
        assertEquals(false, p.getExplicitFlips().get("composite").getBoolean("colortex0"));
        assertEquals(true, p.getExplicitFlips().get("composite1").getBoolean("colortex1"));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void namesKeepCaseAndLaterLineWins(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                flip.Composite.ColorTex0=true
                FLIP.Composite.ColorTex0=false
                """);
        assertEquals(false, p.getExplicitFlips().get("Composite").getBoolean("ColorTex0"),
                "later alternate spelling wins like a duplicate");
        assertFalse(p.getExplicitFlips().containsKey("composite"), "pass names keep their case");
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalMalformedAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                texture.deferred.canonical=/canon.png
                flip.composite.colortex0=true
                TEXTURE.deferred
                FLIP.composite.colortex1=maybe
                textur.deferred.nope=/nope.png
                flp.composite.colortex2=true
                """);
        assertEquals(1, p.getCustomTexturePatching().size(),
                "only the canonical texture directive lands");
        assertEquals(true, p.getExplicitFlips().get("composite").getBoolean("colortex0"));
        assertFalse(p.getExplicitFlips().get("composite").containsKey("colortex1"),
                "an invalid flip value still stores nothing");
        assertEquals(List.of("textur.deferred.nope", "flp.composite.colortex2"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown");
    }
}
