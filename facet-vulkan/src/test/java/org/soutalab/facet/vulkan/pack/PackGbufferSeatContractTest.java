package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Issue #1879 seat hunt: the FACET_1879_GBUF correlation line reads the
 * colortex2 view and load op out of the opaque G-buffer scope's
 * ActiveRenderTargets by position. That position is only correct if it
 * counts non-depth outputs in order, matching how
 * {@link PackAttachments#activeTargets} builds the colour view list (one
 * view per non-depth output, depth carried separately). These tests pin
 * the pure index mapping on the production helper.
 */
class PackGbufferSeatContractTest {

    private static final Set<String> DEPTH = Set.of("depthtex0", "depthtex1", "depthtex2");
    private static final Predicate<String> IS_DEPTH = DEPTH::contains;

    @Test
    void colortex2IsTheThirdColourWhenDepthLeadsTheOutputList() {
        List<String> outputs = List.of(
                "depthtex0", "colortex0", "colortex1", "colortex2", "colortex7");
        assertEquals(2, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }

    @Test
    void colortex2IndexShiftsWithTheDrawbuffersOrder() {
        List<String> outputs = List.of("colortex2", "colortex0", "depthtex0");
        assertEquals(0, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }

    @Test
    void absentTargetMapsToMinusOne() {
        List<String> outputs = List.of("colortex0", "colortex1", "depthtex0");
        assertEquals(-1, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }

    @Test
    void complementaryReimaginedGbufferUnionHasNoColortex2() {
        // Complementary Reimagined r5.9.3: no gbuffers-stage program declares
        // buffer 2 in DRAWBUFFERS (the union is 0,3,4,6,8); colortex2 is the
        // TAA history buffer, written only by composite6 (DRAWBUFFERS:32).
        // "absent" is therefore the correct mapping for the G-buffer scope,
        // not an index bug.
        List<String> outputs = List.of(
                "colortex0", "colortex3", "colortex4", "colortex6", "colortex8", "depthtex0");
        assertEquals(-1, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }

    @Test
    void colortex2IsTheSecondColourOfTheTaaCompositeScope() {
        // composite6 in the same pack: DRAWBUFFERS:32 - colortex3 first,
        // then the colortex2 history write.
        List<String> outputs = List.of("colortex3", "colortex2");
        assertEquals(1, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }

    @Test
    void depthTargetIsNeverAColourIndex() {
        List<String> outputs = List.of("colortex0", "depthtex0", "colortex2");
        assertEquals(-1, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "depthtex0"));
        assertEquals(1, PackFrameExecutor.colorAttachmentIndexOf(outputs, IS_DEPTH, "colortex2"));
    }
}
