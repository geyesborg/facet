package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The {@code program.}/{@code customTexture.} prefixed families matched
 * exact-case only, so {@code PROGRAM.composite.enabled} and
 * {@code CUSTOMTEXTURE.MyTex} were dropped as unknown keys while
 * {@code BLEND.composite} already parses in any case. The known
 * prefix (and {@code .enabled} suffix) tokens now fold case; program
 * and sampler names keep theirs.
 */
class ShaderPropertiesUppercaseProgramCustomTextureContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseProgramAndCustomTexturePrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                PROGRAM.composite.enabled=true
                Program.world0/composite.ENABLED=false
                CUSTOMTEXTURE.MyTex=/tex.png
                CustomTexture.Other=/other.png
                """);
        assertEquals(2, p.getConditionallyEnabledPrograms().size());
        assertEquals("true", p.getConditionallyEnabledPrograms().get("composite"));
        assertEquals("false", p.getConditionallyEnabledPrograms().get("world0/composite"),
                "program name keeps its case and folder");
        assertEquals(2, p.getIrisCustomTextures().size());
        assertTrue(p.getIrisCustomTextures().containsKey("MyTex"), "sampler name keeps its case");
        assertTrue(p.getIrisCustomTextures().containsKey("Other"));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void namesKeepCaseAndAlternateSpellingDuplicates(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                program.Composite.enabled=true
                PROGRAM.composite.enabled=false
                customTexture.MyTex=/tex.png
                CUSTOMTEXTURE.mytex=/other.png
                """);
        assertEquals(2, p.getConditionallyEnabledPrograms().size(),
                "Composite and composite are distinct program names");
        assertEquals(2, p.getIrisCustomTextures().size(), "MyTex and mytex are distinct names");
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalMalformedAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                program.canon.enabled=true
                customTexture.canon=/tex.png
                PROGRAM.bad.foo=true
                PROGRAM..enabled=true
                PROGRAM.a.b.enabled=true
                progra.nope.enabled=true
                customTextur.nope=/tex.png
                """);
        assertEquals(1, p.getConditionallyEnabledPrograms().size(),
                "only the canonical program lands; malformed uppercase keys store nothing");
        assertEquals(1, p.getIrisCustomTextures().size());
        assertEquals(List.of("progra.nope.enabled", "customTextur.nope"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown in file order; malformed program keys are claimed and dropped");
    }
}
