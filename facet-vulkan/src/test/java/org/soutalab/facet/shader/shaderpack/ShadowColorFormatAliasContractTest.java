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
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

/**
 * The capital-C {@code shadowColor<i>} spelling is the same buffer as
 * {@code shadowcolor<i>}: the mipmap and nearest seats accept both, but the
 * format/clear/clear-colour seat registered only the lowercase spelling, so
 * {@code shadowColor0Format} / {@code Clear} / {@code ClearColor} were
 * silently ignored while {@code shadowColor0Mipmap} landed.
 */
class ShadowColorFormatAliasContractTest {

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
    void capitalCFormatClearAndClearColorLand(@TempDir Path dir) {
        PackShadowDirectives shadow = feed(dir,
                "const int shadowColor0Format = RGBA32F;\n"
                        + "const bool shadowColor0Clear = false;\n"
                        + "const vec4 shadowColor1ClearColor = vec4(0.25, 0.5, 0.75, 1.0);\n");

        assertEquals(InternalTextureFormat.RGBA32F,
                shadow.getColorSamplingSettings().get(0).getFormat());
        assertFalse(shadow.getColorSamplingSettings().get(0).getClear());
        assertEquals(0.25f, shadow.getColorSamplingSettings().get(1).getClearColor().x);
        assertEquals(0.75f, shadow.getColorSamplingSettings().get(1).getClearColor().z);
    }

    @Test
    void canonicalSpellingIsUnchangedAndLastDeclarationWins(@TempDir Path dir) {
        PackShadowDirectives shadow = feed(dir,
                "const int shadowcolor2Format = RGBA16F;\n"
                        + "const bool shadowcolor2Clear = false;\n");
        assertEquals(InternalTextureFormat.RGBA16F,
                shadow.getColorSamplingSettings().get(2).getFormat());
        assertFalse(shadow.getColorSamplingSettings().get(2).getClear());

        PackShadowDirectives both = feed(dir,
                "const int shadowcolor0Format = RGBA16F;\n"
                        + "const int shadowColor0Format = RGBA32F;\n"
                        + "const bool shadowColor0Clear = false;\n"
                        + "const bool shadowcolor0Clear = true;\n");
        assertEquals(InternalTextureFormat.RGBA32F,
                both.getColorSamplingSettings().get(0).getFormat());
        assertTrue(both.getColorSamplingSettings().get(0).getClear());
    }
}
