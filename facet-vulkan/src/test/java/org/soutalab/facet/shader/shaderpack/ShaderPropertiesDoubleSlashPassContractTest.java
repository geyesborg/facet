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
 * A double-slash pass/program name (scale.world0//composite,
 * program.world0//composite.enabled, flip.world0//composite.colortex0)
 * stored a key with an empty dimension segment no lookup can match,
 * while slash-edged names already refuse and world0/composite is the
 * legit dimension-qualified form. Plain and dimension-qualified forms
 * are unchanged.
 */
class ShaderPropertiesDoubleSlashPassContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void doubleSlashPassNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.world0//composite = 0.5\n"
                        + "size.buffer.world0//colortex0 = 0.5 1.0\n"
                        + "alphaTest.world0//composite = GREATER 0.1\n"
                        + "blend.world0//composite = off\n"
                        + "indirect.world0//composite = 2 16\n"
                        + "program.world0//composite.enabled = true\n"
                        + "flip.world0//composite.colortex0 = true\n");

        assertEquals(0, properties.getViewportScaleOverrides().size(), "double-slash scale lands nothing");
        assertEquals(0, properties.getTextureScaleOverrides().size(), "double-slash size.buffer lands nothing");
        assertEquals(0, properties.getAlphaTestOverrides().size(), "double-slash alphaTest lands nothing");
        assertEquals(0, properties.getBlendModeOverrides().size(), "double-slash blend lands nothing");
        assertEquals(0, properties.getIndirectPointers().size(), "double-slash indirect lands nothing");
        assertEquals(0, properties.getConditionallyEnabledPrograms().size(), "double-slash program lands nothing");
        assertEquals(0, properties.getExplicitFlips().size(), "double-slash flip lands nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainAndDimensionQualifiedFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.world0/composite = 0.5\n"
                        + "SCALE.composite = 0.5\n"
                        + "program.world0/composite.enabled = true\n"
                        + "flip.world0/composite.colortex0 = true\n"
                        + "blend.world0/composite = off\n");

        assertEquals(2, properties.getViewportScaleOverrides().size(),
                "dimension-qualified and any-case plain scale forms land");
        assertEquals(1, properties.getConditionallyEnabledPrograms().size(),
                "dimension-qualified program form lands");
        assertEquals(1, properties.getExplicitFlips().size(), "dimension-qualified flip form lands");
        assertEquals(1, properties.getBlendModeOverrides().size(), "dimension-qualified blend form lands");
    }
}
