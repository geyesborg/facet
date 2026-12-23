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
 * The {@code profile.}/{@code profile2.}/{@code screen.} prefixes in
 * {@code shaders.properties} are ASCII words recognised in any ASCII
 * case, but the prefixed-list handler matched them with
 * {@code regionMatches(ignoreCase)}, which also folds Unicode case:
 * a dotless-i {@code profıle.High} / {@code profıle2.High} or long-s
 * {@code ſcreen.Sub} installed as the known profile/sub-screen list
 * instead of warning as an unknown key like other mistyped keys.
 * ASCII spellings in any case keep applying.
 */
class ShaderPropertiesPrefixedListUnicodeCaseFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeFoldPrefixesStayUnknown(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "prof\u0131le.High=BloomStrength\n"
                        + "prof\u0131le2.High=BloomStrength\n"
                        + "\u017fcreen.Sub=BloomStrength\n");
        assertTrue(p.getProfiles().isEmpty());
        assertTrue(p.getProfiles2().isEmpty());
        assertTrue(p.getSubScreenOptions().isEmpty());
        assertEquals(
                List.of("prof\u0131le.High", "prof\u0131le2.High", "\u017fcreen.Sub"),
                p.getUnknownKeys());
    }

    @Test
    void asciiPrefixesInAnyCaseStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                PROFILE.High=BloomStrength
                Profile2.Low=ShadowQuality
                SCREEN.Sub=BloomStrength
                """);
        assertEquals(Map.of("High", List.of("BloomStrength")), p.getProfiles());
        assertEquals(Map.of("Low", List.of("ShadowQuality")), p.getProfiles2());
        assertEquals(Map.of("Sub", List.of("BloomStrength")), p.getSubScreenOptions());
        assertEquals(List.of(), p.getUnknownKeys());
    }
}
