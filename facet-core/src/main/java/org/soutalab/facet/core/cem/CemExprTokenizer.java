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
 *   <li>Whitespace: ASCII space, tab, CR and LF only, as in {@link CemJson}.</li>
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
            if (isAsciiWhitespace(c)) {
                i++;
                continue;
            }
            if (isAsciiLetter(c)) {
                int start = i++;
                while (i < len && isIdentPart(expr.charAt(i))) {
                    i++;
                }
                add(tokens, new Token(Kind.IDENT, expr.substring(start, i), start));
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
                add(tokens, new Token(Kind.NUMBER, expr.substring(start, i), start));
                continue;
            }
            if (c == '(') {
                add(tokens, new Token(Kind.LPAREN, "(", i++));
                continue;
            }
            if (c == ')') {
                add(tokens, new Token(Kind.RPAREN, ")", i++));
                continue;
            }
            if (c == ',') {
                add(tokens, new Token(Kind.COMMA, ",", i++));
                continue;
            }
            if (isOperatorStart(c)) {
                int start = i;
                // Match the two-character operators by char and reuse the
                // literal text, instead of cutting a two-character substring
                // out of the expression and equals-checking it for every
                // operator character (single operators included).
                if (i + 1 < len) {
                    char n = expr.charAt(i + 1);
                    String two = c == '&' && n == '&' ? "&&"
                            : c == '|' && n == '|' ? "||"
                            : c == '>' && n == '=' ? ">="
                            : c == '<' && n == '=' ? "<="
                            : c == '=' && n == '=' ? "=="
                            : c == '!' && n == '=' ? "!=" : null;
                    if (two != null) {
                        add(tokens, new Token(Kind.OPERATOR, two, start));
                        i += 2;
                        continue;
                    }
                }
                String one = switch (c) {
                    case '+' -> "+";
                    case '-' -> "-";
                    case '*' -> "*";
                    case '/' -> "/";
                    case '%' -> "%";
                    case '!' -> "!";
                    case '<' -> "<";
                    case '>' -> ">";
                    default -> null;
                };
                if (one == null) {
                    throw new CemParseException("Unsupported single operator '" + c + "' at position " + start);
                }
                add(tokens, new Token(Kind.OPERATOR, one, start));
                i++;
                continue;
            }
            throw new CemParseException("Unexpected character '" + c + "' in expression at position " + i);
        }
        tokens.add(new Token(Kind.EOF, "", len));
        return tokens;
    }

    private static void add(List<Token> tokens, Token token) {
        if (tokens.size() >= CemLimits.MAX_EXPR_TOKENS) {
            throw new CemParseException(
                    "Expression exceeds max token count " + CemLimits.MAX_EXPR_TOKENS);
        }
        tokens.add(token);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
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
