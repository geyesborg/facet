package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every world section must open and close under the name its seat uses. The name dispatch sorts by
 * length first, so a name filed under the wrong length never matches and its draws silently take
 * another section's shader pack program, as the beacon beam's did.
 */
class WorldSectionNameTest {

    private static Map<String, BooleanSupplier> sections() {
        Map<String, BooleanSupplier> sections = new LinkedHashMap<>();
        sections.put("sky", FramePassTimings::skySectionActive);
        sections.put("entities", FramePassTimings::entitiesSectionActive);
        sections.put("particles", FramePassTimings::particlesSectionActive);
        sections.put("particlesLit", FramePassTimings::particlesSectionActive);
        sections.put("clouds", FramePassTimings::cloudsSectionActive);
        sections.put("hand", FramePassTimings::handSectionActive);
        sections.put("weather", FramePassTimings::weatherSectionActive);
        sections.put("blockEntities", FramePassTimings::blockEntitiesSectionActive);
        sections.put("wpDestroyProgress", FramePassTimings::destroyProgressSectionActive);
        sections.put("wpWorldBorder", FramePassTimings::worldBorderSectionActive);
        sections.put("wpRenderLast", FramePassTimings::renderLastSectionActive);
        sections.put("beaconBeam", FramePassTimings::beaconBeamSectionActive);
        sections.put("armorGlint", FramePassTimings::armorGlintSectionActive);
        sections.put("spiderEyes", FramePassTimings::spiderEyesSectionActive);
        sections.put("entityGlowing", FramePassTimings::entityGlowingSectionActive);
        sections.put("item", FramePassTimings::itemSectionActive);
        return sections;
    }

    @Test
    void everySectionOpensAndClosesUnderItsOwnName() {
        sections().forEach((name, active) -> {
            assertFalse(active.getAsBoolean(), name + " must start closed.");
            FramePassTimings.begin(name);
            try {
                assertTrue(active.getAsBoolean(), name + " did not open.");
            } finally {
                FramePassTimings.end(name);
            }
            assertFalse(active.getAsBoolean(), name + " did not close.");
        });
    }

    @Test
    void theBeaconBeamStaysInsideTheBlockEntitySection() {
        FramePassTimings.begin("blockEntities");
        FramePassTimings.begin("beaconBeam");
        assertTrue(FramePassTimings.beaconBeamSectionActive());
        FramePassTimings.end("beaconBeam");
        assertTrue(FramePassTimings.blockEntitiesSectionActive(), "Later block entities are no beams.");
        assertFalse(FramePassTimings.beaconBeamSectionActive());
        FramePassTimings.end("blockEntities");
    }
}
