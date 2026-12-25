package org.soutalab.facet.core;

/**
 * The coremod-time seat for {@code presentation.gpu_device} (issue #1892).
 * <p>
 * The GL-less backend chooses the physical device before {@code FacetMod}'s static config
 * push ({@code EngineSettingsBridge.applyAll}) runs, so a preference that only arrives
 * through that push is still null at device selection and the ranking silently falls back
 * to {@code auto} (measured on main ff67da4a9: {@code gpu_device=integrated} in the config,
 * {@code FACET_DEVICE_RANKING preference=auto} in the log, device chosen seconds before mod
 * construction). The coremod therefore reads the value straight from
 * {@code config/facet-options.json} at {@code injectData} time and seats it here;
 * {@code VulkanContext} consults this seat only when no preference was pushed, so the
 * settings-bridge push still wins whenever it has run. If the coremod seat is empty at
 * selection time - measured on the first patched leg, where the seat never landed -
 * {@link #resolve} reads the config file itself, once, before answering: device selection
 * is the last point where the preference can still take effect, and by then the working
 * directory is the game directory {@code FacetConfig}'s own relative path resolves
 * against.
 * <p>
 * The parser is deliberately small and dependency-free: this class loads in the coremod,
 * before any LWJGL or Vulkan class may be touched, and facet-core depends on nothing but
 * the JDK. It understands just enough JSON to find the {@code presentation} object's
 * {@code gpu_device} string in the file {@code FacetConfig} writes (Gson,
 * lower-case-with-underscores). Anything missing, blank, non-string, or malformed resolves
 * to {@code null} - no preference, automatic ranking - never to a launch failure; the full
 * config load later remains the authority that quarantines a broken file.
 */
public final class EarlyGpuDevicePreference {

    /**
     * The JVM-wide mirror of the seat. The coremod and the mod can load this class through
     * different class loaders, giving each copy its own static field; a system property is
     * the one seat both copies share, so {@link #install} writes it and {@link #resolve}
     * reads it back when its own copy was never seated.
     */
    static final String PROPERTY = "facet.early.gpuDevice";

    /** The preference read at coremod time, or null when none was seated. */
    private static volatile String earlyPreference;

    private EarlyGpuDevicePreference() {
    }

    /** Seats the coremod-time preference; {@code null} (or blank) clears the seat. */
    public static void install(String preference) {
        earlyPreference = preference == null || isAsciiBlank(preference) ? null : asciiTrim(preference);
        if (earlyPreference == null) {
            System.clearProperty(PROPERTY);
            configFileRead = false;
        } else {
            System.setProperty(PROPERTY, earlyPreference);
        }
    }

    /** {@return the coremod-time preference, or null when none was seated}. */
    public static String earlyPreference() {
        String seated = earlyPreference;
        if (seated != null) {
            return seated;
        }
        String mirrored = System.getProperty(PROPERTY);
        return mirrored == null || isAsciiBlank(mirrored) ? null : asciiTrim(mirrored);
    }

    /**
     * {@return the preference device selection should use: the pushed value when the
     * settings bridge has run, otherwise the coremod-time seat, otherwise the config
     * file read at selection time, otherwise null}.
     */
    public static String resolve(String pushedPreference) {
        if (pushedPreference != null) {
            return pushedPreference;
        }
        String seated = earlyPreference();
        return seated != null ? seated : loadFromConfigFileOnce();
    }

    /** Whether the selection-time config read has already run in this copy. */
    private static volatile boolean configFileRead;

    /**
     * The selection-time fallback: reads {@code config/facet-options.json} (and its
     * {@code .minecraft} sibling form, for launchers whose working directory is the
     * instance root) once and seats whatever it finds. Defensive throughout: a missing,
     * oversized, or malformed file seats nothing.
     */
    static String loadFromConfigFileOnce() {
        if (configFileRead) {
            return earlyPreference();
        }
        synchronized (EarlyGpuDevicePreference.class) {
            if (!configFileRead) {
                configFileRead = true;
                String found = loadFrom(
                        java.nio.file.Paths.get("config", "facet-options.json"),
                        java.nio.file.Paths.get(".minecraft", "config", "facet-options.json"));
                if (found != null) {
                    install(found);
                }
            }
        }
        return earlyPreference();
    }

