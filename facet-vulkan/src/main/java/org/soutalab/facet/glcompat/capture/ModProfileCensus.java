package org.soutalab.facet.glcompat.capture;

import java.util.LinkedHashSet;
import java.util.Set;
import org.soutalab.facet.glcompat.GlCompatLog;

/**
 * Process-wide accounting for the declarative mod GL profiles (the forge122 compat layer's
 * {@code ModGlVersionProfiles}): which profiles have fired, and how many Breaches the run has
 * charged against them.
 * <p>
 * This census is deliberately generic: it knows profile <i>ids</i> as opaque strings and
 * nothing about any mod - the profile table, its target classes and its required-command sets
 * all live in the compat layer, and this module never learns a mod's name.
 * <p>
 * A Breach is the profile system's failure signal: while at least one profile is active, any
 * converter refusal, dropped draw, unknown symbol or dispatch failure is also charged here.
 * Caller attribution is not available at this layer (and caller-sensing is not a mechanism
 * this design uses), so the charge is session-scoped and fails safe: a Breach count above zero
 * in a leg or CI run means the profiled environment did not in fact cover everything the run
 * asked of the converter, and the profile stands revoked until the cause is read. The existing
 * refusal and loss counts keep their own totals unchanged; the Breach is an additional count,
 * never a replacement.
 */
public final class ModProfileCensus {
    private static final Set<String> FIRED = new LinkedHashSet<>();
    private static long firings;
    private static long breaches;

    private ModProfileCensus() {
    }

    /** Records one profile firing (its apparent-version seat was rewritten under a proven contract). */
    public static void noteFiring(String profileId) {
        boolean first;
        synchronized (FIRED) {
            first = FIRED.add(profileId);
            firings++;
        }
        if (first) {
            GlCompatLog.LOGGER.info("Mod GL profile fired: {}", profileId);
        }
    }

    /** {@return whether the named profile has fired in this process} */
    public static boolean fired(String profileId) {
        synchronized (FIRED) {
            return FIRED.contains(profileId);
        }
    }

    /** {@return whether any profile is active in this process} */
    public static boolean anyFired() {
        synchronized (FIRED) {
            return !FIRED.isEmpty();
        }
    }

    /**
     * Charges one Breach against the active profiles, when any are active. Called from the
     * refusal census, the drop census, and the capture entry's unknown-symbol and
     * dispatch-failure seats; a no-op in a run with no profile, so ordinary runs are untouched.
     */
    public static void noteBreach(String detail) {
        long count;
        synchronized (FIRED) {
            if (FIRED.isEmpty()) {
                return;
            }
            count = ++breaches;
        }
        if (count <= 16) {
            GlCompatLog.LOGGER.warn("Mod GL profile breach {}: {}", count, detail);
        }
    }

    public static long breachCount() {
        synchronized (FIRED) {
            return breaches;
        }
    }

    public static long firingCount() {
        synchronized (FIRED) {
            return firings;
        }
    }

    /** The verify-summary fragment: fired profile ids, firing total, and the Breach total. */
    public static String profileSummary() {
        synchronized (FIRED) {
            StringBuilder ids = new StringBuilder();
            for (String id : FIRED) {
                if (!ids.isEmpty()) {
                    ids.append(' ');
                }
                ids.append(id);
            }
            return "modProfiles=[" + ids + "] modProfileFirings=" + firings
                    + " modProfileBreaches=" + breaches;
        }
    }

    /** Clears all counts and the fired set. For tests only. */
    public static void resetForTest() {
        synchronized (FIRED) {
            FIRED.clear();
            firings = 0;
            breaches = 0;
        }
    }
}
