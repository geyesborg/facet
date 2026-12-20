package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #2236: a per-sampler shadow override must survive a base directive
 * declared after it. {@code ProgramSet} feeds programs in list order (shadow
 * first, composite near-last), so {@code shadowHardwareFiltering1} in
 * shadow.fsh followed by {@code shadowHardwareFiltering} in composite.fsh
 * used to end with the base value on every sampler. These pins drive the
 * production directive holders in both declaration orders for all three
 * base/override pairs.
 */
class PackShadowOverrideOrderContractTest {

    private static PackShadowDirectives feed(Path tempDir, String... programSources) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties properties = new ShaderProperties("", new ShaderPackOptions(graph, Map.of()),
                List.of(), () -> false);
        PackShadowDirectives shadow = new PackShadowDirectives(properties);
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        shadow.acceptDirectives(holder);
        for (String source : programSources) {
            for (ConstDirectiveParser.ConstDirective directive : ConstDirectiveParser.findDirectives(source)) {
                holder.processDirective(directive);
            }
        }
        return shadow;
    }

    @Test
    void hardwareFilteringOverrideSurvivesLaterBase(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowHardwareFiltering1 = false;\n",
                "const bool shadowHardwareFiltering = true;\n");

        assertTrue(shadow.getDepthSamplingSettings().get(0).getHardwareFiltering(),
                "the base value still applies to samplers without an override");
        assertFalse(shadow.getDepthSamplingSettings().get(1).getHardwareFiltering(),
                "the per-sampler override wins over a later base declaration");
        assertTrue(shadow.getDepthSamplingSettings().get(1).isHardwareFilteringSpecified());
    }

    @Test
    void hardwareFilteringOverrideAfterBaseStillWins(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowHardwareFiltering = true;\nconst bool shadowHardwareFiltering1 = false;\n");

        assertTrue(shadow.getDepthSamplingSettings().get(0).getHardwareFiltering());
        assertFalse(shadow.getDepthSamplingSettings().get(1).getHardwareFiltering());
    }

    @Test
    void depthMipmapOverrideSurvivesLaterBase(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowtex1Mipmap = false;\nconst bool shadowtexMipmap = false;\n",
                "const bool generateShadowMipmap = true;\n");

        assertFalse(shadow.getDepthSamplingSettings().get(0).getMipmap(),
                "the legacy shadowtexMipmap alias is a per-sampler override for sampler 0");
        assertFalse(shadow.getDepthSamplingSettings().get(1).getMipmap(),
                "the per-sampler override wins over a later base declaration");
    }

    @Test
    void colorMipmapOverrideSurvivesLaterBase(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowcolor2Mipmap = false;\n",
                "const bool generateShadowColorMipmap = true;\n");

        assertTrue(shadow.getColorSamplingSettings().get(0).getMipmap(),
                "the base value still applies to samplers without an override");
        assertFalse(shadow.getColorSamplingSettings().get(2).getMipmap(),
                "the per-sampler override wins over a later base declaration");
    }

    @Test
    void singularShadowcolorMipmapAliasIsSamplerZeroOverride(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowcolorMipmap = false;\n",
                "const bool generateShadowColorMipmap = true;\n");

        assertFalse(shadow.getColorSamplingSettings().get(0).getMipmap(),
                "the singular alias is a per-sampler override for sampler 0");
        assertTrue(shadow.getColorSamplingSettings().get(1).getMipmap(),
                "the base value still applies to samplers without an override");
    }

    @Test
    void singularShadowColorNearestAliasSetsSamplerZeroOnly(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowColorNearest = true;\n");

        assertTrue(shadow.getColorSamplingSettings().get(0).getNearest(),
                "the singular alias sets sampler 0 nearest filtering");
        assertFalse(shadow.getColorSamplingSettings().get(1).getNearest(),
                "other samplers keep the default filtering");
    }

    @Test
    void baseAloneAndRepeatedBaseStillApply(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowHardwareFiltering = true;\nconst bool generateShadowMipmap = true;\n",
                "const bool shadowHardwareFiltering = false;\n");

        assertFalse(shadow.getDepthSamplingSettings().get(0).getHardwareFiltering(),
                "with no override, the last base declaration wins");
        assertFalse(shadow.getDepthSamplingSettings().get(1).getHardwareFiltering());
        assertTrue(shadow.getDepthSamplingSettings().get(0).getMipmap());
        assertTrue(shadow.getDepthSamplingSettings().get(1).getMipmap());
    }

    @Test
    void laterOverrideReplacesEarlierOverride(@TempDir Path tempDir) {
        PackShadowDirectives shadow = feed(tempDir,
                "const bool shadowHardwareFiltering1 = false;\n",
                "const bool shadowHardwareFiltering = true;\n",
                "const bool shadowHardwareFiltering1 = true;\n");

        assertTrue(shadow.getDepthSamplingSettings().get(1).getHardwareFiltering(),
                "the last per-sampler declaration wins");
    }
}
