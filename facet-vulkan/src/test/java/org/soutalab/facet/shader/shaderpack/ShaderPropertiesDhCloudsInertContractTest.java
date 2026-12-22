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
 * {@code dhClouds=} parsed and was carried on the directives, but no
 * consumer reads it - there is no Distant Horizons cloud seat - so an
 * explicit declaration read as applied while doing nothing, unlike the
 * neighbouring inert toggles that warn by name. Only the explicit
 * declaration warns: the setting {@code clouds=} derives into the DH
 * field is not a declaration, and a garbled value already warns as
 * unrecognized and keeps the derived setting.
 */
class ShaderPropertiesDhCloudsInertContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void explicitDhCloudsWarnsInert(@TempDir Path tempDir) {
        assertEquals(List.of("dhClouds=off"),
                properties(tempDir, "dhClouds=off\n").getInertDirectives());
        assertEquals(List.of("dhClouds=on"),
                properties(tempDir, "dhClouds=on\n").getInertDirectives());
        assertEquals(List.of("dhClouds=on"),
                properties(tempDir, "DHCLOUDS=FANCY\n").getInertDirectives(),
                "any-case key and the fancy spelling are the same declaration");
        assertEquals(CloudSetting.OFF,
                properties(tempDir, "dhClouds=off\n").getDhCloudSetting(),
                "the parsed value still lands; only the warning is new");
    }

    @Test
    void derivedAndGarbledFormsStaySilent(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "clouds=off\n").getInertDirectives().isEmpty(),
                "clouds= deriving the DH setting is not a dhClouds declaration");
        assertTrue(properties(tempDir, "").getInertDirectives().isEmpty());
        ShaderProperties garbled = properties(tempDir, "clouds=off\ndhClouds=maybe\n");
        assertTrue(garbled.getInertDirectives().isEmpty(),
                "garbled dhClouds already warns as unrecognized");
        assertEquals(CloudSetting.OFF, garbled.getDhCloudSetting(),
                "garbled dhClouds keeps the clouds-derived setting");
        assertTrue(properties(tempDir, "dhClouds=off\n").getUnknownKeys().isEmpty(),
                "the key stays claimed, not unknown");
    }
}
