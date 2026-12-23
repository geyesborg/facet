package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The registered direct {@code -Dfacet.pack.noFp16} kill switch must be read
 * directly, not only as a {@code facet.debug.probes} token: the probe-only
 * read silently ignored the direct form, so FP16 lowering still ran with the
 * switch set. Drives the pure selection seam the compile path reads through:
 * a non-blank direct value wins, an ASCII-blank direct value falls through to
 * the probe token, and probe-only configurations resolve exactly as before.
 */
class PackNoFp16DirectPropertyContractTest {

    @Test
    void directValueWinsOverProbeToken() {
        assertTrue(PackSpirvCompiler.noFp16("true", null));
        assertTrue(PackSpirvCompiler.noFp16("1", "false"));
        assertTrue(PackSpirvCompiler.noFp16(" TRUE ", "false"));
        assertFalse(PackSpirvCompiler.noFp16("false", "true"));
        assertFalse(PackSpirvCompiler.noFp16("0", "true"));
    }

    @Test
    void probeOnlyConfigurationsResolveAsBefore() {
        assertTrue(PackSpirvCompiler.noFp16(null, "true"));
        assertTrue(PackSpirvCompiler.noFp16(null, "1"));
        assertFalse(PackSpirvCompiler.noFp16(null, "false"));
        assertFalse(PackSpirvCompiler.noFp16(null, null));
        assertFalse(PackSpirvCompiler.noFp16(null, "yes"));
    }

    @Test
    void asciiBlankDirectValueFallsThroughToProbe() {
        for (String blank : new String[] {"", " ", "\t\r\n", "\u000b\f"}) {
            assertTrue(PackSpirvCompiler.noFp16(blank, "true"), blank);
            assertFalse(PackSpirvCompiler.noFp16(blank, null), blank);
        }
    }

    @Test
    void presentButUnrecognisedDirectValueStillWinsAndStaysOff() {
        for (String value : new String[] {"yes", "off", "2", "tru\u017fe",
                "\u0001", "\u2003", "\u0001true", "true\u2003"}) {
            assertFalse(PackSpirvCompiler.noFp16(value, "true"), value);
        }
    }
}
