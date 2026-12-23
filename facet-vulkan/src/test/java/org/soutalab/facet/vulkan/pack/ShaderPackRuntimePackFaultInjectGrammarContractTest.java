package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The pack fault-injection frame ({@code facet.vulkan.packFaultInject})
 * resolves through the tree's numeric grammar: surrounding ASCII whitespace
 * is ignored, so a padded value arms the injection on the frame asked for
 * instead of {@code Integer.getInteger} silently resolving it to unset and
 * the fault never firing. Drives the raw-property production seam activation
 * uses.
 */
class ShaderPackRuntimePackFaultInjectGrammarContractTest {

    @Test
    void asciiPaddedValueArmsTheInjection() {
        assertEquals(3, ShaderPackRuntime.faultInjectAtFromProperty(" 3 "));
        assertEquals(12, ShaderPackRuntime.faultInjectAtFromProperty("\t12\r\n"));
        assertEquals(1, ShaderPackRuntime.faultInjectAtFromProperty(" 1"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(3, ShaderPackRuntime.faultInjectAtFromProperty("3"));
        assertEquals(16, ShaderPackRuntime.faultInjectAtFromProperty("0x10"));
        assertEquals(8, ShaderPackRuntime.faultInjectAtFromProperty("010"));
        assertEquals(8, ShaderPackRuntime.faultInjectAtFromProperty("+8"));
    }

    @Test
    void unsetUnrecognisedAndNonPositiveStayDisarmed() {
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty(null));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty("garbage"));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty(""));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty("99999999999999999999"));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty("0"));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty(" -5 "));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty("\u20033"));
        assertEquals(0, ShaderPackRuntime.faultInjectAtFromProperty("3\u001c"));
    }
}
