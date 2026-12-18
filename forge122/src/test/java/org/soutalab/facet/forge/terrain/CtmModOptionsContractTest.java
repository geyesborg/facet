package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;

/**
 * The phase-2 options of a CTM mod texture, read and applied by production code: the join options
 * of a {@code ctm} texture ({@link CtmAtlas#joinsOf}) in the forms CTM 1.0.2.31 reads, the forms of
 * {@code light} it accepts ({@link CtmAtlas#lightValue}), and the light the mod bakes into a glowing
 * texture's quads ({@link CtmAtlas#withLight}), which Facet's quad reader must see as the mod's own
 * ({@link ForgeBlockFaceData#bakedLight}).
 */
class CtmModOptionsContractTest {

    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    @Test
    void joinOptionsAreReadInTheModsForms() {
        var joins = CtmAtlas.joinsOf(json("""
                {"ignore_states": true, "connect_inside": true, "light": 15,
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
    void sctmAlwaysJoinsThroughACoveredFace() {
        assertEquals(new ModCtmTexture.Joins(false, true, List.of()),
                CtmAtlas.joinsOf(ModCtmTexture.Type.SIMPLE, json("{}")));
        assertEquals(new ModCtmTexture.Joins(true, true, List.of()),
                CtmAtlas.joinsOf(ModCtmTexture.Type.SIMPLE, json("{\"ignore_states\": true, \"connect_inside\": false}")));
        assertEquals(ModCtmTexture.Joins.DEFAULT, CtmAtlas.joinsOf(ModCtmTexture.Type.HORIZONTAL, json("{}")));
        assertNull(CtmAtlas.joinsOf(ModCtmTexture.Type.SIMPLE, json("{\"use_actual_state\": true}")));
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
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": []}]}")));
        assertNull(CtmAtlas.joinsOf(json(
                "{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": [{\"axis\": \"x\", \"down\": false}]}]}")));
        assertNull(CtmAtlas.joinsOf(json(
                "{\"connect_to\": [{\"block\": \"a:b\", \"predicate\": [{\"variation\": 1, \"compare_func\": \"<=\"}]}]}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": []}")));
        assertNull(CtmAtlas.joinsOf(json("{\"connect_to\": [\"a:b\"]}")));
    }

    @Test
    void lightTakesANumberOrBlockAndSkyNumbers() {
        assertTrue(CtmAtlas.lightValue(json("{\"l\": 15}").get("l")));
        assertTrue(CtmAtlas.lightValue(json("{\"l\": {\"block\": 7, \"sky\": 3}}").get("l")));
        assertTrue(CtmAtlas.lightValue(json("{\"l\": {\"block\": 7}}").get("l")));
        assertFalse(CtmAtlas.lightValue(json("{\"l\": \"bright\"}").get("l")));
        assertFalse(CtmAtlas.lightValue(json("{\"l\": {\"glow\": 7}}").get("l")));
        assertFalse(CtmAtlas.lightValue(json("{\"l\": [15]}").get("l")));
    }

    private static final TextureAtlasSprite SPRITE = new TextureAtlasSprite("twilightforest:blocks/castleblock_magic_0") {
    };

    /** A quad in {@link DefaultVertexFormats#ITEM}: position, colour, texture, normal, padding. */
    private static BakedQuad itemQuad() {
        int[] data = new int[28];
        for (int i = 0; i < data.length; i++) {
            data[i] = 1000 + i;
        }
        return new BakedQuad(data, 2, EnumFacing.NORTH, SPRITE, false, DefaultVertexFormats.ITEM);
    }

    @Test
    void aLitQuadCarriesTheLightTheModBakes() {
        for (int level = 0; level <= 15; level++) {
            int light = BlockFaceData.packBakedLight(level, 15 - level);
            BakedQuad lit = CtmAtlas.withLight(itemQuad(), light);
            assertEquals(light, ForgeBlockFaceData.bakedLight(lit), "level " + level);
        }
    }

    @Test
    void aLitQuadKeepsEverythingElse() {
        BakedQuad quad = itemQuad();
        BakedQuad lit = CtmAtlas.withLight(quad, BlockFaceData.packBakedLight(15, 15));
        assertEquals(8, lit.getFormat().getIntegerSize());
        for (int corner = 0; corner < 4; corner++) {
            int[] before = java.util.Arrays.copyOfRange(quad.getVertexData(), corner * 7, corner * 7 + 7);
            int[] after = java.util.Arrays.copyOfRange(lit.getVertexData(), corner * 8, corner * 8 + 7);
            assertArrayEquals(before, after, "corner " + corner);
        }
        assertEquals(quad.getTintIndex(), lit.getTintIndex());
        assertEquals(quad.getFace(), lit.getFace());
        assertSame(quad.getSprite(), lit.getSprite());
        assertEquals(quad.shouldApplyDiffuseLighting(), lit.shouldApplyDiffuseLighting());
        // A format that already has the lightmap element keeps its size and has the light written in.
        BakedQuad block = new BakedQuad(new int[28], -1, EnumFacing.UP, SPRITE, true, DefaultVertexFormats.BLOCK);
        BakedQuad litBlock = CtmAtlas.withLight(block, BlockFaceData.packBakedLight(9, 0));
        assertSame(DefaultVertexFormats.BLOCK, litBlock.getFormat());
        assertEquals(BlockFaceData.packBakedLight(9, 0), ForgeBlockFaceData.bakedLight(litBlock));
    }

    @Test
    void aPredicateListMustAllHold() {
        // Twilight Forest's twisted stone caps (CTM's BlockstatePredicateParser joins the list with AND).
        var joins = CtmAtlas.joinsOf(json("""
                {"connect_inside": true, "connect_to": [{"block": "twilightforest:stone_twist_thin",
                    "predicate": [{"axis": "x"}, {"down": false}]}]}
                """));
        assertEquals(List.of(new ModCtmTexture.ConnectTo("twilightforest:stone_twist_thin",
                Map.of("axis", Set.of("x"), "down", Set.of("false")))), joins.connectTo());
        var twice = CtmAtlas.joinsOf(json("""
                {"connect_to": [{"block": "a:b", "predicate": [{"variation": ["1", "2"]}, {"variation": ["2", "3"]}]}]}
                """));
        assertEquals(Map.of("variation", Set.of("2")), twice.connectTo().get(0).properties());
    }
}
