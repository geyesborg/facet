package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PACK-TOGGLES-WIRE-FIX-2026-12-01: the seven pack toggles the census found
 * parsed-but-never-consumed (clouds, vignette, underwaterOverlay,
 * shadowPlayer, particles.ordering, shadow.culling, frustum.culling) - the
 * parse half of the wiring. The yardstick packs' declared values must land
 * on the retained directive fields whole, and the undeclared defaults must
 * be the grammar's: a vanilla feature stays on unless the pack turns it off
 * (the family sun / moon / sky / weather already follow), while the player
 * stays out of the shadow pass unless the pack asks for it.
 */
class PackToggleDirectivesContractTest {

    private static PackDirectives directives(Path tempDir, String properties) throws IOException {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties parsed = new ShaderProperties(properties,
                new ShaderPackOptions(graph, Map.of()), List.of(), () -> false);
        return new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, parsed);
    }

    @Test
    void yardstickDeclarationsLandOnTheRetainedFields(@TempDir Path tempDir) throws IOException {
        // The values BSL and Complementary actually declare between them.
        PackDirectives directives = directives(tempDir, """
                clouds = off
                vignette = false
                underwaterOverlay = false
                shadowPlayer = true
                particles.ordering = mixed
                shadow.culling = reversed
                frustum.culling = false
                """);

        assertEquals(CloudSetting.OFF, directives.getCloudSetting());
        assertFalse(directives.vignette());
        assertFalse(directives.underwaterOverlay());
        assertTrue(directives.getShadowDirectives().shouldRenderPlayer());
        assertEquals(Optional.of(ParticleRenderingSettings.MIXED),
                directives.getParticleRenderingSettings());
        assertTrue(directives.getShadowDirectives().isSafeZoneRequested(),
                "shadow.culling=reversed asks for the unified pass's safe zone");
        assertFalse(directives.shouldUseFrustumCulling());
    }

    @Test
    void shadowCullingValueFormsMapToTheSafeZoneRequest(@TempDir Path tempDir) throws IOException {
        // The grammar folds into one boolean (ruling q-facet-v040-0119):
        // {reversed, safe_zone, false} request the safe zone, {true,
        // undeclared} do not - and every form parses without an error (I-5).
        assertFalse(directives(tempDir, "shadow.culling = true\n")
                .getShadowDirectives().isSafeZoneRequested());
        assertTrue(directives(tempDir, "shadow.culling = false\n")
                .getShadowDirectives().isSafeZoneRequested());
        assertTrue(directives(tempDir, "shadow.culling = reversed\n")
                .getShadowDirectives().isSafeZoneRequested());
        assertTrue(directives(tempDir, "shadow.culling = safe_zone\n")
                .getShadowDirectives().isSafeZoneRequested());
        assertFalse(directives(tempDir, "")
                .getShadowDirectives().isSafeZoneRequested());
        assertTrue(directives(tempDir, "frustum.culling = true\n").shouldUseFrustumCulling());
        assertFalse(directives(tempDir, "frustum.culling = false\n").shouldUseFrustumCulling());
    }

    @Test
    void undeclaredTogglesKeepTheVanillaFeaturesOn(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, "");

        assertEquals(CloudSetting.DEFAULT, directives.getCloudSetting());
        assertTrue(directives.vignette(), "the vanilla vignette renders unless a pack turns it off");
        assertTrue(directives.underwaterOverlay(),
                "the vanilla underwater overlay renders unless a pack turns it off");
        assertTrue(directives.shouldUseFrustumCulling());
        // The player is the grammar's exception: not a shadow caster unless
        // the pack's shadowPlayer directive says so.
        assertFalse(directives.getShadowDirectives().shouldRenderPlayer());
    }

    @Test
    void particleOrderingFormsParse(@TempDir Path tempDir) throws IOException {
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE),
                directives(tempDir, "particles.ordering = before\n")
                        .getParticleRenderingSettings());
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER),
                directives(tempDir, "particles.ordering = after\n")
                        .getParticleRenderingSettings());
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE),
                directives(tempDir, "particles.before.deferred = true\n")
                        .getParticleRenderingSettings(),
                "the legacy spelling keeps its meaning");
    }

    @Test
    void cloudSettingFormsParse(@TempDir Path tempDir) throws IOException {
        assertEquals(CloudSetting.FAST,
                directives(tempDir, "clouds = fast\n").getCloudSetting());
        assertEquals(CloudSetting.FANCY,
                directives(tempDir, "clouds = fancy\n").getCloudSetting());
    }
}
