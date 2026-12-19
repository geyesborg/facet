package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reference confirmation gates boolean {@code #define} options: one is only
 * configurable when the pack {@code #ifdef}-tests it. A boolean {@code const}
 * option is used as a GLSL variable and is never {@code #ifdef}-tested, so
 * applying the same gate to it dropped it from the option set entirely — no
 * menu entry, vacuous profile matches, saved overrides ignored — while its
 * string-const siblings were admitted unconditionally.
 */
class OptionAnnotatedSourceConstBooleanContractTest {

    private static final AbsolutePackPath PATH =
            AbsolutePackPath.fromAbsolutePath("/const-boolean-option-test");

    @Test
    void constBooleanReachesOptionSetWithoutIfdefReference() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const bool shadowHardwareFiltering = true; // [true false]\n");

        OptionSet set = source.getOptionSet(PATH, Set.of());

        assertTrue(set.getBooleanOptions().containsKey("shadowHardwareFiltering"),
                "a const bool needs no #ifdef reference to be configurable");
        assertTrue(set.getBooleanOptions().get("shadowHardwareFiltering")
                .getOption().getDefaultValue());
    }

    @Test
    void defineBooleanStillNeedsIfdefReference() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#define FEATURE // [true false]\n");

        assertFalse(source.getOptionSet(PATH, Set.of())
                        .getBooleanOptions().containsKey("FEATURE"),
                "an unreferenced boolean #define stays unconfirmed");
        assertTrue(source.getOptionSet(PATH, Set.of("FEATURE"))
                .getBooleanOptions().containsKey("FEATURE"));
    }

    @Test
    void constBooleanAndDefineBooleanCoexist() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const bool shadowtexMipmap = false; // [true false]\n"
                        + "#define FEATURE // [true false]\n"
                        + "#ifdef FEATURE\n#endif\n");

        OptionSet set = source.getOptionSet(PATH, Set.of("FEATURE"));

        assertTrue(set.getBooleanOptions().containsKey("shadowtexMipmap"));
        assertTrue(set.getBooleanOptions().containsKey("FEATURE"));
    }
}
