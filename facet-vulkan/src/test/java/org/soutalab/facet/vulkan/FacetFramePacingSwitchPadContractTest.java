package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the frame-pacing opt-out grammar shared by
 * {@code facet.vulkan.paceToRefresh} and {@code facet.vulkan.paceDivisor}:
 * only an ASCII any-case {@code false} disables, surrounding ASCII
 * whitespace is ignored like every other {@code facet.*} switch, and
 * everything else (unset, {@code 0}, garbage, a control/Unicode pad, a
 * long-s lookalike) stays enabled. Drives the production
 * {@link FacetFramePacing#facet$switchEnabled} and
 * {@link FacetFramePacing#facet$divisorSwitchEnabled} directly.
 */
class FacetFramePacingSwitchPadContractTest {

    @Test
    void falseSpellingsDisableBothSwitches() {
        for (String value : new String[] {"false", "FALSE", "False", "fAlSe",
                " false ", "\tfalse\r\n", "  FALSE  "}) {
            assertFalse(FacetFramePacing.facet$switchEnabled(value),
                    "false spelling must disable paceToRefresh: [" + value + "]");
            assertFalse(FacetFramePacing.facet$divisorSwitchEnabled(value),
                    "false spelling must disable paceDivisor: [" + value + "]");
        }
    }

    @Test
    void everythingElseStaysEnabled() {
        String[] enabled = {null, "", " ", "true", "TRUE", "1", "0", "off", "no",
                "falsee", "fals", "fal\u017fe", "\u0001false", "false\u0001",
                "\u2003false", "false\u2003"};
        for (String value : enabled) {
            assertTrue(FacetFramePacing.facet$switchEnabled(value),
                    "non-false value must stay enabled: [" + value + "]");
            assertTrue(FacetFramePacing.facet$divisorSwitchEnabled(value),
                    "non-false value must stay enabled: [" + value + "]");
        }
    }
}
