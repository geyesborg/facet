package org.soutalab.facet.core.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.soutalab.facet.forge.mixin.FacetMixinPlugin;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.ModProfileCensus;

/**
 * The declarative mod GL capability profiles: the compat layer's table of mods whose version
 * gate may be answered with an apparent version above the global one - under the GL45
 * advertising ruling's conditions, which this class exists to enforce mechanically:
 * <ol>
 *   <li>The profile is census-driven: a profile is declared only after a census of the mod's
 *   actual GL use (here: the GL45 advertising census of 2026-11-30), never speculatively.
 *   <li>The mod's actual-use set above the global advertisement is fully implemented in the
 *   converter's generic layer <i>before</i> the profile may fire - {@link #tryFire} checks
 *   the required set against {@link DirectGlCaptureEntry#isImplemented(String)} at fire time
 *   and refuses to fire (leaving the mod's own gate to stop it with its reasoned message)
 *   when any required command is missing.
 *   <li>The apparent raise is confined to the mod's own judgment seat: the global surfaces
 *   (context terms, GL_VERSION, GLCapabilities) are never touched; only the one field read
 *   inside the mod's own gate class is rewritten, by {@link FacetModProfileTransformer}.
 *   <li>Registration is a code declaration in this table only. There is no user-config switch.
 *   <li>Firing is logged and exposed (the verify summary's {@code modProfiles} fragment), and
 *   refusals or losses while a profile is active are charged as Breaches by
 *   {@link ModProfileCensus} - a nonzero Breach count fails the run and revokes the profile's
 *   standing until the cause is read.
 * </ol>
 * This layer owns the mod names; facet-vulkan knows only the generic capability ledger
 * ({@code DirectGlCaptureEntry}) and the generic census ({@code ModProfileCensus}).
 */
public final class ModGlVersionProfiles {

    /** One declared profile: a mod's judgment seat, the flag read there, and what must be real. */
    public static final class Profile {
        /** Short stable id, used in logs, the verify summary and the Breach census. */
        public final String id;
        /** Dotted binary name of the class whose capability-field read is the judgment seat. */
        public final String targetClass;
        /** Internal name of the capabilities class that owns the read field. */
        public final String capsOwner;
        /** The boolean capabilities field the gate reads. */
        public final String flagField;
        /** The version the seat will apparently report, for logs and records (e.g. "4.5"). */
        public final String advertisedVersion;
        /**
         * The mod's actual-use commands above the global advertisement, from its census.
         * The profile may fire only when every one is implemented in the generic layer.
         */
        public final Set<String> requiredCommands;

        private volatile boolean fired;

        public Profile(String id, String targetClass, String capsOwner, String flagField,
                       String advertisedVersion, Set<String> requiredCommands) {
            this.id = id;
            this.targetClass = targetClass;
            this.capsOwner = capsOwner;
            this.flagField = flagField;
            this.advertisedVersion = advertisedVersion;
            this.requiredCommands = Collections.unmodifiableSet(new LinkedHashSet<>(requiredCommands));
        }

        /** {@return whether this profile has fired (its seat was rewritten under a proven contract)} */
        public boolean fired() {
            return this.fired;
        }
    }

    private static final List<Profile> PROFILES = new ArrayList<>();

    static {
        // fp2 (FarPlane2): the GL45 advertising census (2026-11-30) measured its post-3.3
        // vocabulary from the shipping jar - the seven commands below are its whole actual-use
        // set above the global 3.3 advertisement, and its only consumer of the OpenGL45 flag
        // is the preInit gate in FP2Client. All seven are implemented in the converter's
        // generic layer (the indirect/compute family routed to the executor, glMemoryBarrier
        // to its submission-order door, glClipControl to the clip control ledger), so the
        // apparent 4.5 at fp2's own judgment seat - the OpenGL45 field read inside its OpenGL
        // class initialiser - promises nothing the converter does not execute.
        register(new Profile(
                "fp2-opengl45",
                "net.daporkchop.fp2.client.gl.OpenGL",
                "org/lwjgl/opengl/ContextCapabilities",
                "OpenGL45",
                "4.5",
                Set.of("glDispatchCompute", "glDispatchComputeIndirect",
                        "glMultiDrawElementsIndirect", "glMultiDrawArraysIndirect",
                        "glDrawElementsIndirect", "glMemoryBarrier", "glClipControl")));
    }

    private ModGlVersionProfiles() {
    }

