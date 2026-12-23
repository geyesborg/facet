package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Const and comment float values write GLSL/plain decimal. Bare
 * {@link Float#parseFloat} also accepted the Java-only
 * {@code Infinity}/{@code NaN} words, hex float ({@code 0x1.8p1})
 * and the {@code d}/{@code D} double suffix as canonical, installing
 * each instead of refusing log-and-drop like other garbled
 * directives. These pins hold the float-component seat: the Java
 * spellings drop, plain forms (sign, fraction, exponent, f/F suffix)
 * land, and garbage still refuses.
 */
class FloatComponentNumericSpellingContractTest {

    private static Float feedComment(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Float> seen = new AtomicReference<>();
        holder.acceptCommentFloatDirective("WETNESS", seen::set);
        holder.processCommentDirectives("/* WETNESS:" + value + " */");
        return seen.get();
    }

    private static Float feedConst(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Float> seen = new AtomicReference<>();
        holder.acceptConstFloatDirective("shadowDistance", seen::set);
        for (ConstDirectiveParser.ConstDirective directive
                : ConstDirectiveParser.findDirectives("const float shadowDistance = " + value + ";")) {
            holder.processDirective(directive);
        }
        return seen.get();
    }

    @Test
    void javaSpellingsAreDropped() {
        assertNull(feedComment("Infinity"), "Infinity word is not a float spelling");
        assertNull(feedComment("+Infinity"));
        assertNull(feedComment("-Infinity"));
        assertNull(feedComment("NaN"), "NaN word is not a float spelling");
        assertNull(feedComment("+NaN"));
        assertNull(feedComment("0x1.8p1"), "hex float is not a GLSL/comment spelling");
        assertNull(feedComment("0x1p4"));
        assertNull(feedComment("1.0d"), "d suffix is the Java double spelling");
        assertNull(feedComment("1d"));
        assertNull(feedComment("1.0D"));
        assertNull(feedConst("Infinity"));
        assertNull(feedConst("NaN"));
        assertNull(feedConst("0x1.8p1"));
        assertNull(feedConst("1.0d"));
    }

    @Test
    void plainFormsStillLand() {
        assertEquals(1.0f, feedComment("1.0"));
        assertEquals(128.0f, feedComment("128"));
        assertEquals(-0.5f, feedComment("-0.5"));
        assertEquals(2.5f, feedComment("+2.5"));
        assertEquals(0.5f, feedComment(".5"));
        assertEquals(5.0f, feedComment("5."));
        assertEquals(1000.0f, feedComment("1e3"));
        assertEquals(0.015f, feedComment("1.5E-2"));
        assertEquals(1.0f, feedComment("1.0f"), "f suffix stays accepted");
        assertEquals(1.0f, feedComment("1.0F"), "F suffix stays accepted");
        assertEquals(128.0f, feedConst("128.0"));
        assertEquals(-0.5f, feedConst("-0.5"));
    }

    @Test
    void garbageStillRefuses() {
        assertNull(feedComment("1.0e"));
        assertNull(feedComment("."));
        assertNull(feedComment("e5"));
        assertNull(feedComment("1.0x"));
        assertNull(feedComment("--1.0"));
        assertNull(feedComment("1_0.0"));
    }
}
