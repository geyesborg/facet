package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Integer comment directives ({@code /* SHADOWRES:2048 *}{@code /}) write
 * plain decimal, like the shaders.properties integer directives. Bare
 * {@link Integer#parseInt} also accepted a leading {@code +} and
 * non-ASCII digits (Arabic-Indic/fullwidth) as canonical, installing
 * each instead of refusing log-and-drop like other garbled directives.
 * These pins hold the plain-integer seat: the Java/Unicode spellings
 * drop, plain decimal (including {@code 010} as ten and a minus) lands,
 * and overflow/garbage still refuse.
 */
class CommentIntNumericSpellingContractTest {

    private static int feed(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicInteger seen = new AtomicInteger(-999);
        holder.acceptCommentIntDirective("SHADOWRES", seen::set);
        holder.processCommentDirectives("/* SHADOWRES:" + value + " */");
        return seen.get();
    }

    @Test
    void javaAndUnicodeSpellingsAreDropped() {
        assertEquals(-999, feed("+2048"), "leading plus is not a plain integer");
        assertEquals(-999, feed("٢٠٤٨"), "Arabic-Indic digits are not ASCII digits");
        assertEquals(-999, feed("２０４８"), "fullwidth digits are not ASCII digits");
        assertEquals(-999, feed("2٠48"), "a mixed spelling is still garbled");
        assertEquals(-999, feed("+0"));
    }

    @Test
    void plainDecimalFormsStillLand() {
        assertEquals(2048, feed("2048"));
        assertEquals(10, feed("010"), "comment values are decimal, not GLSL octal");
        assertEquals(-1, feed("-1"));
        assertEquals(0, feed("0"));
        assertEquals(Integer.MAX_VALUE, feed("2147483647"));
    }

    @Test
    void overflowAndGarbageStillRefuse() {
        assertEquals(-999, feed("2147483648"), "overflow refuses");
        assertEquals(-999, feed("-2147483649"), "underflow refuses");
        assertEquals(-999, feed("0x800"), "hex is not a comment-directive integer");
        assertEquals(-999, feed("2048.0"));
        assertEquals(-999, feed("two-thousand"));
    }
}
