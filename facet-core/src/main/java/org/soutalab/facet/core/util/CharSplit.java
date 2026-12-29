package org.soutalab.facet.core.util;

import java.util.Arrays;

/**
 * The one shared single-character split for pack paths and part paths,
 * so the keep-trailing ruling lives in a single place with a single
 * equality corpus instead of being re-scanned per caller (the
 * {@link LineSplit} shape, for one separator character).
 *
 * <p>{@link #splitKeepTrailing} rules exactly as
 * {@code String.split} with a {@code -1} limit did for a literal
 * separator: leading, doubled and trailing separators keep their
 * empty segments, and a string with no separator (or an empty one)
 * stays a single segment. The separator is a plain character, never
 * a pattern, so regex metacharacters in the value are ordinary text.
 *
 * <p>Short values take the two-pass in-place scan (count, then fill
 * an exact-sized array), where an intrinsic {@code indexOf} walk's
 * presized array and trim copy would cost more than the scan they
 * save; longer values walk {@code indexOf(separator)} between
 * segment starts into a presized, growing array, so the separator
 * search runs in the intrinsic instead of a per-character loop over
 * every path character twice. No state, no cache: the result is a
 * fresh array of substrings.
 */
public final class CharSplit {

    private CharSplit() {
    }

    /** Keep-trailing split on one separator character (limit -1 ruling). */
    public static String[] splitKeepTrailing(String value, char separator) {
        if (value.length() < 16) {
            return splitKeepTrailingScan(value, separator);
        }
        String[] segments = new String[8];
        int count = 0;
        int start = 0;
        while (true) {
            int at = value.indexOf(separator, start);
            if (count == segments.length) {
                segments = Arrays.copyOf(segments, count * 2);
            }
            if (at < 0) {
                segments[count++] = value.substring(start);
                break;
            }
            segments[count++] = value.substring(start, at);
            start = at + 1;
        }
        return count == segments.length ? segments : Arrays.copyOf(segments, count);
    }

    // The short-value scan: count the segments, then fill an exact
    // array. Every separator starts a new segment, so the count is
    // separators + 1 and the last segment runs to the end, empty
    // when the value ends with the separator.
    private static String[] splitKeepTrailingScan(String value, char separator) {
        int count = 1;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == separator) {
                count++;
            }
        }
        String[] segments = new String[count];
        int segment = 0;
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == separator) {
                segments[segment++] = value.substring(start, i);
                start = i + 1;
            }
        }
        segments[segment] = value.substring(start);
        return segments;
    }
}
