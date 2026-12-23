package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The shaderc wait knobs ({@code facet.shaderc.timeoutMs} /
 * {@code facet.shaderc.slotWaitMs}) resolve through the tree's numeric-knob
 * grammar: surrounding ASCII whitespace is ignored, so a padded
 * {@code " 0 "} is the value asked for (deadline disabled / instant refusal)
 * instead of {@code Long.getLong} silently resolving it to the 30 s / 120 s
 * default. Drives the pure production parse; each key's shipped default is
 * unchanged and no clamping is added.
 */
class ModShaderCompilerWaitGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheWaitAskedFor() {
        assertEquals(0L, ModShaderCompiler.shadercWaitMs(" 0 ", 30_000L));
        assertEquals(0L, ModShaderCompiler.shadercWaitMs("\t0\r\n", 120_000L));
        assertEquals(5_000L, ModShaderCompiler.shadercWaitMs(" 5000", 30_000L));
        assertEquals(240_000L, ModShaderCompiler.shadercWaitMs("240000 ", 120_000L));
    }

    @Test
    void canonicalValuesAndDecodeGrammarAreUnchanged() {
        assertEquals(30_000L, ModShaderCompiler.shadercWaitMs("30000", 30_000L));
        assertEquals(120_000L, ModShaderCompiler.shadercWaitMs("120000", 120_000L));
        assertEquals(0L, ModShaderCompiler.shadercWaitMs("0", 30_000L));
        assertEquals(-1L, ModShaderCompiler.shadercWaitMs("-1", 30_000L));
        assertEquals(16L, ModShaderCompiler.shadercWaitMs("0x10", 30_000L));
        assertEquals(8L, ModShaderCompiler.shadercWaitMs("010", 120_000L));
        assertEquals(12L, ModShaderCompiler.shadercWaitMs("+12", 30_000L));
        assertEquals(9_999_999_999L, ModShaderCompiler.shadercWaitMs("9999999999", 30_000L));
    }

    @Test
    void unsetAndUnrecognisedKeepEachKeysDefault() {
        assertEquals(30_000L, ModShaderCompiler.shadercWaitMs(null, 30_000L));
        assertEquals(120_000L, ModShaderCompiler.shadercWaitMs(null, 120_000L));
        assertEquals(30_000L, ModShaderCompiler.shadercWaitMs("", 30_000L));
        assertEquals(120_000L, ModShaderCompiler.shadercWaitMs("   ", 120_000L));
        assertEquals(30_000L, ModShaderCompiler.shadercWaitMs("garbage", 30_000L));
        assertEquals(120_000L, ModShaderCompiler.shadercWaitMs("\u20035", 120_000L));
        assertEquals(30_000L, ModShaderCompiler.shadercWaitMs("1\u001c", 30_000L));
        assertEquals(120_000L, ModShaderCompiler.shadercWaitMs("99999999999999999999", 120_000L));
    }
}
