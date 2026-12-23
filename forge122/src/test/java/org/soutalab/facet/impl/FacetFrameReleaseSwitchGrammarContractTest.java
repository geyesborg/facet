package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The texture CPU-data release switch is tri-state (explicit on, explicit
 * off, auto) in the tree's one boolean grammar: {@code "1"} / padded
 * {@code " true "} force the release and {@code "0"} / padded
 * {@code " false "} block the auto-release, while unset, unrecognised,
 * long-s and control/Unicode-padded values stay in auto mode (neither
 * explicit side). Drives the pure helpers the flags read through.
 */
class FacetFrameReleaseSwitchGrammarContractTest {

    @Test
    void recognisedOnSpellingsForceRelease() {
        for (String value : new String[] {"true", "TRUE", "True", "1", " true ", "\t1\r\n"}) {
            assertTrue(FacetFrameRelease.releaseExplicitOn(value), value);
            assertFalse(FacetFrameRelease.releaseExplicitOff(value), value);
        }
    }

    @Test
    void recognisedOffSpellingsBlockAutoRelease() {
        for (String value : new String[] {"false", "FALSE", "False", "0", " false ", "\t0\r\n"}) {
            assertTrue(FacetFrameRelease.releaseExplicitOff(value), value);
            assertFalse(FacetFrameRelease.releaseExplicitOn(value), value);
        }
    }

    @Test
    void unsetAndUnrecognisedStayAuto() {
        for (String value : new String[] {"", "anything", "yes", "off", "2",
                "fal\u017fe", "FAL\u017fE", "\u0001false", "false\u2003", " true\u00a0"}) {
            assertFalse(FacetFrameRelease.releaseExplicitOn(value), value);
            assertFalse(FacetFrameRelease.releaseExplicitOff(value), value);
        }
        assertFalse(FacetFrameRelease.releaseExplicitOn(null));
        assertFalse(FacetFrameRelease.releaseExplicitOff(null));
    }
}
