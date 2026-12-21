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
 * The {@code image.}/{@code bufferObject.} prefixed families matched
 * exact-case only, so {@code IMAGE.MyImage} and
 * {@code BUFFEROBJECT.0} were dropped as unknown keys while
 * {@code BLEND.composite} already parses in any case. The known
 * prefix tokens now fold case; image names, indexes and values
 * keep theirs.
 */
class ShaderPropertiesUppercaseImageBufferObjectContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseImageAndBufferObjectPrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                IMAGE.MyImage=mySampler rgba rgba16f float false false 64 64
                Image.Other=otherSampler rgba rgba16f float false true 0.5 0.5
                BUFFEROBJECT.0=4096
                BufferObject.1=8192 true 0.5 0.25
                """);
        assertEquals(2, p.getCustomImages().size());
        assertTrue(p.getCustomImages().containsKey("MyImage"), "image name keeps its case");
        assertTrue(p.getCustomImages().containsKey("Other"));
        assertEquals(2, p.getBufferObjects().size());
        assertTrue(p.getBufferObjects().containsKey(0));
        assertTrue(p.getBufferObjects().containsKey(1));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void imageNamesKeepCaseAndAlternateSpellingDuplicates(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                image.MyImage=mySampler rgba rgba16f float false false 64 64
                IMAGE.myimage=otherSampler rgba rgba16f float false false 32 32
                BUFFEROBJECT.0=4096
                """);
        assertEquals(2, p.getCustomImages().size(), "MyImage and myimage are distinct names");
        assertEquals(1, p.getBufferObjects().size());
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalInvalidAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                image.canon=canonSampler rgba rgba16f float false false 64 64
                bufferObject.2=1024
                IMAGE.bad=badSampler rgba rgba16f float false false 0 64
                BUFFEROBJECT.9=4096
                BUFFEROBJECT.x=4096
                imag.nope=nopeSampler rgba rgba16f float false false 64 64
                bufferObjec.3=4096
                """);
        assertEquals(1, p.getCustomImages().size(),
                "only the canonical image lands; invalid dimensions store nothing");
        assertEquals(1, p.getBufferObjects().size(),
                "only the canonical buffer object lands; reserved/non-numeric indexes store nothing");
        assertEquals(List.of("imag.nope", "bufferObjec.3"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown");
    }
}
