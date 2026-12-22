package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * GLSL identifiers write ASCII letters, digits and underscores, but
 * {@code takeWord} accepted Unicode letters and digits, so a fullwidth
 * define/ifdef pair minted a phantom boolean menu option no shader line
 * can reference. Canonical names are unchanged.
 */
class UnicodeLetterOptionWordContractTest {

    @Test
    void fullwidthDefineAndReferenceMintNoOption() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.of(
                "#define \uFF33\uFF28\uFF21\uFF24\uFF2F\uFF37\uFF33",
                "#ifdef \uFF33\uFF28\uFF21\uFF24\uFF2F\uFF37\uFF33",
                "#endif",
                "//#define \uFF34\uFF2F\uFF27\uFF27\uFF2C\uFF25 // toggle",
                "#ifdef \uFF34\uFF2F\uFF27\uFF27\uFF2C\uFF25",
                "#endif"));

        assertTrue(source.getBooleanOptions().isEmpty(), source.getBooleanOptions().toString());
        assertFalse(source.getBooleanDefineReferences()
                .containsKey("\uFF33\uFF28\uFF21\uFF24\uFF2F\uFF37\uFF33"));
        assertFalse(source.getBooleanDefineReferences()
                .containsKey("\uFF34\uFF2F\uFF27\uFF27\uFF2C\uFF25"));
    }

    @Test
    void mixedUnicodeDigitSuffixMintsNoOption() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.of(
                "#define BLOOM\uFF12",
                "#ifdef BLOOM\uFF12",
                "#endif"));

        assertTrue(source.getBooleanOptions().isEmpty(), source.getBooleanOptions().toString());
        assertFalse(source.getBooleanDefineReferences().containsKey("BLOOM\uFF12"));
        assertFalse(source.getBooleanDefineReferences().containsKey("BLOOM"));
    }

    @Test
    void canonicalNamesAreUnchanged() {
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
