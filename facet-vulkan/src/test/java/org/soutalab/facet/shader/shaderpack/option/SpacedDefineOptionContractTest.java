package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whitespace between '#' and the directive name is legal GLSL
 * preprocessor spelling. Option discovery only recognised the glued
 * spelling, so "# define BLOOM" with "# ifdef BLOOM", the
 * commented-out "//# define FOG" default-off form, and
 * "# define QUALITY 2 // [1 2 3]" never became configurable options
 * while the glued spellings beside them did. These pins run the
 * spaced forms through OptionAnnotatedSource, including the toggle
 * edit keeping the spaced spelling; lookalikes stay non-options.
 */
class SpacedDefineOptionContractTest {

    @Test
    void spacedBooleanDefineAndReferenceAreDiscovered() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "# define BLOOM\n# ifdef BLOOM\n#endif\n");
        assertEquals(1, source.getBooleanOptions().size());
        BooleanOption option = source.getBooleanOptions().values().iterator().next();
        assertEquals("BLOOM", option.getName());
        assertTrue(option.getDefaultValue());
        assertTrue(source.getBooleanDefineReferences().containsKey("BLOOM"));
    }

    @Test
    void spacedCommentedDefineIsDefaultOff() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "//# define FOG\n# ifndef FOG\n#endif\n");
        assertEquals(1, source.getBooleanOptions().size());
        BooleanOption option = source.getBooleanOptions().values().iterator().next();
        assertEquals("FOG", option.getName());
        assertFalse(option.getDefaultValue());
        assertTrue(source.getBooleanDefineReferences().containsKey("FOG"));
    }

    @Test
    void spacedStringDefineIsDiscovered() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "# define QUALITY 2 // [1 2 3]\n");
        assertEquals(1, source.getStringOptions().size());
        StringOption option = source.getStringOptions().values().iterator().next();
        assertEquals("QUALITY", option.getName());
        assertEquals("2", option.getDefaultValue());
        assertEquals(java.util.List.of("1", "2", "3"), option.getAllowedValues());
    }

    @Test
    void gluedNeighboursUnchangedAndLookalikesRefused() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#define SHADOWS\n#ifdef SHADOWS\n#endif\n# defineX NOPE\n# ifdefX NOPE\n");
        assertEquals(1, source.getBooleanOptions().size());
        assertEquals("SHADOWS",
                source.getBooleanOptions().values().iterator().next().getName());
        assertFalse(source.getBooleanDefineReferences().containsKey("NOPE"));
    }

    @Test
    void togglingASpacedDefineKeepsItsSpelling() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "//# define FOG\n# ifndef FOG\n#endif\n");
        OptionSet set = source.getOptionSet(
                AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh"), Set.of("FOG"));
        MutableOptionValues values = new MutableOptionValues(set, Map.of("FOG", "true"));
        String applied = source.apply(values);
        assertTrue(applied.startsWith("# define FOG\n"), applied);
    }
}
