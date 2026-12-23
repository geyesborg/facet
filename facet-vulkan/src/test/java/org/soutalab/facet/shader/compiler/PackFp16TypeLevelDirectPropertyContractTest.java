package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The registered direct {@code -Dfacet.pack.fp16TypeLevel} switch must be read
 * directly, not only as a {@code facet.debug.probes} token: the probe-only
 * read silently ignored the direct form, so the value-level FP16 pass ran
 * instead of the type-level rewrite (#643) the leg asked for. Drives the pure
 * selection seam the compile path reads through: a non-blank direct value
 * wins, an ASCII-blank direct value falls through to the probe token, and
 * probe-only configurations resolve exactly as before.
 */
class PackFp16TypeLevelDirectPropertyContractTest {

    @Test
    void directValueWinsOverProbeToken() {
        assertTrue(PackSpirvCompiler.fp16TypeLevel("true", null));
        assertTrue(PackSpirvCompiler.fp16TypeLevel("1", "false"));
        assertTrue(PackSpirvCompiler.fp16TypeLevel(" TRUE ", "false"));
        assertFalse(PackSpirvCompiler.fp16TypeLevel("false", "true"));
        assertFalse(PackSpirvCompiler.fp16TypeLevel("0", "true"));
    }

    @Test
    void probeOnlyConfigurationsResolveAsBefore() {
        assertTrue(PackSpirvCompiler.fp16TypeLevel(null, "true"));
        assertTrue(PackSpirvCompiler.fp16TypeLevel(null, "1"));
        assertFalse(PackSpirvCompiler.fp16TypeLevel(null, "false"));
        assertFalse(PackSpirvCompiler.fp16TypeLevel(null, null));
        assertFalse(PackSpirvCompiler.fp16TypeLevel(null, "yes"));
    }

    @Test
    void asciiBlankDirectValueFallsThroughToProbe() {
        for (String blank : new String[] {"", " ", "\t\r\n", "\u000b\f"}) {
            assertTrue(PackSpirvCompiler.fp16TypeLevel(blank, "true"), blank);
            assertFalse(PackSpirvCompiler.fp16TypeLevel(blank, null), blank);
        }
    }

    @Test
    void presentButUnrecognisedDirectValueStillWinsAndStaysOff() {
        for (String value : new String[] {"yes", "off", "2", "tru\u017fe",
                "\u0001", "\u2003", "\u0001true", "true\u2003"}) {
            assertFalse(PackSpirvCompiler.fp16TypeLevel(value, "true"), value);
        }
    }
}
