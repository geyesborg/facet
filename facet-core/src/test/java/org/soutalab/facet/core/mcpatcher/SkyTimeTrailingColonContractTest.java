package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A trailing colon in a Custom Sky fade time used to be discarded by
 * {@code String.split} without a limit, so {@code 12:30:} landed as the
 * genuine G5 {@code hh:mm} time and {@code 12:30:} / {@code 12:30:45:}
 * landed as genuine MCPatcher times, even though the neighbouring
 * malformed forms ({@code 12:}, {@code 12::30}, {@code 12:30:45:00})
 * already return {@code -1} invalid. The empty trailing field now hits
 * that same refusal; canonical forms are unchanged.
 */
class SkyTimeTrailingColonContractTest {

    @Test
    void g5TrailingColonTimeIsInvalid() {
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:30:"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("6:00:"));
    }

    @Test
    void mcpatcherTrailingColonTimeIsInvalid() {
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:45:"));
    }

    @Test
    void validAndMalformedNeighbourFormsAreUnchanged() {
        assertEquals(0, SkyLayer.parseG5TimeTicks("6:00"));
        assertEquals(6500, SkyLayer.parseG5TimeTicks("12:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12::30"));
        assertEquals(45000, SkyLayer.parseMcpatcherTimeSeconds("12:30"));
        assertEquals(45045, SkyLayer.parseMcpatcherTimeSeconds("12:30:45"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12::30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:45:00"));
    }
}
