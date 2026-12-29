package org.soutalab.facet.core.mcpatcher;

/**
 * The one shared {@code ..}-segment check for pack-declared paths, so
 * the traversal ruling lives in a single place instead of one private
 * copy per caller ({@link CustomColors} palette paths, {@link TileRef}
 * tile slots). A declared path is appended to its declaring directory
 * verbatim by the loader; a {@code ..} segment would escape it (or
 * name a file the pack did not declare), so callers refuse it. The
 * backslash spelling is covered too: on Windows {@code java.nio}
 * treats {@code \\} as a separator.
 *
 * <p>A segment is exactly the run between separators (or the ends),
 * so {@code ...}, {@code ..a} and {@code a..} stay ordinary names and
 * empty segments from doubled or trailing separators match nothing,
 * exactly as the original split ruled.
 *
 * <p>Ordinary declared paths contain no {@code ..} at all, so the
 * intrinsic {@code indexOf("..")} answers those without the scalar
 * segment scan both copies used to walk on every path checked at
 * pack load. A first {@code ..} that is a whole segment answers at
 * once; otherwise no {@code ..} occurs before it and its own segment
 * is longer than {@code ..}, so the segment scan resumes after that
 * segment and near-miss-dense paths ({@code ..a/..b/...}) cost the
 * scan they always did rather than an indexOf jump per near miss.
 * No state, no allocation.
 */
final class TraversalSegment {

    private TraversalSegment() {
    }

    /** True when any {@code /}- or {@code \\}-separated segment of {@code path} is {@code ..}. */
    static boolean hasTraversalSegment(String path) {
        int at = path.indexOf("..");
        if (at < 0) {
            return false;
        }
        int end = at + 2;
        if ((at == 0 || path.charAt(at - 1) == '/' || path.charAt(at - 1) == '\\')
                && (end == path.length() || path.charAt(end) == '/'
                        || path.charAt(end) == '\\')) {
            return true;
        }
        int i = end;
        while (i < path.length() && path.charAt(i) != '/' && path.charAt(i) != '\\') {
            i++;
        }
        int start = i + 1;
        for (i = start; i <= path.length(); i++) {
            if (i == path.length() || path.charAt(i) == '/' || path.charAt(i) == '\\') {
                if (i - start == 2 && path.charAt(start) == '.'
                        && path.charAt(start + 1) == '.') {
                    return true;
                }
                start = i + 1;
            }
        }
        return false;
    }
}
