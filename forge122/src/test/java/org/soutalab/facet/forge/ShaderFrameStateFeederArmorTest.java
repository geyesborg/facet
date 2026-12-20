package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Iris-exclusive armor gauge ({@code currentPlayerArmor},
 * {@code maxPlayerArmor}) is fed through the same {@code normalizedGauge}
 * seat as the health/hunger/air gauges, with the Iris denominator (armor
 * value over a fixed 50). The gauge step is pinned behaviourally; the feed
 * seat needs a live player and stays a source pin per AGENTS.md.
 */
class ShaderFrameStateFeederArmorTest {

    @Test
    void armorGaugeUsesTheIrisDenominator() {
        // Iris: currentPlayerArmor = getArmorValue()/50, maxPlayerArmor = 50.
        assertEquals(0.4f, ShaderFrameStateFeeder.normalizedGauge(20, 50.0f), 1e-6f);
        assertEquals(0.0f, ShaderFrameStateFeeder.normalizedGauge(0, 50.0f), 1e-6f);
        assertEquals(1.0f, ShaderFrameStateFeeder.normalizedGauge(50, 50.0f), 1e-6f);
    }

    @Test
    void feedSeatAssignsTheArmorGauge() throws Exception {
        Path src = Paths.get("src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        if (!Files.exists(src)) {
            src = Paths.get("forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        }
        String body = new String(Files.readAllBytes(src));
        assertTrue(body.contains(
                        "state.currentPlayerArmor = normalizedGauge(mc.player.getTotalArmorValue(), 50.0f)"),
                "the feed assigns the armor gauge next to the health/hunger/air gauges");
    }
}
