package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockPartFace;
import org.junit.jupiter.api.Test;

/**
 * How Facet reads a CTM model's {@code ctm_overrides} before the atlas stitches: an override
 * keyed by tint index joins the sprites of the model's faces with that tint, and its sheet may
 * be a texture variable the blockstate fills in. Runs the production {@link CtmAtlas} readers
 * on the faces of Chisel's {@code cube_ctm} model, retextured as a blockstate variant does.
 * ({@code ModelBlock} itself needs LWJGL to load, so the model's texture lookup is given as a map,
 * resolving the way {@code ModelBlock.resolveTextureName} does: a missing variable is
 * {@code missingno}.)
 */
class CtmModelOverrideContractTest {
    private static final Map<String, String> TEXTURES = Map.of(
            "all", "chisel:blocks/andesite/tiles-large",
            "connected_tex", "chisel:blocks/andesite/tiles-large-ctm",
            "particle", "#all");
    private static final Function<String, String> RESOLVE = name -> {
        String value = TEXTURES.getOrDefault(name, "missingno");
        return value.startsWith("#") ? TEXTURES.getOrDefault(value.substring(1), "missingno") : value;
    };

    private static BlockPartFace face(String texture, int tint) {
        return new BlockPartFace(null, tint, texture, new BlockFaceUV(new float[] {0, 0, 16, 16}, 0));
    }

    /** cube_ctm's faces, with one face on another tint and one on an unfilled variable. */
    private static final List<BlockPartFace> FACES = List.of(
            face("#all", 0), face("#all", 0), face("#all", 0), face("#side", 0), face("#all", 1), face("#all", -1));

    @Test
    void anOverrideJoinsTheSpritesOfItsTint() {
        assertEquals(Set.of("chisel:blocks/andesite/tiles-large"), CtmAtlas.tintTextures(FACES, RESOLVE, 0));
        assertEquals(Set.of("chisel:blocks/andesite/tiles-large"), CtmAtlas.tintTextures(FACES, RESOLVE, 1));
        assertEquals(Set.of(), CtmAtlas.tintTextures(FACES, RESOLVE, 2));
    }

    @Test
    void theSheetMayBeAVariableTheBlockstateFills() {
        assertEquals("chisel:blocks/andesite/tiles-large-ctm", CtmAtlas.textureName(RESOLVE, "#connected_tex"));
        assertEquals("minecraft:blocks/stone", CtmAtlas.textureName(RESOLVE, "blocks/stone"));
        // An unfilled variable names nothing, so no pair is composed for it.
        assertNull(CtmAtlas.textureName(RESOLVE, "#side"));
    }

    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    /** Chisel's cube_ctm file, an andesite-like blockstate, and a model whose override has extra options. */
    @Test
    void theFilesGiveEveryVariantsPairWithoutLoadedModels() {
        var cubeCtm = json("""
                {"elements": [{"faces": {
                    "up": {"texture": "#all", "tintindex": 0},
                    "down": {"texture": "#all", "tintindex": 0},
                    "north": {"texture": "#side"}}}],
                 "ctm_overrides": {"0": {"type": "ctm", "textures": ["#connected_tex"]}}}""");
        var glowing = json("""
                {"elements": [{"faces": {"up": {"texture": "#all", "tintindex": 1}}}],
                 "ctm_overrides": {"1": {"type": "ctm", "textures": ["#connected_tex"], "extra": {"light": 15}}}}""");
        var andesite = json("""
                {"forge_marker": 1, "defaults": {"model": "cube_all"}, "variants": {
                  "circularct": [{"model": "chisel:cube_ctm", "textures": {
                      "all": "chisel:blocks/andesite/circularct",
                      "connected_tex": "chisel:blocks/andesite/circularct-ctm"}}],
                  "lamp": [{"model": "chisel:glowing", "textures": {
                      "all": "chisel:blocks/andesite/lamp", "connected_tex": "chisel:blocks/andesite/lamp-ctm"}}],
                  "array": [{"textures": {"all": "chisel:blocks/andesite/array"}}]}}""");
        assertEquals(List.of(new CtmAtlas.OverrideRef("#all", "#connected_tex", true),
                new CtmAtlas.OverrideRef("#all", "#connected_tex", true)), CtmAtlas.overrideRefs(cubeCtm));
        assertEquals(List.of(new CtmAtlas.OverrideRef("#all", "#connected_tex", false)),
                CtmAtlas.overrideRefs(glowing));
        var overrides = Map.of(
                "chisel:block/cube_ctm", new CtmAtlas.ModelOverrides(CtmAtlas.overrideRefs(cubeCtm), new JsonObject()),
                "chisel:block/glowing", new CtmAtlas.ModelOverrides(CtmAtlas.overrideRefs(glowing), new JsonObject()));
        var uses = new ArrayList<CtmAtlas.ModelUse>();
        CtmAtlas.modelUses(andesite, uses);
        var pairs = new HashMap<String, String[]>();
        var refused = new HashSet<String>();
        CtmAtlas.overridePairs(overrides, uses, pairs, refused);
        pairs.keySet().removeAll(refused);
        // Each variant fills only the model it uses: the lamp's options keep its own pair with the
        // mod but do not touch the plain joined variant, and the plain cube_all variant has none.
        assertEquals(Set.of("chisel:blocks/andesite/circularct|chisel:blocks/andesite/circularct-ctm"),
                pairs.keySet());
        assertEquals(Set.of("chisel:blocks/andesite/lamp|chisel:blocks/andesite/lamp-ctm"), refused);
        assertEquals("chisel:block/cube_ctm", CtmAtlas.blockModelName("chisel:cube_ctm"));
        assertEquals("chisel:block/cube_ctm", CtmAtlas.blockModelName("chisel:block/cube_ctm"));
    }

    /** Only the plain decimal spelling of a tint joins its faces; lookalike keys are skipped. */
    @Test
    void lookalikeTintKeysDoNotJoinARealTint() {
        var model = json("""
                {"elements": [{"faces": {
                    "up": {"texture": "#all", "tintindex": 0},
                    "down": {"texture": "#side", "tintindex": -1}}}],
                 "ctm_overrides": {
                    "+0": {"type": "ctm", "textures": ["#plus"]},
                    "-0": {"type": "ctm", "textures": ["#signed_zero"]},
                    "\u0660": {"type": "ctm", "textures": ["#arabic_indic"]},
                    "\uff10": {"type": "ctm", "textures": ["#fullwidth"]},
                    " 0": {"type": "ctm", "textures": ["#padded"]},
                    "00": {"type": "ctm", "textures": ["#leading_zero"]},
                    "-1": {"type": "ctm", "textures": ["#untinted"]}}}""");
        assertEquals(List.of(new CtmAtlas.OverrideRef("#all", "#leading_zero", true),
                new CtmAtlas.OverrideRef("#side", "#untinted", true)), CtmAtlas.overrideRefs(model));
    }
}
