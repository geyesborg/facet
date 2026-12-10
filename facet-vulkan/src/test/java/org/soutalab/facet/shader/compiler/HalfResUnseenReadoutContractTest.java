package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ProgramSource;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * q-facet-v040-1000: the FACET_HALFRES_UNSEEN readout contract. A fullscreen
 * program that drops out of the patch stage is recorded with its reason
 * (invalid / disabled; transform-null / patched-null are recorded at the
 * patch call sites), while an absent enumeration slot - a numbered name the
 * pack never shipped files for - is not a program and is never recorded.
 * Without this, a non-materialized program is indistinguishable from one
 * that never existed (Q1000 planner census L-B/L-D).
 */
class HalfResUnseenReadoutContractTest {

    private static ProgramSource source(String name, String vsh, String fsh) {
        return new ProgramSource(name, vsh, null, null, null, fsh, null, null, null);
    }

    private static FacetPackCompiler.EnablementFilter enablement(String... disabled) {
        return new FacetPackCompiler.EnablementFilter(Set.of(disabled), "world0");
    }

    @Test
    void absentSlotIsNotAnUnseenCandidate() {
        ProgramSource absent = source("composite7", null, null);
        assertNull(FacetPackCompiler.unseenReasonBeforePatch(absent, enablement()));
    }

    @Test
    void programWithMissingStageSourceIsInvalid() {
        ProgramSource invalid = source("composite5", "void main() {}", null);
        assertEquals("invalid",
                FacetPackCompiler.unseenReasonBeforePatch(invalid, enablement()));
    }

    @Test
    void disabledProgramIsRecordedAsDisabled() {
        ProgramSource disabled = source("composite2", "void main() {}", "void main() {}");
        assertEquals("disabled", FacetPackCompiler.unseenReasonBeforePatch(
                disabled, enablement("world0/composite2")));
    }

    @Test
    void validEnabledProgramProceedsToPatch() {
        ProgramSource live = source("composite", "void main() {}", "void main() {}");
        assertNull(FacetPackCompiler.unseenReasonBeforePatch(
                live, enablement("world0/composite2")));
    }

    @Test
    void invalidBeatsDisabledInCheckOrder() {
        // The patch stage checks validity before enablement; the readout
        // keeps that order so a reason names the first seat that dropped
        // the program.
        ProgramSource invalidDisabled = source("composite3", "void main() {}", null);
        assertEquals("invalid", FacetPackCompiler.unseenReasonBeforePatch(
                invalidDisabled, enablement("world0/composite3")));
    }

    @Test
    void summaryShapeMatchesTheRejectLine() {
        String summary = FacetPackCompiler.formatUnseenSummary(List.of(
                new FacetPackCompiler.UnseenProgram("composite", "composite2", "disabled"),
                new FacetPackCompiler.UnseenProgram("deferred", "deferred1", "invalid")));
        assertEquals("composite/composite2[disabled], deferred/deferred1[invalid]", summary);
    }
}
