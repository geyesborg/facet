package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The BH8-2 contract: shader pack option overrides are stored per pack, so one
 * pack's values can never be replayed into another pack that shares an option
 * name, and a config written in the old flat form keeps its values - attributed
 * to the pack it has selected - instead of failing the parse.
 */
class ShaderPackOptionOverridesContractTest {

    @Test
    void overridesAreIsolatedPerPack() {
        FacetConfig config = new FacetConfig();

        config.shaders.optionOverridesFor("BSL").put("SHADOW_QUALITY", "2");
        config.shaders.optionOverridesFor("Complementary").put("SHADOW_QUALITY", "0");

        assertEquals(Map.of("SHADOW_QUALITY", "2"), config.shaders.optionOverridesFor("BSL"));
        assertEquals(Map.of("SHADOW_QUALITY", "0"),
                config.shaders.optionOverridesFor("Complementary"));
        assertEquals(Map.of(), config.shaders.shaderPackOptionOverrides
                .getOrDefault("NeverTouched", Map.of()));
    }

    @Test
    void legacyFlatOverridesAreAttributedToTheSelectedPack(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        Files.writeString(file, """
                {"shaders":{"shader_pack":"BSL",
                "shader_pack_option_overrides":{"SHADOW_QUALITY":"2","WATER_REFLECT":"true"}}}
                """, StandardCharsets.UTF_8);

        FacetConfig config = FacetConfig.load(file);

        assertEquals(Map.of("SHADOW_QUALITY", "2", "WATER_REFLECT", "true"),
                config.shaders.optionOverridesFor("BSL"),
                "the flat values survive, attributed to the pack the file selects");
        assertTrue(config.shaders.shaderPackOptionOverrides.getOrDefault("Complementary", Map.of())
                        .isEmpty(),
                "no other pack inherits the migrated values");

        FacetConfig reloaded = FacetConfig.load(file);
        assertEquals(Map.of("SHADOW_QUALITY", "2", "WATER_REFLECT", "true"),
                reloaded.shaders.optionOverridesFor("BSL"),
                "the migrated form is what gets written back to disk");
    }

    @Test
    void legacyFlatOverridesWithoutASelectedPackAreDropped(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        Files.writeString(file, """
                {"shaders":{"shader_pack":"",
                "shader_pack_option_overrides":{"SHADOW_QUALITY":"2"}}}
                """, StandardCharsets.UTF_8);

        FacetConfig config = FacetConfig.load(file);

        assertTrue(config.shaders.shaderPackOptionOverrides.isEmpty(),
                "unattributable values are dropped rather than leaked into the next pack");
    }

    @Test
    void perPackFormLoadsUnchanged(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        Files.writeString(file, """
                {"shaders":{"shader_pack":"BSL",
                "shader_pack_option_overrides":{"BSL":{"X":"1"},"Complementary":{"X":"2"}}}}
                """, StandardCharsets.UTF_8);

        FacetConfig config = FacetConfig.load(file);

        assertEquals(Map.of("X", "1"), config.shaders.optionOverridesFor("BSL"));
        assertEquals(Map.of("X", "2"), config.shaders.optionOverridesFor("Complementary"));
    }

    @Test
    void perPackOverridesSurviveASaveLoadRoundTrip(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("facet-options.json");
        Files.writeString(file, "{}", StandardCharsets.UTF_8);

        FacetConfig config = FacetConfig.load(file);
        config.shaders.shaderPack = "BSL";
        config.shaders.optionOverridesFor("BSL").put("SHADOW_QUALITY", "2");
        config.shaders.optionOverridesFor("Complementary").put("SHADOW_QUALITY", "0");
        config.save();

        FacetConfig reloaded = FacetConfig.load(file);
        assertEquals(Map.of("SHADOW_QUALITY", "2"), reloaded.shaders.optionOverridesFor("BSL"));
        assertEquals(Map.of("SHADOW_QUALITY", "0"),
                reloaded.shaders.optionOverridesFor("Complementary"));
    }
}
