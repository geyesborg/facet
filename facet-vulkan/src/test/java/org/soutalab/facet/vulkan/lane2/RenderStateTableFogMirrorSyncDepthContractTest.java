package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fog mirror-sync depth separates genuine fog feeds from the fog owner's
 * republished record. An end with no matching begin must not drive it negative:
 * at depth -1 a genuine write no longer counts as a feed, and the next balanced
 * mirror sync runs at depth 0, so its republished initial tuple counts as one -
 * both directions of the never-parameterised guard inverted by one stray end.
 */
class RenderStateTableFogMirrorSyncDepthContractTest {

    @Test
    void anUnbalancedEndDoesNotStopLaterGenuineWritesFeeding() {
        RenderStateTable table = new RenderStateTable();
        table.endFogMirrorSync();
        table.endFogMirrorSync();

        table.setFogParameter(0x0B63, 12.0f);

        assertTrue(table.fogParametersFed(),
                "a genuine write after a stray end is still a genuine feed");
    }

    @Test
    void anUnbalancedEndDoesNotMakeTheNextMirrorSyncAGenuineFeed() {
        RenderStateTable table = new RenderStateTable();
        table.endFogMirrorSync();

        table.beginFogMirrorSync();
        try {
            table.setFogParameter(0x0B63, 12.0f);
            table.setFogColor(0.5f, 0.7f, 1.0f, 1.0f);
        } finally {
            table.endFogMirrorSync();
        }

        assertFalse(table.fogParametersFed(),
                "mirror writes after a stray end are still mirror writes, not a feed");
    }

    @Test
    void nestedBalancedSyncsStillSuppressAndThenRelease() {
        RenderStateTable table = new RenderStateTable();
        table.beginFogMirrorSync();
        table.beginFogMirrorSync();
        try {
            table.setFogParameter(0x0B63, 12.0f);
        } finally {
            table.endFogMirrorSync();
        }
        table.setFogParameter(0x0B64, 48.0f);
        assertFalse(table.fogParametersFed(),
                "the inner end leaves the outer sync in flight, so writes still do not feed");
        table.endFogMirrorSync();

        table.setFogParameter(0x0B63, 16.0f);

        assertTrue(table.fogParametersFed(),
                "once the outer sync ends, a genuine write feeds again");
    }
}
