package org.soutalab.facet.core.mcpatcher;

import java.util.List;

/**
 * Pure pack-path helpers for {@code color.properties} shared by the
 * scanner and the runtime palette loader, so both agree on which
 * scanned file is the root config and where its declared
 * {@code <channel>.palette} paths resolve.
 */
public final class ColorPropertiesPaths {

    private ColorPropertiesPaths() {
    }

    /**
     * The pack directory prefix of the scanned root
     * {@code color.properties}, or null when the pack shipped none.
     * Mirrors the scanner's root config layout
     * ({@code assets/<namespace>/(mcpatcher|optifine)/color.properties},
     * whole filename compared ASCII case-insensitively), so uppercase
     * stems are found and a deeper CTM rule file named
     * {@code color.properties} cannot be picked as the root config.
     */
    public static String colorPropertiesDirectory(List<String> scannedProperties) {
        for (String path : scannedProperties) {
            if (isRootColorProperties(path)) {
                return path.substring(0, path.lastIndexOf('/') + 1);
            }
        }
        return null;
    }

    /**
     * Whether {@code path} is a root {@code color.properties}: exactly
     * {@code assets/<namespace>/(mcpatcher|optifine)/color.properties},
     * with the fixed folders and entire filename compared ASCII
     * case-insensitively.
     */
    public static boolean isRootColorProperties(String path) {
        if (path.endsWith("/")) {
            return false;
        }
        int first = path.indexOf('/');
        if (first < 0) {
            return false;
        }
        int second = path.indexOf('/', first + 1);
        if (second < 0) {
            return false;
        }
        int third = path.indexOf('/', second + 1);
        if (third < 0 || path.indexOf('/', third + 1) >= 0) {
            return false;
        }
        // The namespace segment must name a namespace: an empty, "." or
        // ".." segment is not assets/<namespace>/..., and accepting it
        // would hand the palette loader a directory outside (or with no)
        // namespace for exact pack-source lookup.
        int namespaceLength = second - first - 1;
        if (namespaceLength == 0
                || (namespaceLength == 1 && path.charAt(first + 1) == '.')
                || (namespaceLength == 2
                        && path.charAt(first + 1) == '.'
                        && path.charAt(first + 2) == '.')) {
            return false;
        }
        return asciiEqualsIgnoreCase(path, 0, first, "assets")
                && (asciiEqualsIgnoreCase(path, second + 1, third, "mcpatcher")
                        || asciiEqualsIgnoreCase(path, second + 1, third, "optifine"))
                && asciiEqualsIgnoreCase(path, third + 1, path.length(), "color.properties");
    }

    /**
     * Normalises a declared palette path for exact pack-source lookup:
     * backslashes become slashes, leading slashes and {@code ./} segments
     * are stripped repeatedly, duplicate slashes collapse, and any
     * {@code ..} segment is refused (null) so the declaration cannot leave
     * the {@code color.properties} directory. {@link CustomColors#parse}
     * already refuses traversal at parse time; this is the loader boundary.
     */
    public static String normalizePalettePath(String declared) {
        if (declared == null) {
            return null;
        }
        // One scan decides every ruling in place: a backslash reads as a
        // slash, so the leading strip, the duplicate-slash collapse and
        // the ".." segment refusal all judge the same effective spelling
        // the old replace-then-rebuild-then-rescan reading produced. The
        // builder is cut only at the first character that actually
        // changes (a backslash or a duplicate slash), and clean spans
        // between changes are appended whole, so the usual declared
        // path, already normalised, returns itself and a merely
        // prefixed one is a single substring.
        int length = declared.length();
        int start = 0;
        while (true) {
            while (start < length && isSlash(declared.charAt(start))) {
                start++;
            }
            if (start + 1 < length
                    && declared.charAt(start) == '.'
                    && isSlash(declared.charAt(start + 1))) {
                start += 2;
                continue;
            }
            break;
        }
        if (start >= length) {
            return null;
        }
        StringBuilder out = null;
        boolean previousSlash = false;
        int segmentStart = start;
        int spanStart = start;
        for (int i = start; i < length; i++) {
            char raw = declared.charAt(i);
            if (raw == '/' || raw == '\\') {
                if (i - segmentStart == 2
                        && declared.charAt(segmentStart) == '.'
                        && declared.charAt(segmentStart + 1) == '.') {
                    return null;
                }
                segmentStart = i + 1;
                if (previousSlash) {
                    if (out == null) {
                        out = new StringBuilder(length - start);
                    }
                    out.append(declared, spanStart, i);
                    spanStart = i + 1;
                    continue;
                }
                previousSlash = true;
                if (raw == '\\') {
                    if (out == null) {
                        out = new StringBuilder(length - start);
                    }
                    out.append(declared, spanStart, i).append('/');
                    spanStart = i + 1;
                }
            } else {
                previousSlash = false;
            }
        }
        if (length - segmentStart == 2
                && declared.charAt(segmentStart) == '.'
                && declared.charAt(segmentStart + 1) == '.') {
            return null;
        }
        if (out != null) {
            return out.append(declared, spanStart, length).toString();
        }
        return start == 0 ? declared : declared.substring(start);
    }

    private static boolean isSlash(char c) {
        return c == '/' || c == '\\';
    }

    private static boolean asciiEqualsIgnoreCase(String text, int from, int to, String known) {
        if (to - from != known.length()) {
            return false;
        }
        for (int i = 0; i < known.length(); i++) {
            char a = text.charAt(from + i);
            char b = known.charAt(i);
            if (a >= 'A' && a <= 'Z') {
                a = (char) (a + ('a' - 'A'));
            }
            if (b >= 'A' && b <= 'Z') {
                b = (char) (b + ('a' - 'A'));
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }
}
