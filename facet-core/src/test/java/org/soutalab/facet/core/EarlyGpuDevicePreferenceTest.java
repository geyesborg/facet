package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Contract for the coremod-time {@code presentation.gpu_device} read of issue #1892: the
 * GL-less backend chooses the physical device before {@code FacetMod}'s config push runs, so
 * the preference must already be seated from the config file text at coremod time, and a
 * missing or malformed file must resolve to no preference (automatic ranking), never to a
 * launch failure.
 */
class EarlyGpuDevicePreferenceTest {

    @AfterEach
    void clearSeat() {
        EarlyGpuDevicePreference.install(null);
    }

    @Test
    void parsesTypeKeywordsAndAuto() {
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"integrated\"}}"));
        assertEquals("discrete", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"present_mode\":\"VSYNC\",\"gpu_device\":\"discrete\"}}"));
        assertEquals("auto", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"auto\"}}"));
    }

    @Test
    void utf8BomIsSkipped() {
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "\uFEFF{\"presentation\":{\"gpu_device\":\"integrated\"}}"));
    }

    @Test
    void parsesDeviceNameAndUuid() {
        assertEquals("AMD Radeon(TM) Graphics", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"AMD Radeon(TM) Graphics\"}}"));
        assertEquals("12345678-1234-1234-1234-123456789abc", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"12345678-1234-1234-1234-123456789abc\"}}"));
    }

    @Test
    void prettyPrintedConfigWithOtherSectionsParses() {
        String config = """
                {
                  "quality": { "graphics_quality": "FANCY" },
                  "presentation": {
                    "present_mode": "VSYNC",
                    "swapchain_images": 3,
                    "gpu_device": "integrated"
                  },
                  "debug": { "validation_layers": true }
                }
                """;
        assertEquals("integrated", EarlyGpuDevicePreference.parse(config));
    }

    @Test
    void gpuDeviceOutsidePresentationIsIgnored() {
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"debug\":{\"gpu_device\":\"integrated\"}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"swapchain_images\":3},"
                        + "\"debug\":{\"gpu_device\":\"integrated\"}}"));
        // A nested object inside presentation is not the presentation section itself.
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"nested\":{\"gpu_device\":\"integrated\"}}}"));
    }

    @Test
    void stringsContainingBracesAndEscapesDoNotConfuseTheScan() {
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "{\"shaders\":{\"shader_pack\":\"a{b}\\\"c\"},"
                        + "\"presentation\":{\"gpu_device\":\"integrated\"}}"));
        assertEquals("RTX \"4080\"", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"RTX \\\"4080\\\"\"}}"));
    }

    @Test
    void missingOrBlankResolvesToNoPreference() {
        assertNull(EarlyGpuDevicePreference.parse(null));
        assertNull(EarlyGpuDevicePreference.parse(""));
        assertNull(EarlyGpuDevicePreference.parse("{}"));
        assertNull(EarlyGpuDevicePreference.parse("{\"presentation\":{}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"  \"}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":null}}"));
    }

    @Test
    void malformedResolvesToNoPreference() {
        assertNull(EarlyGpuDevicePreference.parse("not json"));
        assertNull(EarlyGpuDevicePreference.parse("{\"presentation\":"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"integrated\"}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":42}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":\"integrated\"}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"integrated\"}} trailing"));
    }

    @Test
    void pushedPreferenceWinsOverEarlySeat() {
        EarlyGpuDevicePreference.install("integrated");
        assertEquals("integrated", EarlyGpuDevicePreference.resolve(null));
        assertEquals("discrete", EarlyGpuDevicePreference.resolve("discrete"));
        assertEquals("auto", EarlyGpuDevicePreference.resolve("auto"));
    }

    @Test
    void noSeatAndNoPushResolvesToNoPreference() {
        EarlyGpuDevicePreference.install(null);
        assertNull(EarlyGpuDevicePreference.resolve(null));
    }

    @Test
    void selectionTimeFileFallbackReadsTheConfig(@org.junit.jupiter.api.io.TempDir
            java.nio.file.Path dir) throws Exception {
        java.nio.file.Path config = dir.resolve("facet-options.json");
        java.nio.file.Files.writeString(config,
                "{\"presentation\":{\"gpu_device\":\"integrated\"}}");
        assertEquals("integrated", EarlyGpuDevicePreference.loadFrom(
                dir.resolve("missing.json"), config));
        java.nio.file.Files.writeString(config, "not json");
        assertNull(EarlyGpuDevicePreference.loadFrom(config));
        assertNull(EarlyGpuDevicePreference.loadFrom(dir.resolve("missing.json")));
    }

    @Test
    void seatSurvivesASecondClassLoaderCopy() {
        // The coremod copy seats the preference; the mod copy's own field stays null and
        // only the JVM-wide mirror carries the value across.
        EarlyGpuDevicePreference.install(null);
        System.setProperty(EarlyGpuDevicePreference.PROPERTY, "integrated");
        try {
            assertEquals("integrated", EarlyGpuDevicePreference.resolve(null));
            assertEquals("discrete", EarlyGpuDevicePreference.resolve("discrete"));
        } finally {
            System.clearProperty(EarlyGpuDevicePreference.PROPERTY);
        }
    }
}
