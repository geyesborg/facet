package org.soutalab.facet.core.mcpatcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The MCPatcher {@code .properties} grammar, read the Facet-native way.
 *
 * <p>MCPatcher/OptiFine resource packs describe CTM, CIT, custom colours and
 * friends in flat {@code key=value} files. The meaning of that grammar is
 * public and stable; what Facet must not do is copy another renderer's
 * internal layout for it. This class is therefore only the lexical layer:
 * an insertion-ordered, duplicate-aware map with the grammar's own quirks
 * (both {@code =} and {@code :} separate, {@code #}/{@code !} comment,
 * backslash line continuation, later duplicate keys win for single reads
 * while every value stays reachable for list reads). Semantic rules
 * ({@link CtmRule}, {@link CitRule}) sit on top of it.</p>
 *
 * <p>Pure value type: no Minecraft, no I/O beyond the supplied reader, so
 * the whole grammar is contract-testable without a running game.</p>
 */
public final class McPatcherProperties {

    private final Map<String, List<String>> values;

    private McPatcherProperties(Map<String, List<String>> values) {
        // Freeze the table the parser built: asMap() wrapped only the outer
        // map, so its inner lists stayed the parser's live ArrayLists and a
        // caller could add, clear or reorder one through asMap().get(key),
        // rewriting get()/getAll()/tokens() and every rule built from this
        // instance afterwards - getAll() already refused the same write.
        // Copying each list once here keeps file order and contents, and
        // makes both accessors hand out only immutable views.
        Map<String, List<String>> frozen = new LinkedHashMap<>(values.size());
        values.forEach((key, list) -> frozen.put(key, List.copyOf(list)));
        this.values = Collections.unmodifiableMap(frozen);
    }

    public static McPatcherProperties parse(String text) {
        try {
            return parse(new StringReader(text));
        } catch (IOException e) {
            throw new IllegalStateException("StringReader cannot fail", e);
        }
    }

    public static McPatcherProperties parse(Reader reader) throws IOException {
        Map<String, List<String>> map = new LinkedHashMap<>();
        BufferedReader in = new BufferedReader(reader);
        StringBuilder logical = new StringBuilder();
        boolean continuing = false;
        String line;
        boolean firstLine = true;
        while ((line = in.readLine()) != null) {
            if (firstLine) {
                firstLine = false;
                // A UTF-8 BOM (Windows editors and PowerShell's utf8 encoding
                // write one) is not part of the first key or comment marker;
                // trim() does not remove it, so strip it here or the first
                // key (often method=/type=) is corrupted and the rule dropped.
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
            }
            String piece = continuing ? stripLeading(line) : line;
            if (!continuing) {
                String trimmed = trimUnescapedPadding(piece);
                if (trimmed.isEmpty() || trimmed.charAt(0) == '#' || trimmed.charAt(0) == '!') {
                    continue;
                }
            }
            if (endsWithOddBackslashes(piece)) {
                logical.append(piece, 0, piece.length() - 1);
                continuing = true;
                continue;
            }
            logical.append(piece);
            continuing = false;
            emit(map, logical.toString());
            logical.setLength(0);
        }
        if (logical.length() > 0) {
            emit(map, logical.toString());
        }
        return new McPatcherProperties(map);
    }

    private static void emit(Map<String, List<String>> map, String logicalLine) {
        String s = trimUnescapedPadding(logicalLine);
        if (s.isEmpty()) {
            return;
        }
        int sep = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                // A backslash escapes the next character, so \= \: and "\ " stay in the key.
                i++;
                continue;
            }
            if (c == '=' || c == ':') {
                sep = i;
                break;
            }
            if (isAsciiWhitespace(c)) {
                // "key value" spelling: whitespace is the separator.
                sep = i;
                break;
            }
        }
        final String key;
        final String value;
        if (sep < 0) {
            key = s;
            value = "";
        } else if (s.charAt(sep) == '=' || s.charAt(sep) == ':') {
            key = trimUnescapedPadding(s.substring(0, sep));
            value = trimUnescapedPadding(s.substring(sep + 1));
        } else {
            // whitespace separator: skip whitespace, plus an optional '=' or ':' separator
            // (standard .properties "key = value" / "key : value" form).
            key = trimUnescapedPadding(s.substring(0, sep));
            int j = sep;
            while (j < s.length() && isAsciiWhitespace(s.charAt(j))) {
                j++;
            }
            if (j < s.length() && (s.charAt(j) == '=' || s.charAt(j) == ':')) {
                j++;
                while (j < s.length() && isAsciiWhitespace(s.charAt(j))) {
                    j++;
                }
            }
            value = trimUnescapedPadding(s.substring(j));
        }
        if (key.isEmpty()) {
            return;
        }
        map.computeIfAbsent(unescape(key), k -> new ArrayList<>()).add(unescape(value));
    }

    /**
     * Trims plain ASCII padding, but an escaped
     * trailing space is part of the key or value (the standard
     * .properties grammar preserves it), so trimming stops at a
     * whitespace character preceded by an odd number of backslashes
     * instead of dropping it and leaving the backslash behind.
     */
    private static String trimUnescapedPadding(String s) {
        // ASCII whitespace only: a control pad (FS/GS/...) is not
        // properties padding, so it stays in the key/value and the
        // entry does not land as the canonical spelling, like an
        // em-space pad already does.
        int start = 0;
        while (start < s.length() && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        int end = s.length();
        while (end > start && isAsciiWhitespace(s.charAt(end - 1)) && !isEscaped(s, end - 1)) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isEscaped(String s, int index) {
        int backslashes = 0;
        for (int i = index - 1; i >= 0 && s.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return (backslashes & 1) == 1;
    }

    private static String stripLeading(String s) {
        int i = 0;
        while (i < s.length() && isAsciiWhitespace(s.charAt(i))) {
            i++;
        }
        return s.substring(i);
    }

    // ASCII whitespace only (the \s set tokens() splits on):
    // Character.isWhitespace also separates on Unicode spaces and
    // FS-GS-RS-US controls, so a key separated by an em space would
    // land while the same character inside a value stays put.
    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    private static boolean endsWithOddBackslashes(String s) {
        int n = 0;
        for (int i = s.length() - 1; i >= 0 && s.charAt(i) == '\\'; i--) {
            n++;
        }
        return (n & 1) == 1;
    }

    /** The grammar's escape spellings: \\, \n, \t, \r, \f, \:, \= and unicode. */
    static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                out.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'f' -> out.append('\f');
                case 'u' -> {
                    // Exactly four hex digits: Integer.parseInt would also
                    // accept a leading sign, decoding a garbled escape to a
                    // character the pack never wrote.
                    if (i + 4 < s.length() && isHex(s, i + 1, i + 5)) {
                        out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    } else {
                        out.append('u');
                    }
                }
                default -> out.append(n);
            }
        }
        return out.toString();
    }

    private static boolean isHex(String s, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            boolean ok = c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** Last value wins, mirroring how the grammar's own loaders resolve duplicates. */
    public String get(String key) {
        List<String> v = values.get(key);
        return v == null || v.isEmpty() ? null : v.get(v.size() - 1);
    }

    public String get(String key, String fallback) {
        String v = get(key);
        return v == null ? fallback : v;
    }

    public List<String> getAll(String key) {
        List<String> v = values.get(key);
        return v == null ? List.of() : Collections.unmodifiableList(v);
    }

    public boolean contains(String key) {
        return values.containsKey(key);
    }

    /** Whitespace-split tokens of the (last) value; empty list when absent/blank. */
    public List<String> tokens(String key) {
        String v = get(key);
        if (v == null) {
            return List.of();
        }
        String text = trimUnescapedPadding(v);
        if (text.isEmpty()) {
            return List.of();
        }
        // Scan the token runs in place instead of split("\\s+"), which
        // compiled the regex (and a matcher and the token array) on
        // every call, after trimming the value a second time to test
        // it for emptiness. The trimmed text never starts with ASCII
        // whitespace, so the split tokens are exactly its maximal
        // non-whitespace runs: interior runs are one separator, a
        // trailing run (an escaped trailing space the trim kept)
        // yields no trailing empty token, and Unicode spaces and
        // controls stay inside a token, as \s already left them.
        List<String> tokens = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < text.length(); i++) {
            if (isAsciiWhitespace(text.charAt(i))) {
                if (start >= 0) {
                    tokens.add(text.substring(start, i));
                    start = -1;
                }
            } else if (start < 0) {
                start = i;
            }
        }
        if (start >= 0) {
            tokens.add(text.substring(start));
        }
        return Collections.unmodifiableList(tokens);
    }

    public int getInt(String key, int fallback) {
        String v = get(key);
        if (v == null) {
            return fallback;
        }
        String text = trimUnescapedPadding(v);
        // Plain integers only: Integer.parseInt alone also accepts a
        // leading + and non-ASCII digits (Arabic-Indic, fullwidth),
        // landing each as the canonical value instead of falling back
        // like other garbled values. Optional - then ASCII digits
        // only; plain forms (5, 05, -3) and overflow fallback are
        // unchanged.
        String body = text.startsWith("-") ? text.substring(1) : text;
        if (body.isEmpty()) {
            return fallback;
        }
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c < '0' || c > '9') {
                return fallback;
            }
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public boolean getBoolean(String key, boolean fallback) {
        String v = get(key);
        return v == null ? fallback : parseBoolean(v, fallback);
    }

    // Match the six fixed spellings in place over the value's
    // trimUnescapedPadding bounds instead of materialising the
    // trimmed copy and its Locale.ROOT lower-cased copy on every
    // call just to switch on them. ASCII-only folding keeps the
    // same rulings: the only non-ASCII codepoint whose ROOT
    // lower-case is a plain ASCII letter is the Kelvin sign (to
    // 'k'), and no spelling contains 'k', so long-s, dotless-i,
    // dotted-capital-I, fullwidth and Greek-omicron spellings
    // still miss and take the fallback, as do control pads (the
    // bounds strip ASCII whitespace only, and an escaped trailing
    // space still stops the trailing trim).
    static boolean parseBoolean(String v, boolean fallback) {
        int start = 0;
        while (start < v.length() && isAsciiWhitespace(v.charAt(start))) {
            start++;
        }
        int end = v.length();
        while (end > start && isAsciiWhitespace(v.charAt(end - 1)) && !isEscaped(v, end - 1)) {
            end--;
        }
        if (matchesAsciiIgnoreCase(v, start, end, "true")
                || matchesAsciiIgnoreCase(v, start, end, "on")
                || matchesAsciiIgnoreCase(v, start, end, "yes")) {
            return true;
        }
        if (matchesAsciiIgnoreCase(v, start, end, "false")
                || matchesAsciiIgnoreCase(v, start, end, "off")
                || matchesAsciiIgnoreCase(v, start, end, "no")) {
            return false;
        }
        return fallback;
    }

    private static boolean matchesAsciiIgnoreCase(String s, int start, int end, String word) {
        if (end - start != word.length()) {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            char c = s.charAt(start + i);
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + ('a' - 'A'));
            }
            if (c != word.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    public Map<String, List<String>> asMap() {
        return Collections.unmodifiableMap(values);
    }
}
