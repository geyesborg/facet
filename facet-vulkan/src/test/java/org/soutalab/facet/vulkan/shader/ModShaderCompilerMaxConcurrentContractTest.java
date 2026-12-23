package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Shaderc compile-cap resolution: {@code -Dfacet.shaderc.maxConcurrent=<n>} is read directly,
 * like its {@code timeoutMs} / {@code slotWaitMs} siblings, instead of only through the
 * {@code facet.debug.probes} token list. The probes token remains the fallback, an unrecognised
 * direct value falls through to it, and the cap never resolves below 1 (a cap of 0 or less
 * would make every compile wait out the slot wait and then refuse).
 */
class ModShaderCompilerMaxConcurrentContractTest {

    @Test
    void theDirectPropertyWinsOverTheProbesToken() {
        assertEquals(1, ModShaderCompiler.maxConcurrentCompiles("1", 8));
        assertEquals(2, ModShaderCompiler.maxConcurrentCompiles(" 2 ", 8));
        assertEquals(3, ModShaderCompiler.maxConcurrentCompiles("\t3\r\n", null));
    }

    @Test
    void theProbesTokenAndDefaultStillApplyWithoutADirectValue() {
        assertEquals(8, ModShaderCompiler.maxConcurrentCompiles(null, 8));
        assertEquals(4, ModShaderCompiler.maxConcurrentCompiles(null, null));
        assertEquals(4, ModShaderCompiler.maxConcurrentCompiles("", null));
        assertEquals(4, ModShaderCompiler.maxConcurrentCompiles("   ", null));
    }

    @Test
    void anUnrecognisedDirectValueFallsThroughInsteadOfPinningTheDefault() {
        assertEquals(8, ModShaderCompiler.maxConcurrentCompiles("many", 8));
        assertEquals(4, ModShaderCompiler.maxConcurrentCompiles("many", null));
        assertEquals(8, ModShaderCompiler.maxConcurrentCompiles("\u001c1", 8));
        assertEquals(8, ModShaderCompiler.maxConcurrentCompiles("1\u2003", 8));
    }

    @Test
    void theCapNeverResolvesBelowOne() {
        assertEquals(1, ModShaderCompiler.maxConcurrentCompiles("0", null));
        assertEquals(1, ModShaderCompiler.maxConcurrentCompiles("-2", null));
        assertEquals(1, ModShaderCompiler.maxConcurrentCompiles(null, 0));
        assertEquals(1, ModShaderCompiler.maxConcurrentCompiles(null, -1));
    }
}
