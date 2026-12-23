package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.vulkan.crashBreadcrumbs=false} kill switch documented on
 * {@link CrashBreadcrumbs}: the direct property is read first (it was previously searched
 * only inside the {@code -Dfacet.debug.probes} token list, so the documented form never
 * took effect), the probes token stays as a fallback, and the value resolves through the
 * shared switch grammar with an on default. This drives the production parse,
 * {@link CrashBreadcrumbs#crashBreadcrumbsEnabled(String, String)}.
 */
class CrashBreadcrumbsSwitchContractTest {

    @Test
    void directOffSpellingsDisableTheRing() {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertFalse(CrashBreadcrumbs.crashBreadcrumbsEnabled(value, null),
                    "direct '" + value + "' must disable the breadcrumb ring");
        }
    }

    @Test
    void absentOnAndUnrecognisedDirectValuesLeaveTheRingOn() {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertTrue(CrashBreadcrumbs.crashBreadcrumbsEnabled(value, null),
                    "direct '" + value + "' must not disable the breadcrumb ring");
        }
    }

    @Test
    void probesTokenStaysAsFallbackAndDirectValueWins() {
        assertFalse(CrashBreadcrumbs.crashBreadcrumbsEnabled(null, "false"));
        assertFalse(CrashBreadcrumbs.crashBreadcrumbsEnabled(null, "0"));
        assertTrue(CrashBreadcrumbs.crashBreadcrumbsEnabled(null, "true"));
        assertTrue(CrashBreadcrumbs.crashBreadcrumbsEnabled("true", "false"),
                "the direct property wins over the probes token");
        assertFalse(CrashBreadcrumbs.crashBreadcrumbsEnabled("false", "true"),
                "the direct property wins over the probes token");
    }
}
