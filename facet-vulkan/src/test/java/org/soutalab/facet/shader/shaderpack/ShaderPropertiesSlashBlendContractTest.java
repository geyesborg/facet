package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A slash-edged blend pass (blend./composite, blend.composite/,
 * and the per-buffer blend./composite.colortex0 /
 * blend.composite/.colortex0, whose program segment is
 * slash-edged) stored a phantom blend override no program lookup
 * can match, while scale./size.buffer./alphaTest./indirect.
 * already refuse slash-edged names via the shared helper and
 * blend. only refused empty. Plain, dimension-qualified,
 * per-buffer and any-case forms are unchanged.
 */
class ShaderPropertiesSlashBlendContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashEdgedBlendNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "blend./composite=off\n"
                        + "blend.composite/=off\n"
                        + "blend./composite.colortex0=off\n"
                        + "blend.composite/.colortex0=off\n"
                        + "blend.composite=off\n");

        assertEquals(1, properties.getBlendModeOverrides().size(),
                "only the plain blend pass lands");
        assertEquals(0, properties.getBufferBlendOverrides().size(),
                "slash-edged per-buffer programs land nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainQualifiedPerBufferAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "blend.composite=off\n"
                        + "blend.world0/composite=off\n"
                        + "blend.composite.colortex0=off\n"
                        + "blend.world0/composite.colortex0=off\n"
                        + "BLEND.deferred=off\n");

        assertEquals(3, properties.getBlendModeOverrides().size(),
                "plain, dimension-qualified and any-case blend forms land");
        assertEquals(2, properties.getBufferBlendOverrides().size(),
                "per-buffer and dimension-qualified per-buffer blend forms land");
    }
}
