package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link ProfileSet} freezes its declaration-order table at construction
 * and refuses null/empty names and null profiles, but never checked that
 * an entry's key agrees with the profile's own name. A mismatched entry
 * froze in: {@code forEach()} handed out the key while {@code scan()}
 * returned the profile under its own name, so the cycle order and the
 * matched profile named different profiles. {@code fromTree} always
 * stores a profile under its own name. The constructor now refuses a
 * mismatched entry by name; matching tables answer exactly as before.
 */
class ProfileSetEntryNameContractTest {

    private static Profile profile(String name) {
        return new Profile.Builder(name).option("BLOOM", "true").build();
    }

    @Test
    void mismatchedEntryNameIsRefusedByName() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("LOW", profile("HIGH"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new ProfileSet(ordered));
        assertTrue(e.getMessage().contains("LOW"), e.getMessage());
        assertTrue(e.getMessage().contains("HIGH"), e.getMessage());
    }

    @Test
    void sameProfileUnderTwoNamesIsRefused() {
        Profile shared = profile("LOW");
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("LOW", shared);
        ordered.put("HIGH", shared);
        assertThrows(IllegalArgumentException.class, () -> new ProfileSet(ordered));
    }

    @Test
    void caseDifferingEntryNameIsRefused() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("low", profile("LOW"));
        assertThrows(IllegalArgumentException.class, () -> new ProfileSet(ordered));
    }

    @Test
    void matchingNamesAnswerAsBefore() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("LOW", profile("LOW"));
        ordered.put("HIGH", profile("HIGH"));
        ProfileSet set = new ProfileSet(ordered);
        List<String> names = new ArrayList<>();
        set.forEach((name, profile) -> {
            names.add(name);
            assertEquals(name, profile.name);
        });
        assertEquals(List.of("LOW", "HIGH"), names);
        assertEquals(2, set.size());
    }
}
