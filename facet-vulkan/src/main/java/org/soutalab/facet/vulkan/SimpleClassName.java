package org.soutalab.facet.vulkan;

/**
 * Appends a class name with its package stripped, exactly as the
 * {@code replaceAll(".*\\.", "")} this replaced ruled: within each
 * line-terminator-separated segment (the regex dot never crosses one),
 * everything through the last dot drops, a segment with no dot keeps
 * whole, and the terminators themselves stay.
 *
 * <p>One shared primitive for the bounded diagnostic caller lines that
 * each carried a verbatim copy of this scan. A real class name carries
 * no line terminator, so the fast path only has to prove that: short
 * names scan backward from the end to the last dot and check the prefix
 * for a terminator, long names ask the intrinsic searches instead.
 * Either way a terminator anywhere falls back to the exact segment
 * scan, so the ruling above holds for every input.
 */
final class SimpleClassName {

    private SimpleClassName() {
    }

    static void append(StringBuilder out, String className) {
        int length = className.length();
        if (length <= 8) {
            appendBySegments(out, className);
            return;
        }
        if (length < 96) {
            int lastDot = -1;
            for (int i = length - 1; i >= 0; i--) {
                char c = className.charAt(i);
                if (c == '.') {
                    lastDot = i;
                    break;
                }
                if (isTerminator(c)) {
                    appendBySegments(out, className);
                    return;
                }
            }
            if (lastDot < 0) {
                out.append(className, 0, length);
                return;
            }
            for (int i = 0; i < lastDot; i++) {
                if (isTerminator(className.charAt(i))) {
                    appendBySegments(out, className);
                    return;
                }
            }
            out.append(className, lastDot + 1, length);
            return;
        }
        if (className.indexOf('\n') < 0 && className.indexOf('\r') < 0
                && className.indexOf('\u0085') < 0 && className.indexOf('\u2028') < 0
                && className.indexOf('\u2029') < 0) {
            out.append(className, className.lastIndexOf('.') + 1, length);
            return;
        }
        appendBySegments(out, className);
    }

    private static boolean isTerminator(char c) {
        return c == '\n' || c == '\r'
                || (c >= '\u0085' && (c == '\u0085' || c == '\u2028' || c == '\u2029'));
    }

    private static void appendBySegments(StringBuilder out, String className) {
        int segmentStart = 0;
        int lastDot = -1;
        for (int i = 0; i < className.length(); i++) {
            char c = className.charAt(i);
            if (c == '.') {
                lastDot = i;
            } else if (isTerminator(c)) {
                out.append(className, lastDot >= segmentStart ? lastDot + 1 : segmentStart, i + 1);
                segmentStart = i + 1;
                lastDot = -1;
            }
        }
        out.append(className, lastDot >= segmentStart ? lastDot + 1 : segmentStart, className.length());
    }
}
