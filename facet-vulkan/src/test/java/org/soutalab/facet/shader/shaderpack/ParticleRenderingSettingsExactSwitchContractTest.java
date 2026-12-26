package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 268 under #1822: {@code ParticleRenderingSettings.fromString}
 * resolved names with {@code valueOf} inside a try/catch, so every
 * mistyped pack spelling threw and caught an
 * {@code IllegalArgumentException} before the invalid-settings warning
 * and refusal. The exact switch warns and refuses without throwing;
 * canonical names, every other spelling, and null behave as before.
 */
class ParticleRenderingSettingsExactSwitchContractTest {

    @Test
    void everyCanonicalNameResolvesToItself() {
        for (ParticleRenderingSettings settings
                : ParticleRenderingSettings.values()) {
            assertEquals(Optional.of(settings),
                    ParticleRenderingSettings.fromString(settings.name()));
        }
        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE),
                ParticleRenderingSettings.fromString("BEFORE"));
        assertEquals(Optional.of(ParticleRenderingSettings.AFTER),
                ParticleRenderingSettings.fromString("AFTER"));
    }

    @Test
    void nonCanonicalSpellingsStayEmpty() {
        for (String name : new String[] {
                "before", "Before", "MIXED_", "BEFOREX",
                " BEFORE", "AFTER ", "", "MIXED\n",
                // Unicode lookalikes never fold onto a canonical name:
                // dotless i in MIXED, fullwidth B.
                "M\u0131XED", "\uFF22EFORE"}) {
            assertTrue(ParticleRenderingSettings.fromString(name).isEmpty(),
                    name);
        }
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> ParticleRenderingSettings.fromString(null));
    }
}
