package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Canonical blend-factor names resolve by exact switch instead of
 * {@code valueOf} in a try/catch, so a mixed-case or mistyped pack
 * spelling no longer throws and catches an
 * {@code IllegalArgumentException} before the normalising fallback or
 * the refusal. Every spelling resolves or refuses exactly as before:
 * canonical, camelCase, lower-case and mixed-case underscore forms
 * resolve, garbage, padded and Unicode-lookalike spellings refuse,
 * and null still throws {@code NullPointerException}.
 */
class BlendModeFunctionExactSwitchContractTest {

    @Test
    void everyCanonicalNameResolves() {
        for (final BlendModeFunction fn : BlendModeFunction.values()) {
            assertEquals(Optional.of(fn), BlendModeFunction.fromString(fn.name()), fn.name());
        }
    }

    @Test
    void lowerAndMixedCaseSpellingsStillResolve() {
        for (final BlendModeFunction fn : BlendModeFunction.values()) {
            final String lower = fn.name().toLowerCase(Locale.ROOT);
            assertEquals(Optional.of(fn), BlendModeFunction.fromString(lower), lower);
            final String mixed = Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
            assertEquals(Optional.of(fn), BlendModeFunction.fromString(mixed), mixed);
        }
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("srcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("OneMinusSrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlpha_saturate"));
    }

    @Test
    void garbagePaddedUnicodeAndNullStillRefuse() {
        assertTrue(BlendModeFunction.fromString("sometimes").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcalpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("src__alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("").isEmpty());
        assertTrue(BlendModeFunction.fromString(" SRC_ALPHA").isEmpty());
        assertTrue(BlendModeFunction.fromString("SRC_ALPHA ").isEmpty());
        assertTrue(BlendModeFunction.fromString("ſrcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("ſRC_ALPHA").isEmpty());
        assertThrows(NullPointerException.class, () -> BlendModeFunction.fromString(null));
    }
}
