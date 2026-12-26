package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@link ProfileSet} freezes its declaration-order table at construction,
 * but never checked the entries inside it. A null or empty profile name
 * froze in as a phantom nothing can select by name - the properties
 * parser already refuses an empty profile name - and a null profile froze
 * in unchecked when it was the only entry, because the precedence sort
 * never compares a single element, then died unnamed in {@code scan()} or
 * {@code constrainedOptionNames()}. A null table died unnamed in the
 * freeze copy. The constructor now refuses those entries by name;
 * well-formed and empty tables answer exactly as before.
 */
class ProfileSetFrozenTableEntryContractTest {

    private static Profile profile(String name) {
        return new Profile.Builder(name).option("BLOOM", "true").build();
    }

    @Test
    void nullTableIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new ProfileSet(null));
        assertTrue(e.getMessage().contains("ordered profile table"), e.getMessage());
    }

    @Test
    void nullNameIsRefused() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put(null, profile("A"));
        assertThrows(IllegalArgumentException.class, () -> new ProfileSet(ordered));
    }

    @Test
    void emptyNameIsRefused() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("", profile("A"));
        assertThrows(IllegalArgumentException.class, () -> new ProfileSet(ordered));
    }

    @Test
    void nullProfileIsRefusedByName() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("A", null);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new ProfileSet(ordered));
        assertTrue(e.getMessage().contains("A"), e.getMessage());
    }

    @Test
    void wellFormedAndEmptyTablesAnswerAsBefore() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("A", profile("A"));
        ordered.put("B", profile("B"));
        ProfileSet set = new ProfileSet(ordered);
        List<String> names = new ArrayList<>();
        set.forEach((name, profile) -> names.add(name));
        assertEquals(List.of("A", "B"), names);
        assertEquals(2, set.size());
        assertEquals(Set.of("BLOOM"), set.constrainedOptionNames());

        ProfileSet empty = new ProfileSet(new LinkedHashMap<>());
        assertEquals(0, empty.size());
        assertEquals(Set.of(), empty.constrainedOptionNames());
    }
}
