package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;

/**
 * The join options of a CTM mod {@code ctm} texture, read by production code
 * ({@link CtmAtlas#joinsOf}) in the forms CTM 1.0.2.31 reads; a form Facet would match
 * differently from the mod is refused, which leaves the texture to the mod.
 */
class CtmModOptionsContractTest {

    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    @Test
    void joinOptionsAreReadInTheModsForms() {
        var joins = CtmAtlas.joinsOf(json("""
                {"ignore_states": true, "connect_inside": true,
                 "connect_to": [{"block": "twilightforest:castle_door"},
                                {"block": "chisel:futura", "predicate": {"variation": ["2", "4"]}},
                                {"block": "stone", "predicate": {"variant": "granite"}}]}"""));
        assertEquals(new ModCtmTexture.Joins(true, true, List.of(
                new ModCtmTexture.ConnectTo("twilightforest:castle_door", Map.of()),
                new ModCtmTexture.ConnectTo("chisel:futura", Map.of("variation", Set.of("2", "4"))),
                new ModCtmTexture.ConnectTo("minecraft:stone", Map.of("variant", Set.of("granite"))))), joins);
        assertEquals(ModCtmTexture.Joins.DEFAULT, CtmAtlas.joinsOf(json("{}")));
        assertEquals(new ModCtmTexture.Joins(false, false, List.of()),
                CtmAtlas.joinsOf(json("{\"connect_inside\": false, \"ignore_states\": false}")));
        assertEquals(1, CtmAtlas.joinsOf(json("{\"connect_to\": {\"block\": \"chisel:futura\"}}")).connectTo().size());
    }

    @Test
    void joinFormsFacetCannotMatchAreRefused() {
        // Facet compares stored states; the mod would compare actual states.
        assertNull(CtmAtlas.joinsOf(json("{\"use_actual_state\": true}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"block\": \"a:b\", \"facing\": \"up\"}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"predicate\": {\"variation\": \"1\"}}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": [1]}]}")));
        // Chisel's futura screen joins variations up to 1 by comparison, which Facet does not match.
        assertNull(CtmAtlas.joinsOf(json(
                "{\"connect_to\": [{\"block\": \"chisel:futura\", \"predicate\": {\"variation\": 1, \"compare_func\": \"<=\"}}]}")));
        assertNull(CtmAtlas.joinsOf(json(
                "{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": {\"facing\": \"up\", \"half\": \"top\"}}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": {\"defer\": \"x\"}}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": [{\"variation\": \"1\"}]}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": []}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [\"a:b\"]}")));
    }
}
