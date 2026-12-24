package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The four registration tables {@code DispatchingDirectiveHolder} iterates
 * (string/int/float comment directives and uniform directives) were
 * HashMaps, so a source carrying several registered keys dispatched its
 * consumers in hash-bucket order instead of the order the directive
 * holders registered them in - the order PackShadowDirectives /
 * PackRenderTargetDirectives declare their keys, and the order any
 * consumer side effects and malformed-value warnings came out in. The
 * const tables beside them are lookup-only and stay HashMaps.
 *
 * <p>The name list below hashes into a different bucket order than its
 * registration order at the default table capacity, so each pin fails on
 * the old HashMap tables and passes only if dispatch follows
 * registration.
 */
class DispatchingDirectiveOrderContractTest {

    private static final List<String> NAMES = List.of(
            "ALPHAONE", "BRAVOTWO", "CHARLIETHREE", "DELTAFOUR",
            "ECHOFOUR", "FOXTROTSIX", "GOLFSEVEN", "HOTELEIGHT");

    private static String commentSource() {
        StringBuilder source = new StringBuilder();
        for (String name : NAMES) {
            source.append("/* ").append(name).append(":1 */\n");
        }
        return source.toString();
    }

    @Test
    void stringCommentConsumersDispatchInRegistrationOrder() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        List<String> seen = new ArrayList<>();
        for (String name : NAMES) {
            holder.acceptCommentStringDirective(name, value -> seen.add(name));
        }

        holder.processCommentDirectives(commentSource());

        assertEquals(NAMES, seen);
    }

    @Test
    void intCommentConsumersDispatchInRegistrationOrder() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        List<String> seen = new ArrayList<>();
        for (String name : NAMES) {
            holder.acceptCommentIntDirective(name, value -> seen.add(name));
        }

        holder.processCommentDirectives(commentSource());

        assertEquals(NAMES, seen);
    }

    @Test
    void floatCommentConsumersDispatchInRegistrationOrder() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        List<String> seen = new ArrayList<>();
        for (String name : NAMES) {
            holder.acceptCommentFloatDirective(name, value -> seen.add(name));
        }

        holder.processCommentDirectives(commentSource());

        assertEquals(NAMES, seen);
    }

    @Test
    void uniformConsumersDispatchInRegistrationOrder() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        List<String> seen = new ArrayList<>();
        StringBuilder source = new StringBuilder();
        for (String name : NAMES) {
            holder.acceptUniformDirective(name, () -> seen.add(name));
            source.append("uniform sampler2D ").append(name).append(";\n");
        }

        holder.processUniformDirectives(source.toString());

        assertEquals(NAMES, seen);
    }

    @Test
    void reRegisteringANameReplacesItsConsumerAndKeepsItsPosition() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        List<String> seen = new ArrayList<>();
        holder.acceptCommentStringDirective("ALPHAONE", value -> seen.add("ALPHAONE"));
        holder.acceptCommentStringDirective("BRAVOTWO", value -> seen.add("stale BRAVOTWO"));
        holder.acceptCommentStringDirective("CHARLIETHREE", value -> seen.add("CHARLIETHREE"));
        holder.acceptCommentStringDirective("BRAVOTWO", value -> seen.add("BRAVOTWO"));

        holder.processCommentDirectives(
                "/* ALPHAONE:1 */\n/* BRAVOTWO:1 */\n/* CHARLIETHREE:1 */\n");

        assertEquals(List.of("ALPHAONE", "BRAVOTWO", "CHARLIETHREE"), seen);
    }
}
