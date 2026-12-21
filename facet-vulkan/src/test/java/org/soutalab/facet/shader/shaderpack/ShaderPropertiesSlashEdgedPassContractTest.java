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
 * A leading or trailing slash in a scale. / size.buffer. /
 * alphaTest. / indirect. name (scale./composite,
 * alphaTest.composite/) stored a phantom override key no
 * program or buffer lookup can match, while
 * program.&lt;name&gt;.enabled already refuses a
 * leading/trailing slash and these four handlers already
 * refuse empty and dotted names. Plain and
 * dimension-qualified (world0/composite) forms are unchanged.
 */
class ShaderPropertiesSlashEdgedPassContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashEdgedPassNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale./composite=0.5\n"
                        + "alphaTest.composite/=off\n"
                        + "size.buffer./colortex0=1.0 1.0\n"
                        + "indirect.composite/=0 0\n");

        assertTrue(properties.getViewportScaleOverrides().isEmpty(),
                "slash-edged scale name stores nothing");
        assertTrue(properties.getAlphaTestOverrides().isEmpty(),
                "slash-edged alphaTest name stores nothing");
        assertTrue(properties.getTextureScaleOverrides().isEmpty(),
                "slash-edged size.buffer name stores nothing");
        assertTrue(properties.getIndirectPointers().isEmpty(),
                "slash-edged indirect name stores nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainAndDimensionQualifiedFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.composite=0.5\n"
                        + "scale.world0/composite=0.25\n"
                        + "alphaTest.composite=off\n"
                        + "indirect.composite=0 0\n");

        assertTrue(properties.getViewportScaleOverrides().containsKey("composite"),
                "plain scale form lands");
        assertTrue(properties.getViewportScaleOverrides().containsKey("world0/composite"),
                "dimension-qualified scale form lands");
        assertTrue(properties.getAlphaTestOverrides().containsKey("composite"),
                "plain alphaTest form lands");
        assertTrue(properties.getIndirectPointers().containsKey("composite"),
                "plain indirect form lands");
    }
}
