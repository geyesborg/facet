package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero field in a Custom Sky fade time used to
 * land as the plain form through {@code Integer.parseInt}, so
 * {@code +12:30} / {@code 12:+30} were genuine G5 {@code hh:mm} times
 * and {@code 12:30:+45} / {@code -0:30} genuine MCPatcher times, even
 * though the grammar writes plain digits and negative/garbled fields
 * already return {@code -1} invalid. Each field must now be plain
 * digits at both parsers; canonical forms are unchanged.
 */
class SkyPlusSignedTimeContractTest {

    @Test
    void g5PlusSignedAndSignedZeroTimesAreInvalid() {
        assertEquals(-1, SkyLayer.parseG5TimeTicks("+12:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:+30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("-0:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:-0"));
    }

    @Test
    void mcpatcherPlusSignedAndSignedZeroTimesAreInvalid() {
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("+12:30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:+30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:+45"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("-0:30:45"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:-0"));
    }

    @Test
    void validAndMalformedNeighbourFormsAreUnchanged() {
        assertEquals(0, SkyLayer.parseG5TimeTicks("6:00"));
        assertEquals(6500, SkyLayer.parseG5TimeTicks("12:30"));
        assertEquals(6500, SkyLayer.parseG5TimeTicks("012:030"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("-1:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:60"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:30:"));
        assertEquals(45000, SkyLayer.parseMcpatcherTimeSeconds("12:30"));
        assertEquals(45045, SkyLayer.parseMcpatcherTimeSeconds("12:30:45"));
        assertEquals(45045, SkyLayer.parseMcpatcherTimeSeconds("012:030:045"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("-1:30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:60"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:45:"));
    }
}
