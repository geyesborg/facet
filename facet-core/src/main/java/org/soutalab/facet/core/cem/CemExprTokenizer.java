package org.soutalab.facet.core.cem;

import java.util.ArrayList;
import java.util.List;

/**
 * Tokenizer for G5 CEM expressions.
 * <ul>
 *   <li>Identifiers: leading ASCII letter, followed by ASCII letters, digits, {@code _}, {@code :}, {@code .}.</li>
 *   <li>Numbers: leading ASCII digit, followed by ASCII digits and {@code .} (no exponent, no leading dot, no sign).</li>
 *   <li>Operators: {@code + - * / % ! && || >= <= == != > <}.</li>
 *   <li>Punctuation: {@code ( ) ,}.</li>
 * </ul>
 */
final class CemExprTokenizer {

    enum Kind {
        IDENT,
        NUMBER,
        OPERATOR,
        LPAREN,
        RPAREN,
        COMMA,
        EOF
    }

    record Token(Kind kind, String text, int position) {}

    private CemExprTokenizer() {}

    static List<Token> tokenize(String expr) {
        if (expr == null) {
            throw new CemParseException("Expression is null");
        }
        List<Token> tokens = new ArrayList<>();
        int len = expr.length();
        int i = 0;
        while (i < len) {
            char c = expr.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (isAsciiLetter(c)) {
                int start = i++;
                while (i < len && isIdentPart(expr.charAt(i))) {
                    i++;
                }
                tokens.add(new Token(Kind.IDENT, expr.substring(start, i), start));
                continue;
            }
            if (isAsciiDigit(c)) {
                int start = i++;
                int dots = 0;
                while (i < len) {
                    char n = expr.charAt(i);
                    if (isAsciiDigit(n)) {
                        i++;
                    } else if (n == '.') {
                        dots++;
                        i++;
                    } else {
                        break;
                    }
                }
                if (dots > 1) {
                    throw new CemParseException("Invalid numeric literal '" + expr.substring(start, i)
                            + "' at position " + start);
                }
                tokens.add(new Token(Kind.NUMBER, expr.substring(start, i), start));
                continue;
            }
            if (c == '(') {
                tokens.add(new Token(Kind.LPAREN, "(", i++));
                continue;
            }
            if (c == ')') {
                tokens.add(new Token(Kind.RPAREN, ")", i++));
                continue;
            }
            if (c == ',') {
                tokens.add(new Token(Kind.COMMA, ",", i++));
                continue;
            }
            if (isOperatorStart(c)) {
                int start = i;
                if (i + 1 < len) {
                    String two = expr.substring(i, i + 2);
                    if (two.equals("&&") || two.equals("||") || two.equals(">=")
                            || two.equals("<=") || two.equals("==") || two.equals("!=")) {
                        tokens.add(new Token(Kind.OPERATOR, two, start));
                        i += 2;
                        continue;
                    }
                }
                if (c == '&' || c == '|' || c == '=') {
                    throw new CemParseException("Unsupported single operator '" + c + "' at position " + start);
                }
                tokens.add(new Token(Kind.OPERATOR, String.valueOf(c), start));
                i++;
                continue;
            }
            throw new CemParseException("Unexpected character '" + c + "' in expression at position " + i);
        }
        tokens.add(new Token(Kind.EOF, "", len));
        return tokens;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isIdentPart(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c) || c == '_' || c == ':' || c == '.';
    }

    private static boolean isOperatorStart(char c) {
        return c == '+' || c == '-' || c == '*' || c == '/' || c == '%'
                || c == '!' || c == '&' || c == '|' || c == '<' || c == '>' || c == '=';
    }
}
