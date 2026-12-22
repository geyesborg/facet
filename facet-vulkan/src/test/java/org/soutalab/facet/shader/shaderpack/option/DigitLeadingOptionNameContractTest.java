package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * A digit-leading name ({@code 123ABC}) is not a GLSL identifier: the define
 * cannot be referenced as a macro, but {@code takeWord} accepted it and a
 * matching {@code #ifdef 123ABC} confirmed a phantom boolean menu option.
 * Names containing digits after the first character are unchanged.
 */
class DigitLeadingOptionNameContractTest {

    @Test
    void digitLeadingDefineAndReferenceMintNoOption() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.of(
                "#define 123ABC",
                "#ifdef 123ABC",
                "#endif",
                "//#define 9LIVES // toggle",
                "#ifdef 9LIVES",
                "#endif"));

        assertTrue(source.getBooleanOptions().isEmpty(), source.getBooleanOptions().toString());
        assertFalse(source.getBooleanDefineReferences().containsKey("123ABC"));
        assertFalse(source.getBooleanDefineReferences().containsKey("9LIVES"));
    }

    @Test
    void namesWithLaterDigitsAreUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.of(
                "#define BLOOM2",
                "#ifdef BLOOM2",
                "#endif",
                "#define _QUALITY 1 // [1 2 3]"));

        assertEquals(1, source.getBooleanOptions().size());
        assertEquals("BLOOM2", source.getBooleanOptions().values().iterator().next().getName());
        assertTrue(source.getBooleanDefineReferences().containsKey("BLOOM2"));
        assertEquals(1, source.getStringOptions().size());
        assertEquals("_QUALITY", source.getStringOptions().values().iterator().next().getName());
    }
}
