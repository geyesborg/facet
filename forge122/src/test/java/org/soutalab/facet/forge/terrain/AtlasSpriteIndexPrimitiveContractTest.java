package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf-seat contract for {@code AtlasSpriteIndex}'s sprite tables (issue #1822 seat 108).
 * <p>
 * {@code ForgeBlockFaceData} asks {@code indexFor}/{@code cellFor} per face and per pool
 * quad while building face tables and meshing. Both tables were
 * {@code IdentityHashMap<TextureAtlasSprite, Integer>}, so every hit answered with a boxed
 * {@code Integer} to dereference. They are now {@code Reference2IntOpenHashMap}s (the
 * {@code LodPalette}/{@code ForgeBlockFaceData} precedent): identity keying is preserved
 * exactly — an equals-keyed map would merge distinct sprite instances — values are
 * primitive, indices read absent as 0 (the unknown-sprite answer, since real indices
 * start at 1), and cells read absent as -1 (packed cells are {@code >= 0}, so a stored
 * cell (0, 0) stays distinct from never-asked).
 */
class AtlasSpriteIndexPrimitiveContractTest {

    /** A sprite with a fixed UV origin; the atlas is 1024px, so cells are 64 across. */
    private static TextureAtlasSprite sprite(String name, float minU, float minV) {
        return new TextureAtlasSprite(name) {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }

            @Override
            public float getMaxU() {
                return minU + 16.0f / 1024.0f;
            }

            @Override
            public float getMaxV() {
                return minV + 16.0f / 1024.0f;
            }
        };
    }

    @Test
    void indicesAreSequentialStableAndIdentityKeyed() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        TextureAtlasSprite first = sprite("minecraft:blocks/stone", 0.0f, 0.0f);
        TextureAtlasSprite sameName = sprite("minecraft:blocks/stone", 0.0f, 0.0f);
        TextureAtlasSprite second = sprite("minecraft:blocks/dirt", 0.25f, 0.0f);

        assertEquals(0, index.indexFor(null), "null is the unknown sprite");
        assertEquals(-1, index.indexOf(null));
        assertEquals(-1, index.indexOf(first), "absent reads as -1 and does not register");
        assertEquals(0, index.size());

        assertEquals(1, index.indexFor(first), "first-seen order starts at 1");
        assertEquals(2, index.indexFor(second));
        assertEquals(1, index.indexFor(first), "a hit returns the same index");
        assertEquals(3, index.indexFor(sameName),
                "identity keying: a distinct instance gets its own row");
        assertEquals(3, index.size());
        assertEquals(2, index.indexOf(second));
        assertSame(second, index.spriteAt(2));
    }

    @Test
    void storedCellZeroIsDistinctFromAbsentAndClearsWithAtlasSize() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        TextureAtlasSprite origin = sprite("minecraft:blocks/origin", 0.0f, 0.0f);
        TextureAtlasSprite offset = sprite("minecraft:blocks/offset", 3.0f / 64.0f, 7.0f / 64.0f);

        assertEquals(0, index.cellFor(origin), "no atlas size yet: cell 0, nothing stored");
        index.setAtlasSize(1024, 1024);
        assertEquals(0, index.cellFor(origin), "cell (0, 0) packs to 0 and is stored as 0");
        assertEquals(0, index.cellFor(origin), "the stored 0 answers again, not absent");
        assertEquals(PackedAxisQuad.packCell(3, 7), index.cellFor(offset));
        assertEquals(PackedAxisQuad.packCell(3, 7), index.cellFor(offset));

        index.setAtlasSize(2048, 2048);
        assertEquals(PackedAxisQuad.packCell(6, 14), index.cellFor(offset),
                "setAtlasSize clears the cell table, so cells recompute on the new basis");
        assertEquals(0, index.cellFor(null));
    }

    @Test
    void containingRectStillWalksTheRegisteredSprites() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        TextureAtlasSprite stone = sprite("minecraft:blocks/stone", 0.0f, 0.0f);
        index.indexFor(stone);
        index.indexFor(sprite("minecraft:blocks/dirt", 0.25f, 0.0f));
        assertSame(stone, index.spriteContaining(0.001f, 0.001f),
                "the key-set walk sees exactly the registered sprites");
    }

    @Test
    void readersProbePrimitivelyWithNoBoxedGet() throws Exception {
        String source = readSource(
                "org/soutalab/facet/forge/terrain/AtlasSpriteIndex.java");
        assertTrue(source.contains(
                        "private final Reference2IntOpenHashMap<TextureAtlasSprite> indices"),
                "the index table is identity-keyed with primitive values");
        assertTrue(source.contains(
                        "private final Reference2IntOpenHashMap<TextureAtlasSprite> cells"),
                "the cell table is identity-keyed with primitive values");
        assertTrue(source.contains("indices.defaultReturnValue(0);"),
                "absent index reads as 0, the unknown-sprite answer");
        assertTrue(source.contains("cells.defaultReturnValue(-1);"),
                "absent cell reads as -1, distinct from a stored cell (0, 0)");
        assertTrue(source.contains("int existing = indices.getInt(sprite);"),
                "indexFor/indexOf probe primitively");
        assertTrue(source.contains("int existing = cells.getInt(sprite);"),
                "cellFor probes primitively");
        assertFalse(source.contains("indices.get(sprite)"),
                "no boxed get left on the index readers");
        assertFalse(source.contains("cells.get(sprite)"),
                "no boxed get left on the cell reader");
        assertFalse(source.contains("new IdentityHashMap"),
                "no boxed identity table left in the class");
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../forge122/src/main/java").resolve(relPath),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return Files.readString(p).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source file not found: " + relPath);
    }
}
