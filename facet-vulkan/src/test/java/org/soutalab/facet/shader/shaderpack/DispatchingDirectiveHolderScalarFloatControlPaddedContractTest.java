package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Scalar float directive values are ASCII-trimmed by their parsers, so a
 * control pad stays attached to the token. Feeding that token straight to
 * {@code Float.parseFloat} landed it as canonical, because parseFloat trims
 * every control at or below space itself, while the int seats and the
 * vec-component seat already refuse such a pad. Both scalar float seats
 * (comment and const) must refuse it the same way.
 */
class DispatchingDirectiveHolderScalarFloatControlPaddedContractTest {

    private static Float commentFloat(String source) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Float> seen = new AtomicReference<>();
        holder.acceptCommentFloatDirective("SHADOWFOV", seen::set);
        holder.processCommentDirectives(source);
        return seen.get();
    }

    private static Float constFloat(String line) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Float> seen = new AtomicReference<>();
        holder.acceptConstFloatDirective("shadowDistance", seen::set);
        ConstDirectiveParser.findDirectiveInLine(line)
                .ifPresent(holder::processDirective);
        return seen.get();
    }

    @Test
    void canonicalFormsUnchanged() {
        assertEquals(90.0f, commentFloat("/* SHADOWFOV:90.0 */"));
        assertEquals(90.0f, commentFloat("/* SHADOWFOV: 90.0 */"));
        assertEquals(128.0f, constFloat("const float shadowDistance = 128.0;"));
        assertNull(commentFloat("/* SHADOWFOV:ninety */"));
        assertNull(constFloat("const float shadowDistance = ninety;"));
    }

    @Test
    void controlPaddedScalarFloatRefuses() {
        assertNull(commentFloat("/* SHADOWFOV:\u001c90.0 */"), "FS pad");
        assertNull(commentFloat("/* SHADOWFOV:90.0\u001f */"), "US pad");
        assertNull(commentFloat("/* SHADOWFOV:\u000190.0 */"), "control pad");
        assertNull(commentFloat("/* SHADOWFOV:\u200390.0 */"), "em-space pad");
        assertNull(constFloat("const float shadowDistance = \u0001128.0;"),
                "const control pad");
        assertNull(constFloat("const float shadowDistance = \u001c128.0;"),
                "const FS pad");
    }
}
