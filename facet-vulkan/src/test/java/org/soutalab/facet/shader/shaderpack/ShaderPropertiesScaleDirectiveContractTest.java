package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ViewportData;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code scale.<program>} is {@code scale} or {@code scale offsetX offsetY}, each 0.0
 * to 1.0. NaN, out-of-range values, two tokens and extra trailing tokens used to be
 * stored (or applied from the first three tokens); they are now log-and-dropped, while
 * 0.0 itself and both valid forms still land.
 */
class ShaderPropertiesScaleDirectiveContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void badFormsAreDroppedAndTheValidOnesLand(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                scale.nan = NaN
                scale.neg = -0.5
                scale.big = 2.0
                scale.extra = 0.5 0.25 0.25 garbage
                scale.two = 0.5 0.25
                scale.offbig = 0.5 0.25 1.5
                scale.inf = Infinity 0.0 0.0
                scale.one = 0.5
                scale.three = 0.5 0.25 0.25
                scale.zero = 0.0
                scale.edge = 1.0 0.0 1.0
                """);
        for (String bad : List.of("nan", "neg", "big", "extra", "two", "offbig", "inf")) {
            assertFalse(p.getViewportScaleOverrides().containsKey(bad), bad + " must be dropped");
        }
        assertEquals(4, p.getViewportScaleOverrides().size());
        assertEquals(new ViewportData(0.5f, 0.0f, 0.0f), p.getViewportScaleOverrides().get("one"));
        assertEquals(new ViewportData(0.5f, 0.25f, 0.25f), p.getViewportScaleOverrides().get("three"));
        assertNotNull(p.getViewportScaleOverrides().get("zero"), "0.0 is in range");
        assertEquals(new ViewportData(1.0f, 0.0f, 1.0f), p.getViewportScaleOverrides().get("edge"));
    }

    @Test
    void runsOfWhitespaceSeparateTheThreeTokens(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "scale.spaced = 0.5  0.25\t0.25\n");
        assertEquals(new ViewportData(0.5f, 0.25f, 0.25f), p.getViewportScaleOverrides().get("spaced"));
    }
}
