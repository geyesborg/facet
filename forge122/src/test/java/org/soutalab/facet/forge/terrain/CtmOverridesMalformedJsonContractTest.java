package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Untrusted model and blockstate JSON on the {@code ctm_overrides} path must never throw out of
 * atlas registration: malformed shapes are skipped and left to the CTM mod, while a runtime
 * failure mid-registration still releases composed source pixels, the dedup registry and the
 * aggregate composed charge.
 */
class CtmOverridesMalformedJsonContractTest {
    @AfterEach
    void resetComposedRegistration() {
        CtmAtlas.releaseComposedSources();
    }

    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    @Test
    void malformedOverrideShapesProduceNoRefsAndNeverThrow() {
        var model = json("""
                {"elements": [
                  {"faces": {
                    "up": {"texture": {"nested": 1}, "tintindex": 0},
                    "down": {"texture": "#all", "tintindex": "0"},
                    "north": {"texture": "#all", "tintindex": null},
                    "south": {"texture": "#all", "tintindex": true},
                    "east": {"texture": "#all", "tintindex": 0.5},
                    "west": {"texture": null, "tintindex": -1},
                    "top": {"texture": 7, "tintindex": 0}
                  }},
                  "not-an-object",
                  {"faces": "not-an-object"},
                  {"faces": {"up": {"texture": "#all", "tintindex": 99999999999999999999}}}
                ],
                "ctm_overrides": {
                  "0": {"type": {"nested": true}, "textures": ["#sheet"]},
                  "1": {"type": "ctm", "textures": [null]},
                  "2": {"type": "ctm", "textures": [12]},
                  "3": {"type": "ctm", "textures": "not-an-array"},
                  "4": {"type": "ctm", "textures": ["#sheet", null]},
                  "5": {"type": "ctm", "textures": []},
                  "6": null,
                  "7": [],
                  "8": {"type": "ctm", "textures": ["#unused"]}
                }}
                """);
        assertDoesNotThrow(() -> CtmAtlas.overrideRefs(model));
        assertEquals(List.of(), CtmAtlas.overrideRefs(model));
    }

    @Test
    void malformedEntriesAreSkippedWithoutDroppingValidSiblings() {
        var model = json("""
                {"elements": [{"faces": {
                  "up": {"texture": "#all", "tintindex": 0},
                  "down": {"texture": {"bad": 1}, "tintindex": 0},
                  "north": {"texture": "#all", "tintindex": "0"}}}],
                 "ctm_overrides": {
                  "0": {"type": {"bad": 1}, "textures": ["#bad_sheet"]},
                  "00": {"type": "ctm", "textures": ["#sheet"]}}}
                """);
        assertEquals(List.of(new CtmAtlas.OverrideRef("#all", "#sheet", true)),
                CtmAtlas.overrideRefs(model));
    }

    @Test
    void malformedOverrideContainersProduceNoRefsAndNeverThrow() {
        for (String text : List.of(
                "{\"ctm_overrides\": [], \"elements\": []}",
                "{\"ctm_overrides\": {\"0\": {\"type\": \"ctm\", \"textures\": [\"#sheet\"]}}, "
                        + "\"elements\": {}}",
                "{\"elements\": [\"bad\", {\"faces\": []}, "
                        + "{\"faces\": {\"up\": \"bad\", \"down\": {\"texture\": \"#all\", "
                        + "\"tintindex\": {\"bad\": 1}}}}, "
                        + "{\"faces\": {\"up\": {\"texture\": [\"#all\"], \"tintindex\": 0}}}], "
                        + "\"ctm_overrides\": {\"0\": {\"type\": \"ctm\", \"textures\": [\"#sheet\"]}}}")) {
            var model = json(text);
            assertDoesNotThrow(() -> CtmAtlas.overrideRefs(model));
            assertEquals(List.of(), CtmAtlas.overrideRefs(model), text);
        }
    }

