package org.soutalab.facet.vulkan;

/**
 * Signature targeting for the {@code FACET_MIRROR_SOURCE} readout (glprobe evolution
 * stage 1, design section 4.1): a leg names the fills it wants printed by the
 * attributes that are deterministic at staging time - the fill's size and its source
 * kind - instead of by GL name, which is assigned per run and cannot be aimed at
 * before the run starts (the checker texture's name read 118, 208, 164 and 188
 * across runs, and every {@code mirrorDumpIds} value aimed by name missed).
 *
 * <p>The grammar is a comma-separated list of {@code <width>x<height>:<source>}
 * entries, carried by {@code -Dfacet.debug.mirrorSourceWatch}; the source is one of
 * the fill kinds {@code facet$noteMirrorSource} reports ({@code capture},
 * {@code announcement}, {@code announced-int[]}) or {@code *} for any kind. A fill
 * matching an entry prints regardless of the readout's line cap and of the
 * once-per-source dedup, and does not spend the cap's budget: the watch is the
 * aimed readout, the cap bounds only the unaimed census around it. The run's own
 * texture id is bound afterwards, on the reading side, by cross-checking the
 * printed line's {@code id=} against the owner's declaration (the probe mod's
 * {@code checker texture uploaded, id=N} line) - the watch narrows the line set to
 * the signature, the declaration picks the run's name out of it.
 *
 * <p>Parsing is lenient by design: this is a diagnostic property read once at
 * class load, and a malformed entry must never cost the run - it is skipped, and
 * the entries that did parse still aim. An empty or absent property parses to a
 * watch that matches nothing, which is the pre-stage-1 behaviour exactly.
 */
final class MirrorSourceWatch {

    /** One parsed watch entry: an exact size and a source kind (or {@code *}). */
    static final class Entry {
        private final int width;
        private final int height;
        private final String source;
        private final String spec;

        Entry(int width, int height, String source, String spec) {
            this.width = width;
            this.height = height;
            this.source = source;
            this.spec = spec;
        }

        boolean matches(int fillWidth, int fillHeight, String fillSource) {
            return fillWidth == this.width && fillHeight == this.height
                    && ("*".equals(this.source) || this.source.equals(fillSource));
        }

        /** The entry as written in the property, for the printed line's {@code watch=} field. */
        String spec() {
            return this.spec;
        }
    }

    private static final MirrorSourceWatch EMPTY = new MirrorSourceWatch(new Entry[0]);

    private final Entry[] entries;

    private MirrorSourceWatch(Entry[] entries) {
        this.entries = entries;
    }

    /** Parses the property value; {@code null} and empty parse to the empty watch. */
    static MirrorSourceWatch parse(String spec) {
        if (spec == null || asciiTrim(spec).isEmpty()) {
            return EMPTY;
        }
        java.util.List<Entry> parsed = new java.util.ArrayList<>();
        for (String part : spec.split(",")) {
            Entry entry = parseEntry(asciiTrim(part));
            if (entry != null) {
                parsed.add(entry);
            }
        }
        return parsed.isEmpty() ? EMPTY : new MirrorSourceWatch(parsed.toArray(new Entry[0]));
    }

    private static Entry parseEntry(String part) {
        int colon = part.lastIndexOf(':');
        if (colon <= 0 || colon == part.length() - 1) {
            return null;
        }
        String size = part.substring(0, colon);
        String source = asciiTrim(part.substring(colon + 1));
        int cross = size.indexOf('x');
        if (cross <= 0 || cross == size.length() - 1 || source.isEmpty()) {
            return null;
        }
        Integer width = parseSize(size.substring(0, cross));
        Integer height = parseSize(size.substring(cross + 1));
        if (width == null || height == null) {
            return null;
        }
        return new Entry(width, height, source, part);
    }

    /**
     * One size dimension: plain ASCII digits only, value above zero.
     * {@code Integer.parseInt} alone also accepts a leading {@code +} and
     * non-ASCII digits through {@code Character.digit}, so {@code +64x64}
     * and Arabic-Indic/fullwidth digit sizes aimed the watch as canonical
     * even though a control-padded size already drops as malformed and
     * property whitespace is ASCII. Leading zeros and ASCII pads are
     * unchanged; overflow still drops the entry.
     */
    private static Integer parseSize(String text) {
        String t = asciiTrim(text);
        if (t.isEmpty()) {
            return null;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        try {
            int value = Integer.parseInt(t);
            return value > 0 ? value : null;
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    /** {@return the entry this fill matches, or {@code null} when the watch does not aim at it}. */
    Entry match(int width, int height, String source) {
        for (Entry entry : this.entries) {
            if (entry.matches(width, height, source)) {
                return entry;
            }
        }
        return null;
    }

    boolean isEmpty() {
        return this.entries.length == 0;
    }

    int size() {
        return this.entries.length;
    }

    /**
     * Trims ASCII whitespace only (space/tab/CR/LF/VT/FF). {@code String.trim} also removes every
     * control at or below space, so a control-padded entry would aim the watch as canonical even
     * though property whitespace is ASCII and an em-space pad already drops as malformed.
     */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }
}
