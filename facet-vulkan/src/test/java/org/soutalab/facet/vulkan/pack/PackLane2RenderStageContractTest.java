package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the Lane 2 windows' per-draw renderStage patch (diagnosis
 * T1-2): the ordinal written into a draw's uniform slice is the
 * MC_RENDER_STAGE_* value of the captured input's kind - ENTITIES for entity
 * and model draws, BLOCK_ENTITIES for block-entity and TESR draws, SKY for
 * the sky as a whole (the capture classifies whole draws, so the SUN / MOON /
 * STARS sub-stages are not distinguishable at this seat), and the hand split
 * on the input's own translucency.
 */
class PackLane2RenderStageContractTest {

    @Test
    void inputKindsMapToTheirStageOrdinals() {
        assertEquals(1, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.SKY, false));
        assertEquals(11, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.ENTITY, false));
        assertEquals(11, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.MODEL, false));
        assertEquals(12, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.BLOCK_ENTITY, false));
        assertEquals(12, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.TESR, false));
        assertEquals(19, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.PARTICLE, false));
        assertEquals(16, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.HAND, false));
        assertEquals(23, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.HAND, true));
        assertEquals(20, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.CLOUD, false));
        assertEquals(21, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.WEATHER, false));
        // BH10-2: the world-pass tails carry their phases' own ordinals from
        // the same table the kinds above follow (Iris WorldRenderingPhase).
        assertEquals(13, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.DESTROY, false));
        assertEquals(22, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.WORLD_BORDER, false));
        assertEquals(0, PackLane2Windows.renderStageOrdinal(
                Lane2CaptureLedger.InputKind.OTHER, false));
    }
}