    @Test
    void malformedBlockstateShapesProduceNoUsesAndNeverThrow() {
        var state = json("""
                {"defaults": {"model": 7, "textures": ["not", "object"]},
                 "variants": {
                   "badModel": {"model": {"bad": true}, "textures": {"all": "minecraft:blocks/stone"}},
                   "numericModel": {"model": 7},
                   "badTextures": {"model": "chisel:cube_ctm", "textures": "not-an-object"},
                   "nullModel": {"model": null, "textures": {"all": "minecraft:blocks/stone"}},
                   "scalar": "not-an-object",
                   "array": [null, 7, "x"]
                 },
                 "multipart": "not-an-object"}
                """);
        var uses = new ArrayList<CtmAtlas.ModelUse>();
        assertDoesNotThrow(() -> CtmAtlas.modelUses(state, uses));
        assertEquals(List.of(), uses);
        assertDoesNotThrow(() -> CtmAtlas.modelUses(
                json("{\"variants\": 7, \"multipart\": []}"), uses));
        assertEquals(List.of(), uses);
    }

    @Test
    void malformedTextureValuesProduceNoPairsOrRefusals() {
        var textures = json("""
                {"base": null,
                 "sheet": {"bad": 1},
                 "num": 7,
                 "bool": true,
                 "self": "#self",
                 "badName": "NOT A RESOURCE"}
                """);
        assertNull(CtmAtlas.fillVariable(textures, "#base"));
        assertNull(CtmAtlas.fillVariable(textures, "#sheet"));
        assertNull(CtmAtlas.fillVariable(textures, "#num"));
        assertNull(CtmAtlas.fillVariable(textures, "#bool"));
        assertNull(CtmAtlas.fillVariable(textures, "#self"));
        assertNull(CtmAtlas.fillVariable(json("{\"key\": 7}"), "#key"));
        assertEquals("minecraft:blocks/stone",
                CtmAtlas.fillVariable(json("{\"base\": \"blocks/stone\"}"), "#base"));

        var model = new CtmAtlas.ModelOverrides(
                List.of(new CtmAtlas.OverrideRef("#base", "#sheet", true),
                        new CtmAtlas.OverrideRef("#self", "#base", false)),
                textures);
        var blockstate = json("""
                {"variants": {"v": {"model": "chisel:cube_ctm", "textures": {
                  "base": "minecraft:blocks/stone",
                  "sheet": 7,
                  "num": "minecraft:blocks/dirt",
                  "bool": null}}}}
                """);
        var uses = new ArrayList<CtmAtlas.ModelUse>();
        CtmAtlas.modelUses(blockstate, uses);
        var pairs = new HashMap<String, String[]>();
        var refused = new HashSet<String>();
        assertDoesNotThrow(() -> CtmAtlas.overridePairs(
                Map.of("chisel:block/cube_ctm", model), uses, pairs, refused));
        assertTrue(pairs.isEmpty());
        assertTrue(refused.isEmpty());
        assertDoesNotThrow(() -> CtmAtlas.overridePairs(
                Map.of("chisel:block/cube_ctm", model),
                List.of(new CtmAtlas.ModelUse("NOT A MODEL", new JsonObject())), pairs, refused));
        assertTrue(pairs.isEmpty());
        assertTrue(refused.isEmpty());
    }

    @Test
    void aRuntimeFailureMidRegistrationStillReleasesComposedSources() {
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        var tile = TileRef.sprite("assets/facet/ctm_generated/fail/0.png");
        int[] pixels = {0xFF112233, 0xFF112233, 0xFF112233, 0xFF112233};
        assertThrows(IllegalStateException.class, () -> CtmAtlas.runRegistration(() -> {
            var scope = new CtmAtlas.ComposedScope(registered::add, "fail");
            scope.register(tile, 2, List.of(pixels), null);
            scope.commit();
            assertTrue(registered.get(0).holdsSourcePixels(), "registration has not ended yet");
            assertEquals(16, CtmAtlas.composedBytesReserved());
            throw new IllegalStateException("mid-registration failure");
        }));
        assertEquals(1, registered.size());
        assertFalse(registered.get(0).holdsSourcePixels(), "source pixels released on failure");
        assertEquals(0, CtmAtlas.composedBytesReserved(), "aggregate charge released on failure");
        assertEquals(0, CtmAtlas.dedupedTileFrames());

        var after = new ArrayList<CtmAtlas.CompactSprite>();
        CtmAtlas.runRegistration(() -> {
            var scope = new CtmAtlas.ComposedScope(after::add, "after");
            assertSame(tile, scope.register(tile, 2, List.of(pixels.clone()), null));
            scope.commit();
        });
        assertEquals(1, after.size(), "dedup registry was cleared by the failed registration");
        assertFalse(after.get(0).holdsSourcePixels(), "successful registration also releases sources");
    }
}
