package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic physical-device ranking for the GL-less path (issue #1881).
 *
 * <p>Before this class, {@code VulkanContext.matchPhysicalDevice} took the first enumerated
 * device that satisfied the capability contract. Vulkan enumeration order is not stable
 * across runs or driver updates, so on a multi-GPU machine (discrete GPU + integrated GPU)
 * the choice could silently flip to the integrated GPU while the window sat on the discrete
 * GPU's display, and swapchain creation then failed with
 * {@code VK_ERROR_FORMAT_NOT_SUPPORTED} (-11) on a device whose surface formats were probed
 * as present-capable through a different path.
 *
 * <p>The ranking here never consults enumeration order:
 * <ol>
 *   <li>An explicit user preference ({@code presentation.gpu_device}) that matches a
 *       candidate wins: {@code discrete} / {@code integrated} select by device type, any
 *       other non-{@code auto} value matches by case-insensitive device-name substring or
 *       exact device UUID.</li>
 *   <li>Otherwise discrete GPUs rank above integrated, above virtual, above other types
 *       (CPU devices are already excluded by the capability contract).</li>
 *   <li>Ties break on device name, then UUID, so the result is a pure function of the
 *       candidate set.</li>
 * </ol>
 * An explicit preference that matches nothing falls back to the automatic ranking; the
 * caller logs a warning in that case (see {@link #preferenceMatched}).
 */
final class DeviceSelection {

    /** One eligible candidate, reduced to the fields the ranking reads. */
    record Candidate(String name, String uuid, int deviceType) {
    }

    /** Vulkan device-type values, mirrored so this class stays free of LWJGL imports. */
    static final int TYPE_OTHER = 0;
    static final int TYPE_INTEGRATED = 1;
    static final int TYPE_DISCRETE = 2;
    static final int TYPE_VIRTUAL = 3;
    static final int TYPE_CPU = 4;

    private DeviceSelection() {
    }

    /** Lower is better. Discrete first: it is the GPU that can drive a gaming workload. */
    static int typeRank(int deviceType) {
        return switch (deviceType) {
            case TYPE_DISCRETE -> 0;
            case TYPE_INTEGRATED -> 1;
            case TYPE_VIRTUAL -> 2;
            case TYPE_CPU -> 3;
            default -> 4;
        };
    }

    /** Whether {@code preference} names this candidate (type keyword, name substring, or UUID). */
    static boolean preferenceMatches(String preference, Candidate candidate) {
        if (preference == null) {
            return false;
        }
        // ASCII case only: Unicode lowercasing also folds the kelvin
        // sign (U+212A) to k, so a kelvin-spelled name substring
        // (blac\u212Awell) selected that GPU instead of matching
        // nothing and falling back to the automatic ranking.
        String wanted = asciiLowerCase(asciiTrim(preference));
        if (wanted.isEmpty() || wanted.equals("auto")) {
            return false;
        }
        if (wanted.equals("discrete")) {
            return candidate.deviceType() == TYPE_DISCRETE;
        }
        if (wanted.equals("integrated")) {
            return candidate.deviceType() == TYPE_INTEGRATED;
        }
        return asciiLowerCase(candidate.uuid()).equals(wanted)
                || asciiLowerCase(candidate.name()).contains(wanted);
    }

    /**
     * Whether {@code preference} is the automatic choice ({@code auto}, blank or
     * null), so the caller owes no unmatched-preference warning. ASCII trim and
     * case only, like {@link #preferenceMatches}: {@code String.trim} also
     * removes every control at or below space, so a control-padded
     * {@code auto} (or a lone control) read as automatic at the warning gate
     * while matching nothing here and silently falling back to the automatic
     * ranking. Package-private so the contract test can drive the seat the
     * warning gate reads.
     */
    static boolean isAutoOrBlank(String preference) {
        if (preference == null) {
            return true;
        }
        String wanted = asciiLowerCase(asciiTrim(preference));
        return wanted.isEmpty() || wanted.equals("auto");
    }

    /** Whether any candidate matches the preference (false for {@code auto}/blank/null). */
    static boolean preferenceMatched(String preference, List<Candidate> candidates) {
        for (Candidate candidate : candidates) {
            if (preferenceMatches(preference, candidate)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns a new list with the candidates in deterministic choice order: explicit
     * preference matches first, then device-type rank, then name, then UUID.
     */
    static List<Candidate> rank(String preference, List<Candidate> candidates) {
        List<Candidate> ordered = new ArrayList<Candidate>(candidates);
        Comparator<Candidate> byPreference = Comparator.comparingInt(
                candidate -> preferenceMatches(preference, candidate) ? 0 : 1);
        ordered.sort(byPreference
                .thenComparingInt(candidate -> typeRank(candidate.deviceType()))
                .thenComparing(Candidate::name)
                .thenComparing(Candidate::uuid));
        return ordered;
    }

    /**
     * {@code value} with ASCII whitespace (space/tab/CR/LF/VT/FF) trimmed
     * from both ends. Config whitespace is ASCII, so a control pad is kept,
     * like an em-space pad, instead of being removed by {@code String.trim}
     * (which removes every control at or below space) and matching as the
     * canonical preference.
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

    private static String asciiLowerCase(String value) {
        StringBuilder lowered = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                if (lowered == null) {
                    lowered = new StringBuilder(value.length()).append(value, 0, i);
                }
                lowered.append((char) (c + ('a' - 'A')));
            } else if (lowered != null) {
                lowered.append(c);
            }
        }
        return lowered == null ? value : lowered.toString();
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f';
    }
}