    /**
     * Registers one profile. Code declaration only - there is no config path to this method.
     * A null profile, a profile with a null id or seat field, a duplicate id, or a duplicate
     * judgment seat (same target class, caps owner and flag field) is refused before the table
     * changes: both readers take the first match - the transformer rewrites a seat for the
     * first profile claiming it and {@link #resolveAdvertisedFlag} answers for the first
     * profile with the id - so a second declaration under either key would be silently dead,
     * and a null entry would poison every later consult. The refusal is loud at declaration
     * time instead, while the table keeps exactly the profiles already declared.
     */
    public static synchronized void register(Profile profile) {
        if (profile == null || profile.id == null || profile.targetClass == null
                || profile.capsOwner == null || profile.flagField == null) {
            throw new IllegalArgumentException(
                    "mod GL profile and its id/targetClass/capsOwner/flagField must be non-null");
        }
        for (Profile declared : PROFILES) {
            if (declared.id.equals(profile.id)) {
                throw new IllegalArgumentException(
                        "duplicate mod GL profile id: " + profile.id);
            }
            if (declared.targetClass.equals(profile.targetClass)
                    && declared.capsOwner.equals(profile.capsOwner)
                    && declared.flagField.equals(profile.flagField)) {
                throw new IllegalArgumentException("duplicate mod GL profile seat: "
                        + profile.targetClass + " reads " + profile.capsOwner + "."
                        + profile.flagField + " already claimed by " + declared.id);
            }
        }
        PROFILES.add(profile);
    }

    /** {@return every declared profile, in declaration order} */
    public static synchronized List<Profile> profiles() {
        return Collections.unmodifiableList(new ArrayList<>(PROFILES));
    }

    /** {@return the profiles whose judgment seat is the named class (dotted binary name)} */
    public static synchronized List<Profile> profilesForTarget(String dottedClassName) {
        List<Profile> matches = new ArrayList<>();
        for (Profile profile : PROFILES) {
            if (profile.targetClass.equals(dottedClassName)) {
                matches.add(profile);
            }
        }
        return matches;
    }

    /**
     * {@return the required commands of the profile that the converter does not implement} -
     * the contract's failing half, empty when the contract holds.
     */
    public static List<String> missingCommands(Profile profile) {
        List<String> missing = new ArrayList<>();
        for (String command : profile.requiredCommands) {
            if (!DirectGlCaptureEntry.isImplemented(command)) {
                missing.add(command);
            }
        }
        return missing;
    }

    /**
     * The firing decision, made by the transformer at the moment the judgment seat is about to
     * be rewritten: the profile fires only when its whole required set is implemented. A
     * profile that cannot prove its contract does not fire, the seat keeps the global answer,
     * and the mod's own gate stops it with its reasoned message - the state this system exists
     * to improve on is a silent pass into unimplemented calls, never a reasoned stop.
     *
     * @return true when the profile is fired (possibly by an earlier call) and the seat may be
     * rewritten
     */
    public static boolean tryFire(Profile profile) {
        if (profile.fired()) {
            return true;
        }
        List<String> missing = missingCommands(profile);
        if (!missing.isEmpty()) {
            FacetMixinPlugin.LOGGER.error(
                    "Mod GL profile {} NOT fired: required commands are not implemented in the converter: {}",
                    profile.id, missing);
            return false;
        }
        synchronized (profile) {
            if (profile.fired()) {
                return true;
            }
            profile.fired = true;
        }
        ModProfileCensus.noteFiring(profile.id);
        FacetMixinPlugin.LOGGER.info(
                "Mod GL profile {} fired: {} will apparently report OpenGL {} at its own judgment seat "
                        + "(global advertisement unchanged); required set of {} commands verified implemented",
                profile.id, profile.targetClass, profile.advertisedVersion,
                Integer.valueOf(profile.requiredCommands.size()));
        return true;
    }

    /**
     * The judgment-seat helper {@link FacetModProfileTransformer} rewrites a covered field
     * read into: answers the profile's apparent flag value - true only when the named profile
     * has fired under a proven contract, false otherwise (which is also the global answer for
     * a flag above the global advertisement, so an unfired profile changes nothing).
     */
    public static boolean resolveAdvertisedFlag(Object capabilities, String profileId) {
        for (Profile profile : profiles()) {
            if (profile.id.equals(profileId)) {
                return profile.fired();
            }
        }
        return false;
    }
}