    /**
     * The preference of the first candidate file that exists, or null; never throws. The first
     * existing regular file is authoritative even when it yields no preference (no
     * {@code gpu_device}, blank, malformed, oversized or unreadable): the later candidates are
     * only an alternate location of the same instance's file, not another instance's config
     * to fall back on, so they are tried only when the earlier paths do not exist.
     */
    static String loadFrom(java.nio.file.Path... candidates) {
        for (java.nio.file.Path candidate : candidates) {
            try {
                if (!java.nio.file.Files.isRegularFile(candidate)) {
                    continue;
                }
                if (java.nio.file.Files.size(candidate) > 4L * 1024 * 1024) {
                    return null;
                }
                return parse(java.nio.file.Files.readString(
                        candidate, java.nio.charset.StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // A config that cannot be read seats nothing; selection falls back to auto.
                return null;
            }
        }
        return null;
    }

    /**
     * Parses {@code presentation.gpu_device} out of facet-options.json text.
     *
     * @return the trimmed value, or null when the text is null, the section or key is
     *         absent, the value is blank or not a string, or the text is malformed
     */
    public static String parse(String configText) {
        if (configText == null || configText.isBlank()) {
            return null;
        }
        // A UTF-8 BOM (Windows editors and PowerShell's utf8 encoding write one) is not
        // JSON; Gson's reader skips it, so the early read must too - measured on the
        // first patched legs, where the BOM alone kept the preference unseated.
        if (configText.charAt(0) == '\uFEFF') {
            configText = configText.substring(1);
        }
        try {
            Scanner scanner = new Scanner(configText);
            String value = scanner.readPresentationGpuDevice();
            scanner.skipWhitespace();
            if (!scanner.atEnd()) {
                return null;
            }
            return value == null || isAsciiBlank(value) ? null : asciiTrim(value);
        } catch (Malformed malformed) {
            return null;
        }
    }

    /**
     * Whether {@code value} is empty or all ASCII whitespace
     * (space/tab/CR/LF/VT/FF). Config/property whitespace is ASCII, so a
     * control-only or em-space-only value is a (non-matching) name, not
     * blank - unlike {@code String.isBlank}, which also reads Unicode
     * whitespace and FS-GS-RS-US as blank.
     */
    private static boolean isAsciiBlank(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!isAsciiWhitespace(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@code value} with ASCII whitespace (space/tab/CR/LF/VT/FF) trimmed
     * from both ends. A control pad is kept, like an em-space pad, instead
     * of being removed by {@code String.trim} (which removes every control
     * at or below space) and landing as the canonical spelling.
     */
    private static String asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f';
    }

    /** Internal control flow for malformed input; never escapes {@link #parse}. */
    private static final class Malformed extends Exception {
    }

    /** A minimal JSON scanner: objects, arrays, strings, and literals, nothing more. */
    private static final class Scanner {
        // Real configs nest a handful of levels; anything past this is
        // malformed for this reader, and refusing it here keeps a deeply
        // nested value in another section from overflowing the recursion
        // instead of resolving to no preference.
        private static final int MAX_NESTING_DEPTH = 512;

        private final String text;
        private int index;
        private int depth;

        Scanner(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return this.index >= this.text.length();
        }

        void skipWhitespace() {
            while (!atEnd()) {
                char c = this.text.charAt(this.index);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                    return;
                }
                this.index++;
            }
        }

        /** Reads the root object and returns its presentation.gpu_device, or null. */
        String readPresentationGpuDevice() throws Malformed {
            String found = null;
            expect('{');
            skipWhitespace();
            if (consume('}')) {
                return null;
            }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                expect(':');
                if ("presentation".equals(key)) {
                    found = readPresentationObject();
                } else {
                    skipValue();
                }
                skipWhitespace();
                if (consume('}')) {
                    return found;
                }
                expect(',');
            }
        }

        /** Reads the presentation value; a non-object value carries no preference. */
        private String readPresentationObject() throws Malformed {
            skipWhitespace();
            if (atEnd() || this.text.charAt(this.index) != '{') {
                skipValue();
                return null;
            }
            String found = null;
            expect('{');
            skipWhitespace();
            if (consume('}')) {
                return null;
            }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                expect(':');
                if ("gpu_device".equals(key)) {
                    skipWhitespace();
                    if (!atEnd() && this.text.charAt(this.index) == '"') {
                        // Gson keeps the last duplicate key; mirror that.
                        found = readString();
                    } else {
                        skipValue();
                        found = null;
                    }
                } else {
                    skipValue();
                }
                skipWhitespace();
                if (consume('}')) {
                    return found;
                }
                expect(',');
            }
        }

