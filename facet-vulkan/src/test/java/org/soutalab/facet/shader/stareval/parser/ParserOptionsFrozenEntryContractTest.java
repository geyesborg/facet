package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@code ParserOptions.Builder.setTokenRules(null)} filed the null
 * silently, so the frozen options carried a null rule set that only
 * surfaced unnamed when {@code Tokenizer} first consulted it. A null
 * operator was likewise only refused inside
 * {@code OpResolver.Builder.multiChar}, after {@code computeIfAbsent}
 * had already filed an empty builder for the first character, so a
 * later {@code build()} died on a phantom empty resolver. A null or
 * empty operator string died unnamed in {@code charAt(0)}. The
 * builder now refuses each of these by name before its tables change.
 */
class ParserOptionsFrozenEntryContractTest {

    @Test
    void nullTokenRulesRefuseByNameAndKeepTheDefault() {
        ParserOptions.Builder builder = new ParserOptions.Builder();
        NullPointerException e =
            assertThrows(NullPointerException.class, () -> builder.setTokenRules(null));
        assertEquals("tokenRules", e.getMessage());
        assertNotNull(builder.build().getTokenRules());
    }

    @Test
    void nullOperatorRefusesBeforeFilingAnEmptyBuilder() {
        ParserOptions.Builder builder = new ParserOptions.Builder();
        NullPointerException e =
            assertThrows(NullPointerException.class, () -> builder.addUnaryOp("-", null));
        assertEquals("op", e.getMessage());
        assertThrows(NullPointerException.class, () -> builder.addBinaryOp("+", null));
        // Nothing was filed, so build() succeeds and the real
        // registrations still land afterwards.
        assertNotNull(builder.build());
        builder.addUnaryOp("-", new UnaryOp("-"));
        builder.addBinaryOp("+", new BinaryOp("+", 1));
        assertNotNull(builder.build());
    }

    @Test
    void nullOrEmptyOperatorStringRefusesByName() {
        ParserOptions.Builder builder = new ParserOptions.Builder();
        NullPointerException e = assertThrows(
            NullPointerException.class, () -> builder.addUnaryOp(null, new UnaryOp("-")));
        assertEquals("s", e.getMessage());
        assertThrows(
            NullPointerException.class, () -> builder.addBinaryOp(null, new BinaryOp("+", 1)));
        assertThrows(
            IllegalArgumentException.class, () -> builder.addUnaryOp("", new UnaryOp("-")));
        assertThrows(
            IllegalArgumentException.class, () -> builder.addBinaryOp("", new BinaryOp("+", 1)));
        assertNotNull(builder.build());
    }

    @Test
    void ordinaryBuilderIsUnchanged() {
        ParserOptions.Builder builder = new ParserOptions.Builder();
        builder.addUnaryOp("-", new UnaryOp("-"));
        builder.addBinaryOp("+", new BinaryOp("+", 1));
        builder.addBinaryOp("<=", new BinaryOp("<=", 2));
        builder.setTokenRules(ParserOptions.TokenRules.DEFAULT);
        ParserOptions options = builder.build();
        assertEquals(ParserOptions.TokenRules.DEFAULT, options.getTokenRules());
        assertNotNull(options.getUnaryOpResolver('-'));
        assertNotNull(options.getBinaryOpResolver('+'));
        assertNotNull(options.getBinaryOpResolver('<'));
    }
}
