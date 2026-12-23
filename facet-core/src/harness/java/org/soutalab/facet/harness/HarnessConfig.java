package org.soutalab.facet.harness;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * The one place the test harness is configured from, since the 2026-11-20 flag consolidation.
 * <p>
 * The launch surface is a single switch: {@code -Dfacet.validation=true}. The
 * {@code facet.validation.*} properties and the harness {@code facet.vulkan.*} switches that used to
 * ride on the fixture's command line no longer have readers of their own; their readers ask this class
 * instead, and this class still honours the spellings as a fallback layer (see the resolution order
 * below). A normal run
 * (no switch) must observe exactly the behaviour the code had with no {@code -D} at all, so every
 * accessor falls back to the reader's own shipping default while the switch is off.
 * <p>
 * The {@code facet.debug.*} family is only partly consolidated, and the split is stated here because
 * it is invisible from any single call site: of the debug switches, exactly two ({@code buildFlow} and
 * {@code markTrace}) are read through this class. The rest - 48 distinct keys as of 2026-11-21 - are
 * still read directly from {@code -Dfacet.debug.*} at their call sites, take effect with or without
 * the master switch, and never consult the harness file: naming one of them in the file does nothing.
 * That is the current semantics, documented rather than changed (bughunt 09-02): routing those readers
 * through here would put them behind the master switch and change when they fire. So the route a given
 * switch takes is decided by its reader - if the reader calls this class, the file works; if it reads
 * {@code facet.debug.*} itself, only the command line works.
 * <p>
 * Per-leg variation lives in a file, not on the command line: {@code facet-harness.properties} in the
 * process working directory (the fixture's run directory), or in its {@code config} subdirectory. Keys are
 * the short names - the property name with its {@code facet.validation.} / {@code facet.vulkan.}
 * prefix removed (and, for the two debug traces named above, the {@code facet.debug.} prefix) - so
 * {@code frameBudgetLines=2000} is what
 * {@code -Dfacet.vulkan.frameBudgetLines=2000} used to say. The file is read once, lazily, and a missing
 * or unreadable file is simply an empty one: the harness profile below is the standard leg, and the file
 * exists for the legs that differ from it (measurement legs turn the frame budget on and the periodic dumps
 * off; gate legs add tick timings and the build-flow trace).
 * <p>
 * Resolution order for every accessor: the file's value, then - with the master switch on - the
 * pre-consolidation command-line spellings ({@code facet.vulkan.<key>}, then
 * {@code facet.validation.<key>}), then the harness default the call site passes, then the shipping
 * default the call site passes. Boolean accessors take no separate shipping default: off is the only
 * shipping state for a harness boolean, which keeps an instrument from waking up in a player's run
 * because a call site picked a cheerful default.
 * <p>
 * The command-line layer exists because its absence failed silently, twice: the consolidation removed
 * the {@code -D} readers, but leg command lines kept carrying the spellings, and nothing anywhere said
 * they were being ignored - QUEUE 641's {@code litFog} premise and the 2026-11-22 FPS A/B's
 * {@code presentReadback=false} (the readback it meant to disable ran on every present of both facet
 * runs) were both measured under a switch the leg believed it had set. The layer sits below the file,
 * so a leg that writes the file still wins, and it is gated on the master switch, so a player's run
 * observes exactly the behaviour it had before: no file, no harness.
 */
public final class HarnessConfig {

    /**
     * The master switch, and the only {@code facet.validation} property read anywhere in the tree.
     * It is not the only test-related property read in the tree: the unconsolidated
     * {@code facet.debug.*} switches (see the class javadoc) are read directly at their call sites.
     */
    private static final String MASTER_PROPERTY = "facet.validation";
    private static final java.util.concurrent.ConcurrentHashMap<String, String[]> LEGACY_KEY_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private HarnessConfig() {
    }

    /** Whether the validation harness is on: {@code -Dfacet.validation=true} was passed. */
    public static boolean enabled() {
        String value = System.getProperty(MASTER_PROPERTY);
        if (value == null) {
            return false;
        }
        String trimmed = asciiTrim(value);
        // The DebugProps switch grammar, spelled locally because the
        // harness source set ships as its own artifact and cannot reach
        // that class: "1"/"true" on, "0"/"false" off, surrounding ASCII
        // whitespace ignored. Boolean.getBoolean read "=1" and a padded
        // " true " as off, so a leg arming the whole harness that way ran
        // with every instrument dark and no sign the master switch never
        // woke. A control or Unicode pad is not switch whitespace and
        // stays off. FramePassTimings' switch-latch fingerprint asks this
        // method rather than carrying its own spelling of the grammar, so
        // the master switch's two readers cannot drift apart.
        return trimmed.equals("1") || Boolean.parseBoolean(trimmed);
    }

    /**
     * The pre-consolidation command-line spelling of a key, or null when it is not set or the harness is
     * off. The {@code facet.vulkan.} spelling is the harness's own and wins; the
     * {@code facet.validation.} spelling is the fixture's and is asked second. Gated on the master
     * switch so the layer cannot wake an instrument in a player's run.
     */
    private static String legacyValue(String key) {
        if (!enabled()) {
            return null;
        }
        String[] pair = LEGACY_KEY_CACHE.get(key);
        if (pair == null) {
            pair = new String[] { "facet.vulkan." + key, "facet.validation." + key };
            LEGACY_KEY_CACHE.putIfAbsent(key, pair);
        }
        String value = System.getProperty(pair[0]);
        if (value != null) {
            return value;
        }
        return System.getProperty(pair[1]);
    }

    /** A key's configured value: the harness file first, then the legacy command-line spellings. */
    private static String value(String key) {
        String fromFile = FileValues.get(key);
        return fromFile != null ? fromFile : legacyValue(key);
    }

    /**
     * A harness boolean. With the switch on and no file entry, {@code harnessDefault} is the answer; with
     * the switch off, the answer is {@code false} unless the file names the key.
     */
    public static boolean bool(String key, boolean harnessDefault) {
        String value = value(key);
        if (value != null) {
            String trimmed = asciiTrim(value);
            // The DebugProps switch grammar, spelled locally because the
            // harness source set ships as its own artifact and cannot reach
            // that class: "1"/"true" on, "0"/"false" off, and an
            // unrecognised value forces off over the harness default.
            // Boolean.parseBoolean alone read "1" as off, so a leg arming
            // a harness boolean with =1 got silence with no sign the
            // instrument never woke. A control or Unicode pad is not
            // switch whitespace and stays unrecognised.
            return trimmed.equals("1") || Boolean.parseBoolean(trimmed);
        }
        return enabled() && harnessDefault;
    }

    /** A harness integer whose harness and shipping defaults differ. */
    public static int integer(String key, int harnessDefault, int shippingDefault) {
        String value = value(key);
        if (value != null) {
            try {
                return Integer.parseInt(asciiTrim(value));
            } catch (NumberFormatException ignored) {
                // A malformed file entry is a harness typo, not a reason to fail a frame over.
            }
        }
        return enabled() ? harnessDefault : shippingDefault;
    }

    /** A harness integer with one default for both shapes of run. */
    public static int integer(String key, int defaultValue) {
        return integer(key, defaultValue, defaultValue);
    }

    /** A harness long with one default for both shapes of run. */
    public static long longValue(String key, long defaultValue) {
        String value = value(key);
        if (value != null) {
            try {
                return Long.parseLong(asciiTrim(value));
            } catch (NumberFormatException ignored) {
                // As above: fall back rather than fail.
            }
        }
        return defaultValue;
    }

    /** A harness double with one default for both shapes of run. */
    public static double doubleValue(String key, double defaultValue) {
        String value = value(key);
        if (value != null) {
            String trimmed = asciiTrim(value);
            // Double.parseDouble trims every control at or below space itself, so a
            // control/Unicode pad left on an edge must be refused before it can land.
            if (!trimmed.isEmpty() && !hasEdgePad(trimmed)) {
                try {
                    return Double.parseDouble(trimmed);
                } catch (NumberFormatException ignored) {
                    // As above: fall back rather than fail.
                }
            }
        }
        return defaultValue;
    }

    /** A harness string whose harness and shipping defaults differ. */
    public static String string(String key, String harnessDefault, String shippingDefault) {
        String value = value(key);
        if (value != null) {
            return value;
        }
        return enabled() ? harnessDefault : shippingDefault;
    }

    /** A harness string with one default for both shapes of run. */
    public static String string(String key, String defaultValue) {
        return string(key, defaultValue, defaultValue);
    }

    /**
     * A harness directory, named by the file or - with the switch on - the legacy command-line spellings:
     * there is no default, because a run that did not ask for dumps must not grow a dump directory just
     * by enabling the harness. A relative value resolves against the working directory, so a fixture
     * template copied into a fresh run directory points at that directory's own folder without an
     * absolute path being rewritten per leg.
     */
    public static String path(String key) {
        String value = value(key);
        if (value == null) {
            return null;
        }
        Path parsed = Paths.get(asciiTrim(value));
        if (parsed.isAbsolute()) {
            return parsed.toString();
        }
        return Paths.get(System.getProperty("user.dir", ".")).resolve(parsed).toString();
    }

    /** Trims ASCII whitespace only: a control or Unicode pad is not file/switch whitespace. */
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
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000b' || c == '\f';
    }

    private static boolean hasEdgePad(String s) {
        char first = s.charAt(0);
        char last = s.charAt(s.length() - 1);
        return first <= ' ' || last <= ' '
                || Character.isWhitespace(first) || Character.isWhitespace(last);
    }

    /** The file's values, loaded once. Kept apart so the load order is the class-load order of this holder. */
    static final class FileValues {

        private static final Properties VALUES = load();

        private FileValues() {
        }

        static String get(String key) {
            return VALUES.getProperty(key);
        }

        private static Properties load() {
            return loadFrom(Paths.get(System.getProperty("user.dir", ".")));
        }

        /**
         * The two candidate files are one configuration kept in two places, so they merge: the
         * {@code config} subdirectory's file is the base and the working directory's own file overrides
         * it key by key. The earlier first-file-wins load silently dropped every key that lived only in
         * the shadowed file - a template carrying entries under {@code config} lost them the moment a
         * leg seeded a file of its own in the working directory, and nothing anywhere said so.
         */
        static Properties loadFrom(Path directory) {
            Properties properties = new Properties();
            loadInto(properties, directory.resolve("config").resolve("facet-harness.properties"));
            loadInto(properties, directory.resolve("facet-harness.properties"));
            return properties;
        }

        private static void loadInto(Properties properties, Path candidate) {
            if (!Files.isRegularFile(candidate)) {
                return;
            }
            try (InputStream input = Files.newInputStream(candidate)) {
                properties.load(input);
            } catch (IOException ignored) {
                // An unreadable harness file must not take the game down with it; the profile applies.
            }
        }
    }
}
