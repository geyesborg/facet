package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * Fixed known {@code shaders.properties} directive keys are ASCII
 * words recognised in any ASCII case, but {@code isKnownKey} matched
 * with {@code equalsIgnoreCase} and the
 * {@code screen.<name>.columns} affixes with
 * {@code regionMatches(ignoreCase)}, which also fold Unicode case:
 * a long-s {@code cloudſ=off} / {@code ſcreen.columns=3} /
 * {@code screen.Sub.columnſ=2} or dotless-i
 * {@code partıcles.ordering=after} installed as the known directive
 * instead of warning as an unknown key like other mistyped keys.
 * ASCII spellings in any case keep applying.
 */
class ShaderPropertiesKnownKeyUnicodeCaseFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeFoldScalarKeysStayUnknown(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "cloud\u017f=off\n"
                        + "part\u0131cles.ordering=after\n"
                        + "\u017fun=false\n"
                        + "\u017fliders=BloomStrength\n");
        assertEquals(CloudSetting.DEFAULT, p.getCloudSetting());
        assertEquals(Optional.empty(), p.getParticleRenderingSettings());
        assertEquals(OptionalBoolean.DEFAULT, p.getSun());
        assertEquals(List.of(), p.getSliderOptions());
        assertEquals(
                List.of("cloud\u017f", "part\u0131cles.ordering", "\u017fun", "\u017fliders"),
                p.getUnknownKeys());
    }

    @Test
    void unicodeFoldScreenColumnKeysDoNotInstall(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "\u017fcreen.columns=3\n"
                        + "screen.Sub.column\u017f=2\n");
        assertEquals(Optional.empty(), p.getMainScreenColumnCount());
        assertTrue(p.getSubScreenColumnCount().isEmpty());
        // No unknownKeys assertion for the long-s key here: the
        // screen. prefixed-list handler still claims it on this
        // base (its Unicode fold is the separate #4161 seat), so
        // it is handled-but-not-a-column-count, not unknown.
    }

    @Test
    void asciiKeysInAnyCaseStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                CLOUDS=off
                Particles.Ordering=after
                SUN=false
                SCREEN.COLUMNS=3
                Screen.Sub.COLUMNS=2
                """);
        assertEquals(CloudSetting.OFF, p.getCloudSetting());
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER), p.getParticleRenderingSettings());
        assertEquals(OptionalBoolean.FALSE, p.getSun());
        assertEquals(Optional.of(3), p.getMainScreenColumnCount());
        assertEquals(Map.of("Sub", 2), p.getSubScreenColumnCount());
        assertEquals(List.of(), p.getUnknownKeys());
    }
}
