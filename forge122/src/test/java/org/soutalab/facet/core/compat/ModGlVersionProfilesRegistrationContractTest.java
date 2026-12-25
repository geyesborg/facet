package org.soutalab.facet.core.compat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.compat.ModGlVersionProfiles.Profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registration integrity for the mod GL profile table: both readers take the first match -
 * the transformer rewrites a judgment seat for the first profile claiming it and
 * {@code resolveAdvertisedFlag} answers for the first profile with the id - so a duplicate
 * id or duplicate seat would be silently dead, and a null entry would poison every later
 * consult. Registration refuses all three before the table changes.
 */
class ModGlVersionProfilesRegistrationContractTest {

    private static Profile profile(String id, String targetClass) {
        return new Profile(id, targetClass, "testfixture/registration/Caps", "OpenGL45", "4.5",
                Set.of("glClipControl"));
    }

    @Test
    void duplicateIdIsRefusedAndTheTableIsUnchanged() {
        Profile declared = profile("fixture-reg-duplicate-id",
                "testfixture.registration.GateDuplicateId");
        ModGlVersionProfiles.register(declared);
        List<Profile> before = ModGlVersionProfiles.profiles();

        Profile shadow = profile("fixture-reg-duplicate-id",
                "testfixture.registration.GateShadowed");
        assertThrows(IllegalArgumentException.class,
                () -> ModGlVersionProfiles.register(shadow),
                "a second profile under a declared id would never be reached by "
                        + "resolveAdvertisedFlag's first match");
        assertEquals(before, ModGlVersionProfiles.profiles(),
                "a refused registration must leave the table exactly as declared");
        assertTrue(ModGlVersionProfiles
                        .profilesForTarget("testfixture.registration.GateShadowed").isEmpty(),
                "the refused shadow profile must not claim its seat either");
        assertSame(declared, ModGlVersionProfiles
                .profilesForTarget("testfixture.registration.GateDuplicateId").get(0));
    }

    @Test
    void duplicateSeatIsRefusedAndTheTableIsUnchanged() {
        Profile declared = profile("fixture-reg-duplicate-seat",
                "testfixture.registration.GateDuplicateSeat");
        ModGlVersionProfiles.register(declared);
        List<Profile> before = ModGlVersionProfiles.profiles();

        Profile shadow = profile("fixture-reg-duplicate-seat-shadow",
                "testfixture.registration.GateDuplicateSeat");
        assertThrows(IllegalArgumentException.class,
                () -> ModGlVersionProfiles.register(shadow),
                "a second profile on the same target/caps/flag seat would never be reached "
                        + "by the transformer's first match");
        assertEquals(before, ModGlVersionProfiles.profiles(),
                "a refused registration must leave the table exactly as declared");
        List<Profile> seat = ModGlVersionProfiles
                .profilesForTarget("testfixture.registration.GateDuplicateSeat");
        assertEquals(1, seat.size());
        assertSame(declared, seat.get(0));
    }

    @Test
    void nullProfileAndNullSeatFieldsAreRefusedAndValidRegistrationStillWorks() {
        List<Profile> before = ModGlVersionProfiles.profiles();
        assertThrows(IllegalArgumentException.class,
                () -> ModGlVersionProfiles.register(null));
        assertThrows(IllegalArgumentException.class, () -> ModGlVersionProfiles.register(
                new Profile(null, "testfixture.registration.GateNullId",
                        "testfixture/registration/Caps", "OpenGL45", "4.5",
                        Set.of("glClipControl"))));
        assertThrows(IllegalArgumentException.class, () -> ModGlVersionProfiles.register(
                new Profile("fixture-reg-null-target", null,
                        "testfixture/registration/Caps", "OpenGL45", "4.5",
                        Set.of("glClipControl"))));
        assertThrows(IllegalArgumentException.class, () -> ModGlVersionProfiles.register(
                new Profile("fixture-reg-null-caps",
                        "testfixture.registration.GateNullCaps", null, "OpenGL45", "4.5",
                        Set.of("glClipControl"))));
        assertThrows(IllegalArgumentException.class, () -> ModGlVersionProfiles.register(
                new Profile("fixture-reg-null-flag",
                        "testfixture.registration.GateNullFlag",
                        "testfixture/registration/Caps", null, "4.5",
                        Set.of("glClipControl"))));
        assertEquals(before, ModGlVersionProfiles.profiles(),
                "refused registrations must not poison the table for later consults");

        Profile valid = profile("fixture-reg-valid-after-refusals",
                "testfixture.registration.GateValidAfterRefusals");
        ModGlVersionProfiles.register(valid);
        assertSame(valid, ModGlVersionProfiles
                .profilesForTarget("testfixture.registration.GateValidAfterRefusals").get(0));
    }
}
