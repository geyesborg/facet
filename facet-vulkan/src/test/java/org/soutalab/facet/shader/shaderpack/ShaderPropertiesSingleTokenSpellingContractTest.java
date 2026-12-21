package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * Single-token directives ({@code clouds}, {@code dhClouds},
 * {@code shadow.culling} and the boolean toggles) compared the raw
 * properties value, so {@code clouds=OFF}, a trailing space, or
 * {@code sun=TRUE} logged unrecognized and kept the default, while
 * neighbouring directives strip/split or trim and case-fold
 * ({@code particles.ordering}). The one token is normalised the same
 * way; garbage still warns and keeps the default.
 */
class ShaderPropertiesSingleTokenSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void cloudsAndDhCloudsAcceptCaseAndTrailingSpace(@TempDir Path tempDir) {
        assertEquals(CloudSetting.OFF, properties(tempDir, "clouds=OFF\n").getCloudSetting());
        assertEquals(CloudSetting.FAST, properties(tempDir, "clouds=Fast \n").getCloudSetting());
        assertEquals(CloudSetting.FANCY, properties(tempDir, "clouds=fancy\t\n").getCloudSetting());
        assertEquals(CloudSetting.OFF, properties(tempDir, "dhClouds=Off \n").getDhCloudSetting());
        assertEquals(CloudSetting.FANCY, properties(tempDir, "dhClouds=ON\n").getDhCloudSetting());
    }

    @Test
    void shadowCullingAcceptsCaseAndTrailingSpace(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "shadow.culling=FALSE\n").isShadowSafeZoneRequested());
        assertTrue(properties(tempDir, "shadow.culling=Safe_Zone \n").isShadowSafeZoneRequested());
        assertFalse(properties(tempDir, "shadow.culling=TRUE \n").isShadowSafeZoneRequested());
    }

    @Test
    void booleanTogglesAcceptCaseAndTrailingSpace(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "sun=TRUE \nmoon=False\nstars=1 \nsky=0\nweather=TRUE FALSE\n");
        assertEquals(OptionalBoolean.TRUE, p.getSun());
        assertEquals(OptionalBoolean.FALSE, p.getMoon());
        assertEquals(OptionalBoolean.TRUE, p.getStars());
        assertEquals(OptionalBoolean.FALSE, p.getSky());
        assertEquals(OptionalBoolean.TRUE, p.getWeather());
        assertEquals(OptionalBoolean.FALSE, p.getWeatherParticles());
    }

    @Test
    void canonicalSpellingsAndGarbageAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "clouds=off\nsun=true\nmoon=flase\ndhClouds=maybe\n");
        assertEquals(CloudSetting.OFF, p.getCloudSetting());
        assertEquals(OptionalBoolean.TRUE, p.getSun());
        assertEquals(OptionalBoolean.DEFAULT, p.getMoon(), "garbage boolean keeps the default");
        assertEquals(CloudSetting.OFF, p.getDhCloudSetting(),
                "garbage dhClouds keeps the clouds-derived setting");
    }
}
