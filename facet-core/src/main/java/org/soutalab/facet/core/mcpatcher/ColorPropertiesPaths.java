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
        String slashed = declared.replace('\\', '/');
        int start = 0;
        int length = slashed.length();
        while (true) {
            while (start < length && slashed.charAt(start) == '/') {
                start++;
            }
            if (start + 1 < length
                    && slashed.charAt(start) == '.'
                    && slashed.charAt(start + 1) == '/') {
                start += 2;
                continue;
            }
            break;
        }
        if (start >= length) {
            return null;
        }
        StringBuilder out = new StringBuilder(length - start);
        boolean previousSlash = false;
        for (int i = start; i < length; i++) {
            char c = slashed.charAt(i);
            if (c == '/') {
                if (previousSlash) {
                    continue;
                }
                previousSlash = true;
            } else {
                previousSlash = false;
            }
            out.append(c);
        }
        String normalized = out.toString();
        int segmentStart = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == '/') {
                if (i - segmentStart == 2
                        && normalized.charAt(segmentStart) == '.'
                        && normalized.charAt(segmentStart + 1) == '.') {
                    return null;
                }
                segmentStart = i + 1;
            }
        }
        return normalized;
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
