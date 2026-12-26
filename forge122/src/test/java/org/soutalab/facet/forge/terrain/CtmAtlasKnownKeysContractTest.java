package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

// Perf seat 307: the three known-key checks in CtmAtlas (a "ctm" section, a
// connect_to entry, a ctm_overrides entry) each streamed the object's keys
// and rebuilt the known-key Set.of(...) inside the lambda, once per key.
// They now share one plain loop over hoisted key sets. These rows pin the
// ruling the streams made: every known key passes, one unknown key fails
// wherever it sits, matching is exact-case, and an empty object qualifies
// (allMatch/anyMatch on no keys), so the callers' other guards still decide.
class CtmAtlasKnownKeysContractTest {
    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    @Test
    void theKnownKeySetsKeepTheirMembers() {
        assertEquals(Set.of("ctm_version", "type", "textures", "layer", "extra"),
                CtmAtlas.CTM_SECTION_KEYS);
        assertEquals(Set.of("block", "predicate"), CtmAtlas.CONNECT_TO_KEYS);
        assertEquals(Set.of("ctm_version", "type", "textures"), CtmAtlas.OVERRIDE_KEYS);
    }

    @Test
    void aCtmSectionOfOnlyKnownKeysPasses() {
        assertTrue(CtmAtlas.onlyKnownKeys(
                json("{\"ctm_version\":1,\"type\":\"ctm\",\"textures\":[],\"layer\":\"SOLID\","
                        + "\"extra\":{}}"),
                CtmAtlas.CTM_SECTION_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(json("{\"type\":\"plain\"}"),
                CtmAtlas.CTM_SECTION_KEYS));
    }

    @Test
    void oneUnknownCtmKeyFailsWhereverItSits() {
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"bogus\":1,\"type\":\"ctm\"}"),
                CtmAtlas.CTM_SECTION_KEYS));
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"type\":\"ctm\",\"bogus\":1}"),
                CtmAtlas.CTM_SECTION_KEYS));
        // A key known to another check is still unknown here.
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"type\":\"ctm\",\"predicate\":{}}"),
                CtmAtlas.CTM_SECTION_KEYS));
    }

    @Test
    void connectToAndOverrideKeysKeepTheirRulings() {
        assertTrue(CtmAtlas.onlyKnownKeys(json("{\"block\":\"minecraft:stone\"}"),
                CtmAtlas.CONNECT_TO_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(
                json("{\"block\":\"minecraft:stone\",\"predicate\":{}}"),
                CtmAtlas.CONNECT_TO_KEYS));
        assertFalse(CtmAtlas.onlyKnownKeys(
                json("{\"block\":\"minecraft:stone\",\"extra\":{}}"),
                CtmAtlas.CONNECT_TO_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(
                json("{\"ctm_version\":1,\"type\":\"ctm\",\"textures\":[\"a\"]}"),
                CtmAtlas.OVERRIDE_KEYS));
        // "layer" is a section key, not a plain-override key.
        assertFalse(CtmAtlas.onlyKnownKeys(
                json("{\"type\":\"ctm\",\"textures\":[\"a\"],\"layer\":\"SOLID\"}"),
                CtmAtlas.OVERRIDE_KEYS));
    }

    @Test
    void matchingIsExactCaseAndEmptyQualifies() {
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"Type\":\"ctm\"}"),
                CtmAtlas.CTM_SECTION_KEYS));
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"BLOCK\":\"minecraft:stone\"}"),
                CtmAtlas.CONNECT_TO_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(json("{}"), CtmAtlas.CTM_SECTION_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(json("{}"), CtmAtlas.CONNECT_TO_KEYS));
        assertTrue(CtmAtlas.onlyKnownKeys(json("{}"), CtmAtlas.OVERRIDE_KEYS));
    }
}
