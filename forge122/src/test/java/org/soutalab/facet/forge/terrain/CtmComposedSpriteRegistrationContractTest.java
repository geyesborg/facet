package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Issue #6527: a composed CTM tile is registered by its {@link CtmAtlas.ComposedScope} as a
 * {@link CtmAtlas.CompactSprite}; the pack pass must not later wrap the synthetic generated or
 * ctm_mod path in a {@link CtmAtlas.PackSprite}, whose loader would fail on the nonexistent
 * pack file and overwrite the composed sprite. Real pack-file tiles keep their PackSprite.
 */
class CtmComposedSpriteRegistrationContractTest {
    private static final int SIZE = 4;
    private static final int MIP_LEVELS = 0;

    /** An atlas stand-in keyed by icon name, recording every registration event. */
    private static final class RecordingAtlas {
        final Map<String, TextureAtlasSprite> entries = new LinkedHashMap<>();
        final List<TextureAtlasSprite> events = new ArrayList<>();

        void setTextureEntry(TextureAtlasSprite sprite) {
            entries.put(sprite.getIconName(), sprite);
            events.add(sprite);
        }

        List<TextureAtlasSprite> eventsFor(String iconName) {
            return events.stream().filter(sprite -> sprite.getIconName().equals(iconName)).toList();
        }
    }

    @BeforeEach
    @AfterEach
    void resetComposedRegistration() {
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    private static int[] solid(int colour) {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, colour);
        return pixels;
    }

    private static String iconName(String namespace, String path) {
        return CtmAtlas.spriteName(new ResourceLocation(namespace, path));
    }

    @Test
    void aComposedCompactTileIsRegisteredOnceAndNeverReplacedByAPackSprite() {
        var atlas = new RecordingAtlas();
        var generated = TileRef.sprite("assets/facet/ctm_generated/compact/7.png");
        var scope = new CtmAtlas.ComposedScope(atlas::setTextureEntry, "compact");
        scope.register(generated, SIZE, List.of(solid(0xFF112233)), null);
        scope.commit();

        String generatedIcon = iconName("facet", "ctm_generated/compact/7.png");
        TextureAtlasSprite composed = atlas.entries.get(generatedIcon);
        assertInstanceOf(CtmAtlas.CompactSprite.class, composed);

        // A ctm_compact rule's tiles mix its real source files and the generated tiles.
        var realStone = TileRef.sprite("assets/minecraft/textures/blocks/stone.png");
        var realDirt = TileRef.sprite("assets/minecraft/textures/blocks/dirt.png");
        var ruleTiles = List.of(realStone, generated, realDirt, realStone, TileRef.SKIP_REF);
        CtmAtlas.registerRulePackSprites(atlas::setTextureEntry, ruleTiles, new HashSet<>(), MIP_LEVELS);

        assertEquals(1, atlas.eventsFor(generatedIcon).size(),
                "the synthetic composed tile is registered once, by its ComposedScope");
        assertSame(composed, atlas.entries.get(generatedIcon),
                "the pack pass did not replace the CompactSprite");
        assertInstanceOf(CtmAtlas.CompactSprite.class, atlas.entries.get(generatedIcon));

        String stoneIcon = iconName("minecraft", "textures/blocks/stone.png");
        String dirtIcon = iconName("minecraft", "textures/blocks/dirt.png");
        assertEquals(1, atlas.eventsFor(stoneIcon).size(),
                "a repeated real pack tile is registered once");
        assertInstanceOf(CtmAtlas.PackSprite.class, atlas.entries.get(stoneIcon));
        assertEquals(1, atlas.eventsFor(dirtIcon).size());
        assertInstanceOf(CtmAtlas.PackSprite.class, atlas.entries.get(dirtIcon));
    }

    @Test
    void aComposedModRuleKeepsItsGeneratedAndCellSpritesAsCompactSprites() {
        var atlas = new RecordingAtlas();
        var generated = TileRef.sprite("assets/facet/ctm_generated/mod0/12.png");
        var cell = TileRef.sprite("assets/facet/ctm_mod/mod0/source0.png");
        var scope = new CtmAtlas.ComposedScope(atlas::setTextureEntry, "chisel:blocks/joined");
        scope.register(generated, SIZE, List.of(solid(0xFF223344)), null);
        scope.register(cell, SIZE, List.of(solid(0xFF334455)), null);
        scope.commit();

        String generatedIcon = iconName("facet", "ctm_generated/mod0/12.png");
        String cellIcon = iconName("facet", "ctm_mod/mod0/source0.png");
        TextureAtlasSprite composed = atlas.entries.get(generatedIcon);
        TextureAtlasSprite composedCell = atlas.entries.get(cellIcon);

        var realBase = TileRef.sprite("assets/chisel/textures/blocks/factory/dots.png");
        CtmAtlas.registerComposedPackSprites(atlas::setTextureEntry,
                List.of(realBase, generated, cell), MIP_LEVELS);

        assertEquals(1, atlas.eventsFor(generatedIcon).size(),
                "the generated sprite is not wrapped after commit");
        assertEquals(1, atlas.eventsFor(cellIcon).size(),
                "the ctm_mod cell sprite is not wrapped after commit");
        assertSame(composed, atlas.entries.get(generatedIcon));
        assertSame(composedCell, atlas.entries.get(cellIcon));
        assertInstanceOf(CtmAtlas.CompactSprite.class, atlas.entries.get(generatedIcon));
        assertInstanceOf(CtmAtlas.CompactSprite.class, atlas.entries.get(cellIcon));

        String baseIcon = iconName("chisel", "textures/blocks/factory/dots.png");
        assertEquals(1, atlas.eventsFor(baseIcon).size());
        assertInstanceOf(CtmAtlas.PackSprite.class, atlas.entries.get(baseIcon));
    }
}
