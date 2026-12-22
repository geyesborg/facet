package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.OptionAnnotatedSource;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

/**
 * Depth nearest filtering answers to {@code shadowtex<i>Nearest} and
 * {@code shadow<i>MinMagNearest}, and the colour side answers to
 * {@code shadowColor<i>MinMagNearest} beside its Nearest spelling. The
 * remaining combination, {@code shadowtex<i>MinMagNearest}, was silently
 * ignored (and rejected as a configurable option), so a pack declaring it
 * kept linear filtering for that depth sampler.
 */
class ShadowtexMinMagNearestAliasContractTest {

    private static PackShadowDirectives feed(Path tempDir, String... programSources) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties properties = new ShaderProperties("", new ShaderPackOptions(graph, Map.of()),
                List.of(), () -> false);
        PackShadowDirectives shadow = new PackShadowDirectives(properties);
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);
        for (String source : programSources) {
            holder.processCommentDirectives(source);
            for (ConstDirectiveParser.ConstDirective directive : ConstDirectiveParser.findDirectives(source)) {
                holder.processDirective(directive);
            }
        }
        return shadow;
    }

    @Test
    void shadowtexMinMagNearestMarksItsSampler(@TempDir Path dir) {
        PackShadowDirectives shadow = feed(dir,
                "const bool shadowtex1MinMagNearest = true;\n");

        assertFalse(shadow.getDepthSamplingSettings().get(0).getNearest());
        assertTrue(shadow.getDepthSamplingSettings().get(1).getNearest());
    }

    @Test
    void existingNearestSpellingsAreUnchanged(@TempDir Path dir) {
        PackShadowDirectives shadow = feed(dir,
                "const bool shadow0MinMagNearest = true;\n"
                        + "const bool shadowtex1Nearest = true;\n");

        assertTrue(shadow.getDepthSamplingSettings().get(0).getNearest());
        assertTrue(shadow.getDepthSamplingSettings().get(1).getNearest());
    }

    @Test
    void shadowtexMinMagNearestNamesAreConfigurableOptions() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool shadowtex0MinMagNearest = true;",
                "const bool shadowtex1MinMagNearest = false;"));

        assertEquals(2, source.getBooleanOptions().size());
        assertTrue(source.getDiagnostics().isEmpty(), source.getDiagnostics().toString());
    }
}
