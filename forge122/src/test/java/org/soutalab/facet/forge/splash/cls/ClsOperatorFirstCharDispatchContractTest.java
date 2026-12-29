package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf fix for seat 283 under #1822: the expression
 * parser recognised operators by probing every spelling with
 * {@code startsWith} in list order — eighteen probes for a binary
 * operator check (all eighteen failing on the common no-operator
 * return at end, {@code )}, {@code ,} or {@code :}) and four for a
 * unary check on every operand. The first character now decides
 * which spellings can match, longest first within each group, so
 * {@code >>>} still wins over {@code >>} and {@code <=} over
 * {@code <}. Token rulings, whitespace skipping and refusals are
 * unchanged.
 */
class ClsOperatorFirstCharDispatchContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> List.copyOf(arguments));
    }

    @Test
    void longestSpellingWinsWithinEachFirstCharacter() {
        assertEquals(4611686018427387902L, evaluate("-8>>>2"));
        assertEquals(-2L, evaluate("-8>>2"));
        assertEquals(32L, evaluate("8<<2"));
        assertEquals(true, evaluate("2<=2"));
        assertEquals(false, evaluate("2>=3"));
        assertEquals(true, evaluate("2<3"));
        assertEquals(false, evaluate("2>3"));
        assertEquals(true, evaluate("2==2"));
        assertEquals(true, evaluate("2!=3"));
        assertEquals(true, evaluate("true&&true"));
        assertEquals(true, evaluate("false||true"));
        assertEquals(2L, evaluate("3&6"));
        assertEquals(7L, evaluate("3|6"));
    }

    @Test
    void singleCharacterOperatorsAndUnaryFormsAreUnchanged() {
        assertEquals(7L, evaluate("3+4"));
        assertEquals(-1L, evaluate("3-4"));
        assertEquals(12L, evaluate("3*4"));
        assertEquals(3L, evaluate("7/2"));
        assertEquals(1L, evaluate("7%3"));
        assertEquals(5L, evaluate("3^6"));
        assertEquals(-5L, evaluate("-5"));
        assertEquals(5L, evaluate("+5"));
        assertEquals(false, evaluate("!true"));
        assertEquals(-6L, evaluate("~5"));
        assertEquals(5L, evaluate("--5"));
        assertEquals(-5L, evaluate("-+5"));
        assertEquals(14L, evaluate(" 2 + 3 * 4 "));
        assertEquals(20L, evaluate("(2+3)*4"));
    }

    @Test
    void nearMissAndGarbledOperatorsStillRefuse() {
        // A lone '=' or '!' is not an operator, and a doubled or
        // mismatched spelling must not be read as its first half.
        assertThrows(IllegalArgumentException.class, () -> evaluate("2=2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2!2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2<>3"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2>>>=2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2&&"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2**3"));
        assertThrows(IllegalArgumentException.class, () -> evaluate(""));
        assertThrows(IllegalArgumentException.class, () -> evaluate("-"));
    }

    @Test
    void dispatchReplacesTheSpellingScans() throws IOException {
        // The probe count is not observable through the parsed
        // expression, only through the scan: neither token table
        // may come back, and both checks must dispatch on the
        // first character.
        String source = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/splash/cls/"
                        + "ClsExpression.java"))
                .replace("\r\n", "\n");
        assertFalse(source.contains("OPERATOR_TOKENS"),
                "no eighteen-spelling operator scan");
        assertFalse(source.contains("UNARY_TOKENS"),
                "no four-spelling unary scan");
        assertTrue(source.contains("switch (source.charAt(cursor))"),
                "operator and unary checks dispatch on the first character");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
