package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The G5 weather weights partition the sky (clear + rain + thunder = 1,
 * each in [0, 1]). A thunder strength past the rain strength - a modded
 * weather provider; vanilla caps thunder at rain - normalized past 1
 * and drove the rain weight negative: a clear+rain layer summed below
 * zero and a rain+thunder layer read as the rain strength instead of
 * full thunder.
 */
class SkyWeatherThunderPartitionContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer layer(String weather) {
        SkyLayer.ParseResult result = SkyLayer.parse(
                McPatcherProperties.parse(BASE + "weather=" + weather + "\n"),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
        assertTrue(result.isValid(), String.valueOf(result.rejectionReason()));
        return result.layer();
    }

    @Test
    void thunderPastRainStillPartitions() {
        assertEquals(0.9f, SkyEvaluator.weatherWeight(layer("clear"), 0.1f, 1.0f), 1e-4f);
        assertEquals(0.0f, SkyEvaluator.weatherWeight(layer("rain"), 0.1f, 1.0f), 1e-4f);
        assertEquals(1.0f, SkyEvaluator.weatherWeight(layer("thunder"), 0.1f, 1.0f), 1e-4f);
        assertEquals(0.9f, SkyEvaluator.weatherWeight(layer("clear rain"), 0.1f, 1.0f), 1e-4f,
                "clear+rain is the clear weight, not a negative sum clamped to zero");
        assertEquals(1.0f, SkyEvaluator.weatherWeight(layer("rain thunder"), 0.1f, 1.0f), 1e-4f,
                "rain+thunder at full thunder is full weight");
        assertEquals(1.0f, SkyEvaluator.weatherWeight(layer("clear rain thunder"), 0.1f, 1.0f), 1e-4f);
    }

    @Test
    void ordinaryWeatherUnchanged() {
        assertEquals(0.2f, SkyEvaluator.weatherWeight(layer("clear"), 0.8f, 0.4f), 1e-4f);
        assertEquals(0.3f, SkyEvaluator.weatherWeight(layer("rain"), 0.8f, 0.4f), 1e-4f);
        assertEquals(0.5f, SkyEvaluator.weatherWeight(layer("thunder"), 0.8f, 0.4f), 1e-4f);
        assertEquals(1.0f, SkyEvaluator.weatherWeight(layer("clear"), 0.0f, 0.0f), 1e-4f);
        assertEquals(0.0f, SkyEvaluator.weatherWeight(layer("thunder"), 0.0f, 0.0f), 1e-4f);
    }
}
