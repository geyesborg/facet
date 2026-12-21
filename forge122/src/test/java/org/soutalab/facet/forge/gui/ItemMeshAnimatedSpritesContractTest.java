package org.soutalab.facet.forge.gui;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.impl.extensions.SpriteExtension;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Device-free contract tests for issue #3313: an item mesh cache plan remembers
 * its model's distinct animated sprites at build time and marks them active on
 * every replay, because replay never reaches {@code renderQuads} — the only
 * per-draw path that marks a sprite for the visible-only animation gate.
 * Static models collect nothing and mark nothing.
 */
class ItemMeshAnimatedSpritesContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static final class FakeSprite extends TextureAtlasSprite implements SpriteExtension {
        private final boolean animated;
        int activeMarks;

        FakeSprite(String name, boolean animated) {
            super(name);
            this.animated = animated;
        }

        @Override
        public boolean hasAnimationMetadata() {
            return this.animated;
        }

        @Override
        public void celeritas$markActive() {
            this.activeMarks++;
        }

        @Override
        public boolean celeritas$shouldUpdate() {
            return this.activeMarks > 0;
        }
    }

    private static final class StubModel implements IBakedModel {
        private final Map<EnumFacing, List<BakedQuad>> byFace = new EnumMap<>(EnumFacing.class);
        private List<BakedQuad> nullFace = Collections.emptyList();

        StubModel face(EnumFacing face, List<BakedQuad> quads) {
            this.byFace.put(face, quads);
            return this;
        }

        StubModel nullFace(List<BakedQuad> quads) {
            this.nullFace = quads;
            return this;
        }

        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            if (side == null) {
                return this.nullFace;
            }
            List<BakedQuad> quads = this.byFace.get(side);
            return quads == null ? Collections.emptyList() : quads;
        }

        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return null; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private static BakedQuad quad(TextureAtlasSprite sprite) {
        return new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.ITEM);
    }

    @Test
    void animatedSpritesAreCollectedDistinctlyAndMarkedOnEveryReplay() {
        FakeSprite magma = new FakeSprite("minecraft:blocks/magma", true);
        FakeSprite seaLantern = new FakeSprite("minecraft:blocks/sea_lantern", true);
        FakeSprite stone = new FakeSprite("minecraft:blocks/stone", false);
        IBakedModel model = new StubModel()
                .face(EnumFacing.UP, List.of(quad(magma), quad(stone)))
                .face(EnumFacing.DOWN, List.of(quad(magma)))
                .nullFace(List.of(quad(seaLantern), quad(magma)));

        TextureAtlasSprite[] collected = ItemMeshAnimatedSprites.collect(model);

        assertEquals(2, collected.length, "distinct animated sprites only, static excluded");
        assertSame(magma, collected[0]);
        assertSame(seaLantern, collected[1]);
        assertEquals(0, magma.activeMarks, "collecting must not mark; marking is the replay's job");

        // Two replay hits: each marks every collected sprite exactly once.
        ItemMeshAnimatedSprites.markActive(collected);
        ItemMeshAnimatedSprites.markActive(collected);
        assertEquals(2, magma.activeMarks);
        assertEquals(2, seaLantern.activeMarks);
        assertEquals(0, stone.activeMarks);
    }

    @Test
    void staticModelCollectsAndMarksNothing() {
        FakeSprite stone = new FakeSprite("minecraft:blocks/stone", false);
        IBakedModel model = new StubModel()
                .face(EnumFacing.UP, List.of(quad(stone)))
                .nullFace(List.of(quad(stone)));

        TextureAtlasSprite[] collected = ItemMeshAnimatedSprites.collect(model);

        assertEquals(0, collected.length);
        ItemMeshAnimatedSprites.markActive(collected);
        assertEquals(0, stone.activeMarks);
    }

    @Test
    void nullAndThrowingQuadsAreSkippedWithoutLosingAnimatedSprites() {
        FakeSprite magma = new FakeSprite("minecraft:blocks/magma", true);
        BakedQuad throwing = new BakedQuad(new int[28], -1, EnumFacing.UP, magma, true,
                DefaultVertexFormats.ITEM) {
            @Override
            public TextureAtlasSprite getSprite() {
                throw new IllegalStateException("broken mod quad");
            }
        };
        IBakedModel model = new StubModel()
                .nullFace(java.util.Arrays.asList(null, throwing, quad(null), quad(magma)));

        TextureAtlasSprite[] collected = ItemMeshAnimatedSprites.collect(model);

        assertEquals(1, collected.length);
        assertSame(magma, collected[0]);
    }
}
