package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace and case folding are ASCII: a control-padded or
 * Kelvin-sign pack skip-stage name is a mistyped entry matching nothing,
 * instead of {@code String.trim} / {@code toLowerCase} canonicalising it
 * onto a real stage and skipping that stage. Drives the production
 * {@code parseSkipStages} / {@code shouldSkipStage} seats.
 */
class PackSkipStagesControlPaddedContractTest {

    @Test
    void controlPaddedAndKelvinNamesMatchNothing() {
        assertFalse(PackFrameExecutor.parseSkipStages("\u001Ccomposite").contains("composite"));
        assertFalse(PackFrameExecutor.parseSkipStages("hiz\u001F").contains("hiz"));
        assertFalse(PackFrameExecutor.parseSkipStages("\u0000shadow").contains("shadow"));
        assertFalse(PackFrameExecutor.parseSkipStages("gbuffers_s\u212Aybasic")
                .contains("gbuffers_skybasic"));
        Set<String> mixed = PackFrameExecutor.parseSkipStages("hiz,\u001Ccomposite");
        assertTrue(mixed.contains("hiz"));
        assertFalse(mixed.contains("composite"));
        assertFalse(PackFrameExecutor.shouldSkipStage(
                PackFrameExecutor.parseSkipStages("\u001Ccomposite"), "composite", null, null));
        assertFalse(PackFrameExecutor.shouldSkipStage(
                Set.of("gbuffers_skybasic"), null, null, "gbuffers_s\u212Aybasic"));
    }

    @Test
    void asciiPaddedAnyCaseNamesAreUnchanged() {
        assertEquals(Set.of("composite", "hiz"),
                PackFrameExecutor.parseSkipStages(" COMPOSITE ,\tHiZ\r\n"));
        assertEquals(Set.of("composite"),
                PackFrameExecutor.parseSkipStages("composite,COMPOSITE"));
        assertTrue(PackFrameExecutor.shouldSkipStage(
                PackFrameExecutor.parseSkipStages("Composite"), "composite", null, null));
        assertTrue(PackFrameExecutor.shouldSkipStage(
                Set.of("gbuffers_skybasic"), null, null, "GBUFFERS_SKYBASIC"));
        assertTrue(PackFrameExecutor.parseSkipStages(null).isEmpty());
        assertTrue(PackFrameExecutor.parseSkipStages("").isEmpty());
        assertTrue(PackFrameExecutor.parseSkipStages("  ").isEmpty());
        assertTrue(PackFrameExecutor.parseSkipStages("\u001C").isEmpty());
        assertTrue(PackFrameExecutor.parseSkipStages(",,").isEmpty());
    }
}
