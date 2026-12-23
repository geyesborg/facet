package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code iris.dimensionCacheSize} resolves through the tree's numeric-knob
 * grammar: surrounding ASCII whitespace is ignored, so a padded
 * {@code " 0 "} disables the dimension cache as asked instead of
 * {@code Integer.getInteger} silently resolving it to the default 12.
 * Drives the pure production parse; the shipped default, the 0-disables
 * rule and the minimum effective size of 3 are unchanged.
 */
class ShaderPackDimensionCacheSizeGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheSizeAskedFor() {
        assertEquals(0, ShaderPack.resolveDimensionCacheSize(" 0 "));
        assertEquals(24, ShaderPack.resolveDimensionCacheSize("\t24\r\n"));
        assertEquals(6, ShaderPack.resolveDimensionCacheSize(" 6"));
        assertEquals(6, ShaderPack.resolveDimensionCacheSize("6 "));
    }

    @Test
    void canonicalValuesDecodeGrammarAndClampsAreUnchanged() {
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("12"));
        assertEquals(0, ShaderPack.resolveDimensionCacheSize("0"));
        assertEquals(3, ShaderPack.resolveDimensionCacheSize("1"));
        assertEquals(3, ShaderPack.resolveDimensionCacheSize("2"));
        assertEquals(3, ShaderPack.resolveDimensionCacheSize("3"));
        assertEquals(0, ShaderPack.resolveDimensionCacheSize("-5"));
        assertEquals(16, ShaderPack.resolveDimensionCacheSize("0x10"));
        assertEquals(8, ShaderPack.resolveDimensionCacheSize("010"));
        assertEquals(9, ShaderPack.resolveDimensionCacheSize("+9"));
    }

    @Test
    void unsetAndUnrecognisedKeepTodaysDefaultTwelve() {
        assertEquals(12, ShaderPack.resolveDimensionCacheSize(null));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize(""));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("   "));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("garbage"));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("\u20030"));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("0\u001c"));
        assertEquals(12, ShaderPack.resolveDimensionCacheSize("9999999999"));
    }
}
