package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The tokenizer cut a two-character substring out of the expression and ran up to six
 * {@code equals} checks against it for every operator character, single operators included,
 * then allocated a fresh one-character string for each single operator. Operators are now
 * matched by char and reuse the literal operator text. Token kinds, texts, positions and
 * the unsupported-single-operator refusals are unchanged.
 */
class CemExprOperatorMatchContractTest {

    private static List<String> texts(String expr) {
        return CemExprTokenizer.tokenize(expr).stream()
                .map(t -> t.kind() + ":" + t.text() + "@" + t.position())
                .toList();
    }

    @Test
    void twoCharacterOperatorsStayOneToken() {
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:&&@1", "IDENT:b@3", "OPERATOR:||@4",
                "IDENT:c@6", "OPERATOR:>=@7", "NUMBER:1@9", "OPERATOR:<=@10",
                "NUMBER:2@12", "OPERATOR:==@13", "NUMBER:3@15", "OPERATOR:!=@16",
                "NUMBER:4@18", "EOF:@19"),
                texts("a&&b||c>=1<=2==3!=4"));
    }

    @Test
    void singleOperatorsKeepTheirTextAndPosition() {
        assertEquals(List.of(
                "NUMBER:1@0", "OPERATOR:+@1", "NUMBER:2@2", "OPERATOR:-@3",
                "NUMBER:3@4", "OPERATOR:*@5", "NUMBER:4@6", "OPERATOR:/@7",
                "NUMBER:5@8", "OPERATOR:%@9", "NUMBER:6@10", "EOF:@11"),
                texts("1+2-3*4/5%6"));
        assertEquals(List.of(
                "OPERATOR:!@0", "IDENT:a@1", "OPERATOR:>@2", "IDENT:b@3",
                "OPERATOR:<@4", "IDENT:c@5", "EOF:@6"),
                texts("!a>b<c"));
    }

    @Test
    void lookalikeRunsSplitExactlyAsBefore() {
        // a longer run is the longest operator first, then the remainder
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:>@1", "OPERATOR:>=@2", "IDENT:b@4", "EOF:@5"),
                texts("a>>=b"));
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:<@1", "OPERATOR:<=@2", "IDENT:b@4", "EOF:@5"),
                texts("a<<=b"));
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:!@1", "OPERATOR:!@2", "IDENT:b@3", "EOF:@4"),
                texts("a!!b"));
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:>@1", "EOF:@2"), texts("a>"));
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:>=@1", "EOF:@3"), texts("a>="));
        assertEquals(List.of(
                "IDENT:a@0", "OPERATOR:!@1", "EOF:@2"), texts("a!"));
    }

    @Test
    void unsupportedSingleOperatorsStillRefuse() {
        for (String expr : new String[] {
                "&", "|", "=", "a&b", "a|b", "a=b", "a&", "a|", "a=",
                "a&&&b", "a|||b", "a===b", "a!==b", "a>==b", "a<==b",
                "a> =b", "a! =b", "a& =b", "a>&b", "a<&b", "a=&b"}) {
            assertThrows(CemParseException.class,
                    () -> CemExprTokenizer.tokenize(expr), expr);
        }
    }
}
