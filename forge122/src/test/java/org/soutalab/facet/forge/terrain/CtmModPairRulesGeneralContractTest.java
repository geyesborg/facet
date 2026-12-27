package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.ScannedCtmRule;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Joined {@code ctm_overrides} pair rules live in {@code modPairRules}, not the texture-driven
 * {@code stitchedRules}/{@code modRules} tables, but their composed tiles are drawn by the same
 * terrain pass. A pair-only pack must therefore reach {@link CtmAtlas#rulesRequiringGeneral}
 * (and an unrepresentable tile must force the general path) while an axis-addressable pair
 * keeps the axis route.
 */
class CtmModPairRulesGeneralContractTest {
    private static final String BASE = "chisel:blocks/andesite/tiles-large";
    private static final String SHEET = "chisel:blocks/andesite/tiles-large-ctm";
    private static final String PAIR = BASE + "|" + SHEET;
    private static final String TILE_PATH = "assets/facet/ctm_mod/pair0/composed0.png";
    private static final String TILE_SPRITE = CtmAtlas.spriteName(
            new ResourceLocation("facet", "ctm_mod/pair0/composed0.png"));
    private static final int ATLAS_SIZE = 1024;

    @AfterEach
    void clearRules() throws ReflectiveOperationException {
        setRules(List.of(), Map.of(), Map.of());
    }

    private static void setRules(List<ScannedCtmRule> stitched, Map<String, ScannedCtmRule> mods,
                                 Map<String, ScannedCtmRule> pairs) throws ReflectiveOperationException {
        setStatic("stitchedRules", stitched);
        setStatic("modRules", mods);
        setStatic("modPairRules", pairs);
    }

    private static void setStatic(String name, Object value) throws ReflectiveOperationException {
        var field = CtmAtlas.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    /** The rule the atlas builds for a joined override pair: the base sprite is its match tile. */
    private static ScannedCtmRule pairRule() {
        var texture = new ModCtmTexture(ModCtmTexture.Type.CTM, BASE, 1, 1,
                List.of(TileRef.sprite(TILE_PATH)));
        return texture.rule(List.of(TileRef.sprite(TILE_PATH)));
    }

    private static TextureAtlasSprite sprite(String name, int iconWidth, int iconHeight, int originX, int originY) {
        // Shadow-free copies: TextureAtlasSprite's own fields include names like iconWidth/height
        // and originX/Y, so a bare reference inside the anonymous subclass would read those
        // superclass fields (0) instead of the captured values.
        final int capturedW = iconWidth;
        final int capturedH = iconHeight;
        final int capturedX = originX;
        final int capturedY = originY;
        return new TextureAtlasSprite(name) {
            @Override
            public int getIconWidth() {
                return capturedW;
            }

            @Override
            public int getIconHeight() {
                return capturedH;
            }

            @Override
            public int getOriginX() {
                return capturedX;
            }

            @Override
            public int getOriginY() {
                return capturedY;
            }

            @Override
            public float getMinU() {
                return capturedX / (float) ATLAS_SIZE;
            }

            @Override
            public float getMaxU() {
                return (capturedX + capturedW) / (float) ATLAS_SIZE;
            }

            @Override
            public float getMinV() {
                return capturedY / (float) ATLAS_SIZE;
            }

            @Override
            public float getMaxV() {
                return (capturedY + capturedH) / (float) ATLAS_SIZE;
            }
        };
    }

    /** A block atlas with the pair's composed tile registered and every other name missing. */
    private static final class FakeAtlas extends TextureMap {
        private final TextureAtlasSprite missing = sprite("missingno", 16, 16, 0, 0);
        private final Map<String, TextureAtlasSprite> sprites = new HashMap<>();

        FakeAtlas(TextureAtlasSprite tile) {
            super("textures");
            sprites.put(TILE_SPRITE, tile);
        }

        @Override
        public TextureAtlasSprite getAtlasSprite(String name) {
            return sprites.getOrDefault(name, missing);
        }

        @Override
        public TextureAtlasSprite getMissingSprite() {
            return missing;
        }
    }

    private static AtlasSpriteIndex index() {
        var sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(ATLAS_SIZE, ATLAS_SIZE);
        return sprites;
    }

    @Test
    void aPairWhoseComposedTileIsLargerThanAnAxisCellRequiresGeneral() throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.rulesRequiringGeneral(index(), () -> new FakeAtlas(sprite(TILE_SPRITE, 32, 32, 0, 0)));
        assertEquals(1, rules.size());
        assertSame(rule, rules.get(0));
        assertTrue(CtmAtlas.requiresGeneral(rules, "chisel:andesite", BASE, 2));
        assertFalse(CtmAtlas.requiresGeneral(rules, "chisel:andesite", "chisel:blocks/other", 2));
    }

    @Test
    void aPairWhoseComposedTileOriginCellIsOutOfGridRequiresGeneral() throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.rulesRequiringGeneral(index(), () -> new FakeAtlas(sprite(TILE_SPRITE, 16, 16, -16, 0)));
        assertEquals(1, rules.size());
        assertSame(rule, rules.get(0));
        assertTrue(CtmAtlas.requiresGeneral(rules, "chisel:andesite", BASE, 2));
    }

    @Test
    void anAxisAddressablePairStaysOnTheAxisPath() throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.rulesRequiringGeneral(index(), () -> new FakeAtlas(sprite(TILE_SPRITE, 16, 16, 16, 32)));
        assertTrue(rules.isEmpty());
        assertFalse(CtmAtlas.requiresGeneral(rules, "chisel:andesite", BASE, 2));
    }

    @Test
    void emptyRuleTablesSkipTheAtlasLookup() throws ReflectiveOperationException {
        setRules(List.of(), Map.of(), Map.of());
        var rules = CtmAtlas.rulesRequiringGeneral(index(), () -> {
            throw new AssertionError("atlas should not be looked up with no rules");
        });
        assertTrue(rules.isEmpty());
    }
}
