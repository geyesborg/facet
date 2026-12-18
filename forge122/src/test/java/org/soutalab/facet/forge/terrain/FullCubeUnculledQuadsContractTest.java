package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A full cube's unculled quads are geometry, not decoration. Twilight Forest's castle
 * door is an opaque cube whose model puts the teal door cube in the unculled list (its
 * faces carry no cullface) and only the glowing rune overlay in the facing lists; the
 * full-cube row fetched facings alone, so once Facet drew the rune texture itself the
 * door drew as a yellow outline over nothing. The row now records the unculled list in
 * the general pool under the same dedup as the escaping faces.
 */
class FullCubeUnculledQuadsContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static TextureAtlasSprite sprite(String name, int x, int y) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, x, y, false);
        return sprite;
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, EnumFacing face) {
        float[][] positions = {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};
        float[][] corners = {
                {sprite.getMinU(), sprite.getMinV()},
                {sprite.getMinU(), sprite.getMaxV()},
                {sprite.getMaxU(), sprite.getMaxV()},
                {sprite.getMaxU(), sprite.getMinV()}};
        int[] data = new int[28];
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(positions[c][0]);
            data[base + 1] = Float.floatToRawIntBits(positions[c][1]);
            data[base + 2] = Float.floatToRawIntBits(positions[c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(corners[c][0]);
            data[base + 5] = Float.floatToRawIntBits(corners[c][1]);
            data[base + 6] = 127 << 8;
        }
        return new BakedQuad(data, -1, face, sprite, true, DefaultVertexFormats.ITEM);
    }

    /** Castle-door shape: the door quad unculled, the rune quad on its facing. */
    private static IBakedModel model(List<BakedQuad> unculled, List<BakedQuad> up) {
        return new IBakedModel() {
            @Override
            public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
                if (side == null) {
                    return unculled;
                }
                return side == EnumFacing.UP ? up : List.of();
            }

            @Override
            public boolean isAmbientOcclusion() {
                return true;
            }

            @Override
            public boolean isGui3d() {
                return false;
            }

            @Override
            public boolean isBuiltInRenderer() {
                return false;
            }

            @Override
            public TextureAtlasSprite getParticleTexture() {
                return null;
            }

            @Override
            public ItemOverrideList getOverrides() {
                return ItemOverrideList.NONE;
            }
        };
    }

    @Test
    void unculledDoorQuadIsRecordedOnceAndAxisCopiesAreNotDoubled() {
        TextureAtlasSprite door = sprite("twilightforest:blocks/castle_door", 0, 0);
        TextureAtlasSprite rune = sprite("twilightforest:blocks/castle_door_rune_corners", 16, 0);
        BakedQuad doorQuad = quad(door, EnumFacing.UP);
        BakedQuad runeQuad = quad(rune, EnumFacing.UP);
        // A re-baked copy of the rune, as a side-ignoring model answers it unculled too.
        BakedQuad runeCopy = quad(rune, EnumFacing.UP);

        var sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(1024, 1024);
        var positions = new FloatArrayList();
        var meta = new IntArrayList();
        var uvs = new IntArrayList();
        var atlasUvs = new FloatArrayList();
        var needsCorrection = new IntArrayList();
        var cullFaces = new ByteArrayList();
        var layerFaces = new ByteArrayList();

        var dedup = new ForgeBlockFaceData.QuadDedup();
        // The facing loop already put the rune on the axis board / in the pool.
        assertTrue(dedup.firstOccurrence(runeQuad));

        int written = ForgeBlockFaceData.appendUnculledQuads(
                model(List.of(doorQuad, runeCopy), List.of(runeQuad)),
                Blocks.AIR.getDefaultState(), dedup, sprites, positions, meta, uvs,
                atlasUvs, needsCorrection, cullFaces, layerFaces);
        assertEquals(1, written, "the door quad is recorded, the rune copy is not doubled");
        assertArrayEquals(new byte[]{-1}, cullFaces.toByteArray(),
                "an unculled quad keeps cull face -1, as vanilla never culls it");
        assertEquals(sprites.indexFor(door), meta.getInt(0), "the record is the door sprite");

        int again = ForgeBlockFaceData.appendUnculledQuads(
                model(List.of(doorQuad), List.of()),
                Blocks.AIR.getDefaultState(), dedup, sprites, positions, meta, uvs,
                atlasUvs, needsCorrection, cullFaces, layerFaces);
        assertEquals(0, again, "the same quad is never recorded twice in one row");
    }

    /** Structural pin: the full-cube row fetches the unculled list before it closes. */
    @Test
    void fullCubeRowRecordsUnculledQuads() throws IOException {
        String source = read(
                "forge122/src/main/java/org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java");
        int fullCube = source.indexOf("if (t.fullCube[id]) {");
        int unculled = source.indexOf("appendUnculledQuads(model, state, dedup", fullCube);
        int close = source.indexOf("t.generalCount[id] = written;", fullCube);
        assertTrue(fullCube >= 0 && unculled > fullCube && close > unculled,
                "the full-cube branch records unculled quads into its general pool");
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Paths.get("..").resolve(repoRelative));
    }
}
