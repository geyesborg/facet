package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Contract: restoring renamed reserved words in one pass gives exactly what
 * the old sequence of whole-shader {@code String.replace} passes gave,
 * including the version gate, sampler-before-sample order, doubled prefixes,
 * and returning the source untouched when nothing restores.
 */
class GlslTransformUtilsRestoreSinglePassContractTest {

    private static final String P = "glsm_renamed_";

    /** The old sequential form, kept as the oracle. */
    private static String sequential(String source, int targetVersion) {
        if (!source.contains(P)) {
            return source;
        }
        source = source.replace(P + "texture", "texture");
        source = source.replace(P + "new", "new");
        if (targetVersion < 400) {
            source = source.replace(P + "sampler", "sampler");
            source = source.replace(P + "sample", "sample");
        }
        return source;
    }

    @Test
    void matchesSequentialOracleOnMixedSources() {
        String[] sources = {
            P + "texture " + P + "new " + P + "sampler " + P + "sample",
            "float " + P + "sample = " + P + "texture2D(" + P + "sampler2D);",
            P + "unknown " + P + "texturex " + P + "newer " + P + "samples",
            P + P + "texture " + P + P + "new " + P + P + "sample",
            "glsm_renamed " + P + " glsm_" + P + "texture",
            P + "sampler" + P + "sample" + P + "texture" + P + "new",
            "no renamed identifiers at all",
            "",
        };
        for (String source : sources) {
            for (int version : new int[] {330, 399, 400, 450}) {
                assertEquals(sequential(source, version),
                        GlslTransformUtils.restoreReservedWords(source, version),
                        source + " @" + version);
            }
        }
    }

    @Test
    void doubledPrefixBeforeSamplerRestoresBelowVersion400() {
        // The old sampler pass left prefix+"sampler", which the sample pass
        // then matched as prefix+"sample" plus the trailing "r".
        assertEquals("sampler",
                GlslTransformUtils.restoreReservedWords(P + P + "sampler", 330));
        assertEquals(P + P + "sampler",
                GlslTransformUtils.restoreReservedWords(P + P + "sampler", 400));
        assertEquals(P + "sampler",
                GlslTransformUtils.restoreReservedWords(P + P + P + "sampler", 330));
    }

    @Test
    void nothingToRestoreReturnsTheSourceUntouched() {
        String plain = "void main() { float sample = 1.0; }";
        assertSame(plain, GlslTransformUtils.restoreReservedWords(plain, 330));
        String prefixOnly = "float " + P + "unknown = 1.0;";
        assertSame(prefixOnly,
                GlslTransformUtils.restoreReservedWords(prefixOnly, 330));
        String gated = "uniform " + P + "sampler s; float " + P + "sample;";
        assertSame(gated, GlslTransformUtils.restoreReservedWords(gated, 400));
    }

    @Test
    void nullSourceIsRefused() {
        assertThrows(NullPointerException.class,
                () -> GlslTransformUtils.restoreReservedWords(null, 330));
    }
}
