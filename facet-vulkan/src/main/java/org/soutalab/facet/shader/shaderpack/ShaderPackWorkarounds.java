package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.util.List;

/**
 * Shader pack workarounds for specific GLSL versions. These are applied before preprocessing.
 */
public class ShaderPackWorkarounds {

    // needle is the macro name whose define is disabled. The match is the
    // directive itself, scanned in place from each needle occurrence
    // instead of by a full-source regex: line start, [ \t]*, '#', [ \t]*,
    // "define", [ \t]+, the needle, and no [A-Za-z0-9_] right after it.
    // A source with no matching directive (needle absent, only longer
    // macro names, only non-defines) comes back as the same string; the
    // builder is allocated only on the first match.
    private record Workaround(int maxVersion, String needle, String replace) {
        boolean appliesTo(int glslVersion) {
            return glslVersion <= maxVersion;
        }
    }

    private static final List<Workaround> WORKAROUNDS = List.of(
        // Complementary: Catmull-Rom TAA filter causes "creeping black fog" on OGL 2.1.
        // The match is the directive, not a substring: a longer macro name that
        // merely starts with this one (TAA_MOVEMENT_IMPROVEMENT_FILTER_V2) is a
        // different define and stays enabled, an already commented-out line is
        // left alone, and the spaced spellings the preprocessor accepts
        // ("# define", tab separators, leading indentation) are disabled too
        // instead of slipping the workaround.
        new Workaround(120, "TAA_MOVEMENT_IMPROVEMENT_FILTER",
            "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER // disabled: OGL 2.1 workaround"
        )
    );

    public static String apply(String source) {
        return apply(source, PackCompilerCapabilities.active().maxGlslVersion());
    }

    static String apply(String source, int glslVersion) {
        for (Workaround w : WORKAROUNDS) {
            if (w.appliesTo(glslVersion)) {
                source = disableDefine(source, w);
            }
        }

        return source;
    }

    private static String disableDefine(String source, Workaround w) {
        String needle = w.needle;
        int from = 0;
        int copied = 0;
        StringBuilder out = null;
        while (true) {
            int at = source.indexOf(needle, from);
            if (at < 0) {
                break;
            }
            int end = at + needle.length();
            int start = directiveStart(source, at, end);
            if (start < 0) {
                from = at + 1;
                continue;
            }
            if (out == null) {
                out = new StringBuilder(source.length() + w.replace.length());
            }
            out.append(source, copied, start).append(w.replace);
            copied = end;
            from = end;
        }
        if (out == null) {
            return source;
        }
        return out.append(source, copied, source.length()).toString();
    }

    // Line start of the directive whose macro name spans [at, end), or -1
    // when this occurrence is not such a directive. Walks backwards over
    // exactly the spellings the directive allows; the line-start check
    // accepts every line terminator a multiline anchor would.
    private static int directiveStart(String source, int at, int end) {
        if (end < source.length()) {
            char c = source.charAt(end);
            if (c == '_' || (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return -1;
            }
        }
        int i = at;
        while (i > 0 && isBlank(source.charAt(i - 1))) {
            i--;
        }
        if (i == at || i < 6 || !source.regionMatches(i - 6, "define", 0, 6)) {
            return -1;
        }
        i -= 6;
        while (i > 0 && isBlank(source.charAt(i - 1))) {
            i--;
        }
        if (i == 0 || source.charAt(i - 1) != '#') {
            return -1;
        }
        i--;
        while (i > 0 && isBlank(source.charAt(i - 1))) {
            i--;
        }
        if (i > 0 && !isLineTerminator(source.charAt(i - 1))) {
            return -1;
        }
        return i;
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    private static boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }
}
