package org.soutalab.facet.vulkan;

import java.util.List;
import java.util.Locale;

/**
 * The recorded hardware-profile gate table: the paths a measured hardware profile has shown to be dangerous,
 * and the feature each one gates. Inherited from the 0.3 series (survey S5-T09), where the table was the
 * recorded place for such profiles - Vulcanizator's survival layer is its ancestor: there, a path known to
 * kill the process on a measured profile is gated <em>before start</em>, outside the normal config system,
 * because preventing the command from being recorded is the only defence a native crash leaves.
 * <p>
 * An entry gates a feature's <em>default</em>. A deliberate opt-in at the hard layer (the feature's own JVM
 * property, set by a user who knows the profile) remains honoured: that is the recorded decision for the
 * async presenter (external A/B testing is intentional, not a stale flag), and the gate's job is that no
 * user reaches the dangerous path by default or by accident.
 * <p>
 * Entries are added only on measurement - a crash or failure observed on the named profile, cited in the
 * entry. A suspicion earns no gate: issue #422's FIFO flicker on the RX 7900 XTX was not code-indicted and
 * is deliberately absent here. An unmeasured profile gates nothing.
 */
public final class HardwareProfileGates {

    /** A feature a hardware profile can gate. */
    public enum GatedFeature {
        /** The async presenter (frame submits and present on a worker thread). */
        ASYNC_PRESENT("asyncPresent");

        private final String id;

        GatedFeature(String id) {
            this.id = id;
        }

        /** {@return the feature's id, as it appears in diagnostics}. */
        public String id() {
            return this.id;
        }
    }

    /** One recorded profile: the OS substring (and device substring, when the profile names one) it matches. */
    private record Entry(GatedFeature feature, String osSubstring, String deviceSubstring, String citation) {
        private boolean matches(String osName, String deviceName) {
            if (osName == null || !containsFolded(osName, this.osSubstring)) {
                return false;
            }
            if (this.deviceSubstring == null) {
                return true;
            }
            // A device-keyed profile fires only when the device is actually named: an unnamed device cannot
            // be claimed to be the measured one.
            return deviceName != null && containsFolded(deviceName, this.deviceSubstring);
        }

        /**
         * Whether {@code name} contains the recorded lower-case substring, case-insensitively.
         * The search jumps between first-character candidates (either case) with the intrinsic
         * {@code indexOf} and fold-checks each candidate in place, instead of pre-scanning the
         * whole name for non-ASCII and then searching char by char: the batch benchmark
         * (seats 426-475) measured that shape slower than the lowered copy it replaced on
         * normal names and much slower on long ones, while this shape measured even with the
         * lowered copy on normal names and faster on long ones (equality first, every BMP
         * character in each seat, 0 mismatches). A recorded substring carrying a non-ASCII or
         * upper-case character, and a miss on a name carrying a non-ASCII character (which
         * could lower into the substring), keep the original
         * {@code toLowerCase(Locale.ROOT)} ruling whole, so any Unicode fold resolves exactly
         * as before.
         */
        private static boolean containsFolded(String name, String substring) {
            if (substring.isEmpty()) {
                return true;
            }
            for (int i = 0; i < substring.length(); i++) {
                char c = substring.charAt(i);
                if (c > 0x7F || (c >= 'A' && c <= 'Z')) {
                    return name.toLowerCase(Locale.ROOT).contains(substring);
                }
            }
            char first = substring.charAt(0);
            char upper = first >= 'a' && first <= 'z' ? (char) (first - ('a' - 'A')) : first;
            int from = 0;
            while (true) {
                int lowerAt = name.indexOf(first, from);
                int upperAt = upper == first ? -1 : name.indexOf(upper, from);
                int start = lowerAt < 0 ? upperAt : upperAt < 0 ? lowerAt : Math.min(lowerAt, upperAt);
                if (start < 0 || start + substring.length() > name.length()) {
                    break;
                }
                boolean matches = true;
                for (int i = 1; i < substring.length(); i++) {
                    char c = name.charAt(start + i);
                    if (c >= 'A' && c <= 'Z') {
                        c = (char) (c + ('a' - 'A'));
                    }
                    if (c != substring.charAt(i)) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return true;
                }
                from = start + 1;
            }
            for (int i = 0; i < name.length(); i++) {
                if (name.charAt(i) > 0x7F) {
                    return name.toLowerCase(Locale.ROOT).contains(substring);
                }
            }
            return false;
        }
    }

    private static final List<Entry> ENTRIES = List.of(
            new Entry(GatedFeature.ASYNC_PRESENT, "win", null,
                    "async presenter benchmarked on Intel/Linux and AMD/Linux only; external Win11/RTX3070 "
                            + "testing twice lost the Vulkan device while the worker was submitting deferred "
                            + "batches (recorded at VulkanContext's async-present default)"));

    private HardwareProfileGates() {
    }

    /**
     * {@return whether a recorded hardware profile gates the feature on this OS / device}: the feature's
     * default must be its safe value here.
     *
     * @param osName     the OS name ({@code os.name}); null matches nothing
     * @param deviceName the Vulkan device name when known; null matches only OS-keyed entries
     */
    public static boolean gated(GatedFeature feature, String osName, String deviceName) {
        return matching(feature, osName, deviceName) != null;
    }

    /** {@return the citation of the profile gating the feature here, or null when no profile gates it}. */
    public static String citation(GatedFeature feature, String osName, String deviceName) {
        Entry entry = matching(feature, osName, deviceName);
        return entry == null ? null : entry.citation();
    }

    private static Entry matching(GatedFeature feature, String osName, String deviceName) {
        for (Entry entry : ENTRIES) {
            if (entry.feature() == feature && entry.matches(osName, deviceName)) {
                return entry;
            }
        }
        return null;
    }
}
