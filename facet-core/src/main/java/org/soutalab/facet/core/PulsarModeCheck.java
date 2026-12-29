package org.soutalab.facet.core;

/**
 * Pulsar Lighting Engine mode detection (#5700 slice 1): reads the
 * {@code lightingMode} value out of {@code config/pulsar.cfg} text so
 * startup can report RGB mode instead of silently rendering scalar
 * light. Detection and honesty only — no RGB consumption (#6341),
 * no editing Pulsar's config, no refusal.
 *
 * <p>Grammar accepted, pinned in the #5700 claim: both the
 * Forge-config form {@code S:lightingMode=RGB} and the plain form
 * {@code lightingMode=RGB}, in any section, with {@code #} comment
 * lines skipped and whitespace around {@code =} allowed. Only the
 * exact uppercase values {@code RGB} and {@code SCALAR} (the values
 * Pulsar documents) are recognised; anything else — lowercase,
 * quoted, unknown — is {@link Verdict#UNKNOWN}, never a false
 * SCALAR. When the key appears more than once the last occurrence
 * wins, recognised or not.
 */
public final class PulsarModeCheck {
    public enum Verdict {
        RGB,
        SCALAR,
        UNKNOWN
    }

    private PulsarModeCheck() {
    }

    /**
     * The verdict for one config text. {@code null} (absent or
     * unreadable config) and text with no {@code lightingMode} key
     * are {@link Verdict#UNKNOWN}: RGB is Pulsar's documented
     * default, but a mode that was not read is not asserted.
     */
    public static Verdict verdict(String configText) {
        if (configText == null) {
            return Verdict.UNKNOWN;
        }
        Verdict result = Verdict.UNKNOWN;
        int length = configText.length();
        int lineStart = 0;
        while (lineStart <= length) {
            int lineEnd = configText.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = length;
            }
            Verdict line = verdictOfLine(configText, lineStart, lineEnd);
            if (line != null) {
                result = line;
            }
            if (lineEnd == length) {
                break;
            }
            lineStart = lineEnd + 1;
        }
        return result;
    }

    /** The verdict one line declares, or {@code null} if it declares none. */
    private static Verdict verdictOfLine(String text, int start, int end) {
        int i = skipWhitespace(text, start, end);
        if (i >= end || text.charAt(i) == '#') {
            return null;
        }
        // Optional Forge-config type prefix, e.g. S:lightingMode=RGB.
        if (i + 1 < end && text.charAt(i) == 'S' && text.charAt(i + 1) == ':') {
            i += 2;
        }
        String key = "lightingMode";
        if (end - i < key.length() || !text.regionMatches(i, key, 0, key.length())) {
            return null;
        }
        i = skipWhitespace(text, i + key.length(), end);
        if (i >= end || text.charAt(i) != '=') {
            return null;
        }
        i = skipWhitespace(text, i + 1, end);
        int valueEnd = end;
        while (valueEnd > i && isWhitespace(text.charAt(valueEnd - 1))) {
            valueEnd--;
        }
        if (valueEnd - i == 3 && text.regionMatches(i, "RGB", 0, 3)) {
            return Verdict.RGB;
        }
        if (valueEnd - i == 6 && text.regionMatches(i, "SCALAR", 0, 6)) {
            return Verdict.SCALAR;
        }
        return Verdict.UNKNOWN;
    }

    private static int skipWhitespace(String text, int i, int end) {
        while (i < end && isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r';
    }

    /**
     * The one startup line for a detected Pulsar, or {@code null}
     * when Pulsar is absent. SCALAR is the supported mode and gets
     * an info record; RGB and UNKNOWN get a warning naming the
     * supported setting. The UNKNOWN wording does not assert a
     * mode that was not read.
     */
    public static String startupLine(boolean pulsarLoaded, String version, Verdict verdict) {
        if (!pulsarLoaded) {
            return null;
        }
        String named = version == null || version.isEmpty()
                ? "Pulsar Lighting Engine"
                : "Pulsar Lighting Engine " + version;
        if (verdict == Verdict.SCALAR) {
            return named + " detected with lightingMode=SCALAR, the mode Facet supports.";
        }
        if (verdict == Verdict.RGB) {
            return named + " is in RGB lighting mode (lightingMode=RGB in config/pulsar.cfg)."
                    + " Facet currently renders scalar light only, so coloured light will not show."
                    + " Set lightingMode=SCALAR in config/pulsar.cfg for the supported mode.";
        }
        return named + " detected, but no lightingMode=SCALAR was found in config/pulsar.cfg"
                + " (RGB is Pulsar's default). Facet currently renders scalar light only, so"
                + " coloured light will not show in RGB mode. Set lightingMode=SCALAR in"
                + " config/pulsar.cfg for the supported mode.";
    }
}