        private void skipValue() throws Malformed {
            skipWhitespace();
            if (atEnd()) {
                throw new Malformed();
            }
            char c = this.text.charAt(this.index);
            if (c == '"') {
                readString();
            } else if (c == '{' || c == '[') {
                if (++this.depth > MAX_NESTING_DEPTH) {
                    throw new Malformed();
                }
                try {
                    if (c == '{') {
                        skipObject();
                    } else {
                        skipArray();
                    }
                } finally {
                    this.depth--;
                }
            } else {
                skipLiteral();
            }
        }

        private void skipObject() throws Malformed {
            expect('{');
            skipWhitespace();
            if (consume('}')) {
                return;
            }
            while (true) {
                skipWhitespace();
                readString();
                skipWhitespace();
                expect(':');
                skipValue();
                skipWhitespace();
                if (consume('}')) {
                    return;
                }
                expect(',');
            }
        }

        private void skipArray() throws Malformed {
            expect('[');
            skipWhitespace();
            if (consume(']')) {
                return;
            }
            while (true) {
                skipValue();
                skipWhitespace();
                if (consume(']')) {
                    return;
                }
                expect(',');
            }
        }

        private void skipLiteral() throws Malformed {
            int start = this.index;
            while (!atEnd()) {
                char c = this.text.charAt(this.index);
                if (c == ',' || c == '}' || c == ']' || c == ' ' || c == '\t'
                        || c == '\n' || c == '\r') {
                    break;
                }
                this.index++;
            }
            String literal = this.text.substring(start, this.index);
            if (!literal.equals("true") && !literal.equals("false") && !literal.equals("null")
                    && !isNumberLiteral(literal)) {
                throw new Malformed();
            }
        }

        /**
         * Whether {@code literal} is a JSON number, exactly the grammar
         * {@code -?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?} the old
         * {@code String.matches} check compiled a regex for on every skipped
         * literal. Scanned by hand so skipping a config's numbers at boot
         * compiles nothing.
         */
        private static boolean isNumberLiteral(String literal) {
            int length = literal.length();
            int i = 0;
            if (i < length && literal.charAt(i) == '-') {
                i++;
            }
            if (i >= length) {
                return false;
            }
            char first = literal.charAt(i);
            if (first == '0') {
                i++;
            } else if (first >= '1' && first <= '9') {
                i++;
                while (i < length && isDigit(literal.charAt(i))) {
                    i++;
                }
            } else {
                return false;
            }
            if (i < length && literal.charAt(i) == '.') {
                i++;
                if (i >= length || !isDigit(literal.charAt(i))) {
                    return false;
                }
                while (i < length && isDigit(literal.charAt(i))) {
                    i++;
                }
            }
            if (i < length && (literal.charAt(i) == 'e' || literal.charAt(i) == 'E')) {
                i++;
                if (i < length && (literal.charAt(i) == '+' || literal.charAt(i) == '-')) {
                    i++;
                }
                if (i >= length || !isDigit(literal.charAt(i))) {
                    return false;
                }
                while (i < length && isDigit(literal.charAt(i))) {
                    i++;
                }
            }
            return i == length;
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private String readString() throws Malformed {
            expect('"');
            StringBuilder value = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw new Malformed();
                }
                char c = this.text.charAt(this.index++);
                if (c == '"') {
                    return value.toString();
                }
                if (c == '\\') {
                    value.append(readEscape());
                } else if (c < 0x20) {
                    throw new Malformed();
                } else {
                    value.append(c);
                }
            }
        }

        private char readEscape() throws Malformed {
            if (atEnd()) {
                throw new Malformed();
            }
            char escaped = this.text.charAt(this.index++);
            return switch (escaped) {
                case '"' -> '"';
                case '\\' -> '\\';
                case '/' -> '/';
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> readUnicodeEscape();
                default -> throw new Malformed();
            };
        }

        private char readUnicodeEscape() throws Malformed {
            if (this.index + 4 > this.text.length()) {
                throw new Malformed();
            }
            int code = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(this.text.charAt(this.index++), 16);
                if (digit < 0) {
                    throw new Malformed();
                }
                code = (code << 4) | digit;
            }
            return (char) code;
        }

        private void expect(char wanted) throws Malformed {
            skipWhitespace();
            if (atEnd() || this.text.charAt(this.index) != wanted) {
                throw new Malformed();
            }
            this.index++;
        }

        private boolean consume(char wanted) {
            if (!atEnd() && this.text.charAt(this.index) == wanted) {
                this.index++;
                return true;
            }
            return false;
        }
    }
}
