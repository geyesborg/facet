package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contract for concurrent face-row eviction/repopulation (#6767).
 * <p>
 * A published row is immutable: repopulation writes staging arrays and publishes a new
 * immutable row and quad slice atomically, while eviction only clears the public cache
 * slot (the immutable row and any pinned slice stay valid). The tests use the real
 * {@code populateStateRow/fillRow} path with an injected baked model, so the writer's
 * model queries and staging writes hit the production machinery, and deterministically
 * pause the writer while a reader inspects the published row.
 */
class ForgeBlockFaceDataEvictionRaceTest {

    private static final int TINT = 7;
    private static final int ALPHA = 0x80;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static final float[][][] FACE_CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, // DOWN
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // UP
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, // NORTH
            {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}}, // SOUTH
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, // WEST
            {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}, // EAST
    };

    private static final float[][] FULL_LOCALS = {
            {0.001f, 0.001f}, {0.001f, 0.999f}, {0.999f, 0.999f}, {0.999f, 0.001f}};

    /**
     * Inset top-face geometry, deliberately distinct from the full UP axis face: an
     * unculled quad identical to an axis face is the same quad and {@code QuadDedup}
     * drops it (the 1 quad = 1 record invariant), which would leave no general geometry.
     */
    private static final float[][] UNCULLED_CORNERS = {
            {0.25f, 1.0f, 0.25f}, {0.25f, 1.0f, 0.75f},
            {0.75f, 1.0f, 0.75f}, {0.75f, 1.0f, 0.25f}};

    private static TextureAtlasSprite sprite() {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/stone") {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, 256, 512, false);
        return sprite;
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, int dir) {
        return quad(sprite, dir, FACE_CORNERS[dir]);
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, int dir, float[][] corners) {
        int[] data = new int[28];
        float du = sprite.getMaxU() - sprite.getMinU();
        float dv = sprite.getMaxV() - sprite.getMinV();
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(corners[c][0]);
            data[base + 1] = Float.floatToRawIntBits(corners[c][1]);
            data[base + 2] = Float.floatToRawIntBits(corners[c][2]);
            data[base + 3] = 0x80FFFFFF; // baked vertex-colour alpha 0x80
            data[base + 4] = Float.floatToRawIntBits(
                    sprite.getMinU() + FULL_LOCALS[c][0] * du);
            data[base + 5] = Float.floatToRawIntBits(
                    sprite.getMinV() + FULL_LOCALS[c][1] * dv);
            data[base + 6] = 127 << 8;
        }
        return new BakedQuad(data, TINT, EnumFacing.VALUES[dir], sprite, true,
                DefaultVertexFormats.ITEM);
    }

    /** A full-cube model with one axis face per side plus one unculled general quad. */
    private static final class Model implements IBakedModel {
        final BakedQuad[] faces = new BakedQuad[TerrainDirs.COUNT];
        final BakedQuad unculled;
        final TextureAtlasSprite sprite;
        volatile boolean block;
        volatile EnumFacing blockSide;
        volatile CountDownLatch entered = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);

        Model(TextureAtlasSprite sprite) {
            this.sprite = sprite;
            for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
                faces[dir] = quad(sprite, dir);
            }
            this.unculled = quad(sprite, TerrainDirs.UP, UNCULLED_CORNERS);
        }

        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            if (block && side == blockSide) {
                block = false;
                entered.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (side == null) {
                return List.of(unculled);
            }
            return List.of(faces[side.getIndex()]);
        }

        @Override
        public boolean isAmbientOcclusion() {
            return true;
        }

        @Override
        public boolean isGui3d() {
            return true;
        }

        @Override
        public boolean isBuiltInRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleTexture() {
            return sprite;
        }

        @Override
        public ItemCameraTransforms getItemCameraTransforms() {
            return null;
        }

        @Override
        public ItemOverrideList getOverrides() {
            return ItemOverrideList.NONE;
        }
    }

    @Test
    void delayedReaderSeesPublishedRowWhileRepopulationRewritesStaging() throws Exception {
        TextureAtlasSprite sprite = sprite();
        AtlasSpriteIndex sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(1024, 1024);
        int spriteIndex = sprites.indexFor(sprite);
        int spriteCell = sprites.cellFor(sprite);
        Model model = new Model(sprite);
        ForgeBlockFaceData data = table(sprites, model);
        data.populateRow(1);

        for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
            assertEquals(spriteIndex, data.faceTexture(1, dir), "face texture dir " + dir);
            assertEquals(spriteCell, data.faceCell(1, dir), "face cell dir " + dir);
            assertEquals(TINT, data.faceTintIndex(1, dir), "face tint dir " + dir);
            assertEquals(ALPHA, data.faceAlpha(1, dir), "face alpha dir " + dir);
        }
        assertEquals(1, data.generalQuadCount(1), "the unculled quad is in the general row");
        assertNotEquals(0, data.cellBoardFlags(1) & BlockFaceData.BOARD_HAS_GENERAL,
                "the logical row says it has general geometry");

        // Clear the quad slot through production eviction, leaving the immutable row
        // published so the repopulating writer rebuilds a genuinely missing slice.
        evictResidentRow(data, 1);
        assertNull(quadsField(data).get(1), "eviction cleared the published quad slot");
        assertFalse(data.isRowPopulated(1), "eviction marked the row cold");
        assertTrue(stateRow(data, 1).hasQuads,
                "the immutable row still records that it expects general quads");

        model.blockSide = EnumFacing.DOWN;
        model.entered = new CountDownLatch(1);
        model.release = new CountDownLatch(1);
        model.block = true;

        AtomicReference<Throwable> writerFailure = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                data.populateRow(1);
            } catch (Throwable failure) {
                writerFailure.set(failure);
            }
        }, "facet-row-repopulator");
        writer.start();
        try {
            assertTrue(model.entered.await(5, TimeUnit.SECONDS),
                    "repopulation reached the model query");
            int[] textures = new int[TerrainDirs.COUNT];
            int[] cells = new int[TerrainDirs.COUNT];
            int[] tints = new int[TerrainDirs.COUNT];
            int[] alphas = new int[TerrainDirs.COUNT];
            for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
                textures[dir] = data.faceTexture(1, dir);
                cells[dir] = data.faceCell(1, dir);
                tints[dir] = data.faceTintIndex(1, dir);
                alphas[dir] = data.faceAlpha(1, dir);
            }
            int flags = data.cellBoardFlags(1);
            for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
                assertEquals(spriteIndex, textures[dir],
                        "reader saw a reset face texture on dir " + dir);
                assertEquals(spriteCell, cells[dir],
                        "reader saw a reset face cell on dir " + dir);
                assertEquals(TINT, tints[dir],
                        "reader saw a reset face tint on dir " + dir);
                assertEquals(ALPHA, alphas[dir],
                        "reader saw a reset face alpha on dir " + dir);
            }
            assertNotEquals(0, flags & BlockFaceData.BOARD_HAS_GENERAL,
                    "reader lost the general flag during repopulation");
        } finally {
            model.release.countDown();
            writer.join(5_000L);
            if (writer.isAlive()) {
                writer.interrupt();
            }
        }
        assertFalse(writer.isAlive(), "repopulator finished");
        assertNull(writerFailure.get(), "repopulation threw: " + writerFailure.get());
        assertTrue(data.isRowPopulated(1), "the row is populated after repopulation");
        assertEquals(spriteIndex, data.faceTexture(1, TerrainDirs.UP));
        assertEquals(1, data.generalQuadCount(1),
                "the missing general slice was rebuilt during repopulation");
        BlockFaceData.ModelQuadView view = new BlockFaceData.ModelQuadView();
        data.readGeneralQuad(1, 0, view);
        assertEquals(spriteIndex, view.textureIndex,
                "the rebuilt general quad is not torn");
        assertNotNull(data.pinGeneralQuads(1), "pin is non-null after rebuild");
    }

    @Test
    void evictionClearsOnlyTheCacheSlotAndReadsRepopulateGeneralData() throws Exception {
        TextureAtlasSprite sprite = sprite();
        AtlasSpriteIndex sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(1024, 1024);
        int spriteIndex = sprites.indexFor(sprite);
        Model model = new Model(sprite);
        ForgeBlockFaceData data = table(sprites, model);
        data.populateRow(1);
        assertEquals(1, data.generalQuadCount(1));
        assertNotEquals(0, data.cellBoardFlags(1) & BlockFaceData.BOARD_HAS_GENERAL);
        assertEquals(quadsField(data).get(1).approxBytes, data.residentQuadBytes(),
                "population counts the published slice once");

        long evictedBytes = evictResidentRow(data, 1);

        assertFalse(data.isRowPopulated(1), "eviction marks the quad row cold");
        assertNull(quadsField(data).get(1), "eviction clears the quad slot");
        assertEquals(0L, data.residentQuadBytes(),
                "eviction subtracts the evicted slice, leaving no synthetic overcount");
        assertEquals(spriteIndex, data.faceTexture(1, TerrainDirs.UP),
                "eviction must not touch published face data");
        assertEquals(TINT, data.faceTintIndex(1, TerrainDirs.UP));
        assertEquals(ALPHA, data.faceAlpha(1, TerrainDirs.UP));
        assertNotEquals(0, data.cellBoardFlags(1) & BlockFaceData.BOARD_HAS_GENERAL,
                "logical board flags keep general geometry when only the quad slice is evicted");
        assertEquals(1, data.generalQuadCount(1),
                "reading general geometry after eviction repopulates it instead of reporting 0");
        ForgeBlockFaceData.StateQuads rebuilt = quadsField(data).get(1);
        assertNotNull(rebuilt, "the missing slice was rebuilt");
        assertEquals(evictedBytes, rebuilt.approxBytes, "the rebuild produces the same slice shape");
        assertEquals(rebuilt.approxBytes, data.residentQuadBytes(),
                "repopulation counts the rebuilt slice once, not on top of stale pressure");
        BlockFaceData.ModelQuadView view = new BlockFaceData.ModelQuadView();
        data.readGeneralQuad(1, 0, view);
        assertEquals(spriteIndex, view.textureIndex);
    }

    @Test
    void pinningReaderRebuildsMissingSliceAcrossConcurrentRepopulationAndEviction()
            throws Exception {
        TextureAtlasSprite sprite = sprite();
        AtlasSpriteIndex sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(1024, 1024);
        int spriteIndex = sprites.indexFor(sprite);
        Model model = new Model(sprite);
        ForgeBlockFaceData data = table(sprites, model);
        data.populateRow(1);
        evictResidentRow(data, 1);
        assertNull(quadsField(data).get(1), "production eviction cleared the quad slot");
        assertTrue(stateRow(data, 1).hasQuads,
                "the published immutable row still expects general quads");

        model.blockSide = EnumFacing.DOWN;
        model.entered = new CountDownLatch(1);
        model.release = new CountDownLatch(1);
        model.block = true;
        AtomicReference<Throwable> writerFailure = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                data.populateRow(1);
            } catch (Throwable failure) {
                writerFailure.set(failure);
            }
        }, "facet-row-repopulator");
        AtomicReference<ForgeBlockFaceData.StateQuads> pin = new AtomicReference<>();
        AtomicReference<Throwable> readerFailure = new AtomicReference<>();
        CountDownLatch readerStarted = new CountDownLatch(1);
        CountDownLatch readerFinished = new CountDownLatch(1);
        Thread reader = new Thread(() -> {
            readerStarted.countDown();
            try {
                pin.set(data.pinGeneralQuads(1));
            } catch (Throwable failure) {
                readerFailure.set(failure);
            } finally {
                readerFinished.countDown();
            }
        }, "facet-quad-pinner");

        writer.start();
        try {
            assertTrue(model.entered.await(5, TimeUnit.SECONDS),
                    "repopulation reached the model query");
            reader.start();
            assertTrue(readerStarted.await(5, TimeUnit.SECONDS), "pinning reader started");
            assertFalse(readerFinished.await(200, TimeUnit.MILLISECONDS),
                    "pinning reader waits for the in-flight repopulation instead of "
                            + "returning a null pin for the missing slot");
            model.release.countDown();
            assertTrue(readerFinished.await(5, TimeUnit.SECONDS),
                    "pinning reader completed after repopulation");
            writer.join(5_000L);
            reader.join(5_000L);
        } finally {
            model.release.countDown();
            writer.join(5_000L);
            if (writer.isAlive()) {
                writer.interrupt();
            }
            if (reader.isAlive()) {
                reader.interrupt();
            }
        }
        assertFalse(writer.isAlive(), "repopulator finished");
        assertFalse(reader.isAlive(), "pinning reader finished");
        assertNull(writerFailure.get(), "repopulation threw: " + writerFailure.get());
        assertNull(readerFailure.get(), "pinning reader threw: " + readerFailure.get());
        ForgeBlockFaceData.StateQuads pinned = pin.get();
        assertNotNull(pinned,
                "pin must not be null for a hasQuads row under concurrent eviction/repopulation");
        assertEquals(1, pinned.count, "the rebuilt slice carries the general quad");
        BlockFaceData.ModelQuadView view = new BlockFaceData.ModelQuadView();
        pinned.readInto(0, view);
        assertEquals(spriteIndex, view.textureIndex, "the pinned slice carries the rebuilt quad");
        assertSame(pinned, quadsField(data).get(1),
                "the pin is the slice published by the in-flight repopulation");

        evictResidentRow(data, 1);
        assertNull(quadsField(data).get(1), "the later eviction clears the cache slot");
        assertFalse(data.isRowPopulated(1), "the row is cold again");
        assertEquals(1, pinned.count, "the pinned slice survives eviction");
        BlockFaceData.ModelQuadView afterEvict = new BlockFaceData.ModelQuadView();
        pinned.readInto(0, afterEvict);
        assertEquals(spriteIndex, afterEvict.textureIndex,
                "the pinned slice stays readable after eviction");
        assertNotNull(data.pinGeneralQuads(1), "a fresh pin rebuilds the evicted slice");
    }

    // ------------------------------------------------------------------
    // Test fixtures: a hand-wired ForgeBlockFaceData with injected model
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static AtomicReferenceArray<ForgeBlockFaceData.StateQuads> quadsField(
            ForgeBlockFaceData data) throws Exception {
        Field field = ForgeBlockFaceData.class.getDeclaredField("stateQuads");
        field.setAccessible(true);
        return (AtomicReferenceArray<ForgeBlockFaceData.StateQuads>) field.get(data);
    }

    @SuppressWarnings("unchecked")
    private static ForgeBlockFaceData.StateRow stateRow(ForgeBlockFaceData data, int state)
            throws Exception {
        Field field = ForgeBlockFaceData.class.getDeclaredField("stateRows");
        field.setAccessible(true);
        AtomicReferenceArray<ForgeBlockFaceData.StateRow> rows =
                (AtomicReferenceArray<ForgeBlockFaceData.StateRow>) field.get(data);
        return rows.get(state);
    }

    /**
     * Evicts one resident row through the production eviction method. The synthetic
     * pressure is added on top of the current resident total and removed again after
     * the call, so the eviction's subtraction leaves the true resident bytes exact.
     */
    private static long evictResidentRow(ForgeBlockFaceData data, int state) throws Exception {
        AtomicReferenceArray<ForgeBlockFaceData.StateQuads> quads = quadsField(data);
        ForgeBlockFaceData.StateQuads victim = quads.get(state);
        assertNotNull(victim, "victim must hold a resident slice before eviction");
        IntLinkedOpenHashSet lru = (IntLinkedOpenHashSet) field(data, "quadLru");
        lru.add(state);
        long pressure = ForgeBlockFaceData.MAX_RESIDENT_QUAD_BYTES + 1L;
        long before = data.residentQuadBytes();
        setLong(data, "residentQuadBytes", before + pressure);
        Method evict = ForgeBlockFaceData.class.getDeclaredMethod(
                "evictColdQuadRowsLocked", int.class, long.class);
        evict.setAccessible(true);
        int protect = state == 0 ? 1 : 0;
        evict.invoke(data, protect, Long.MAX_VALUE / 2);
        assertNull(quads.get(state), "production eviction cleared the quad slot");
        assertFalse(data.isRowPopulated(state), "production eviction marked the row cold");
        assertEquals(before - victim.approxBytes + pressure, data.residentQuadBytes(),
                "eviction subtracts exactly the evicted slice from resident accounting");
        // Drop the synthetic pressure: the remaining bytes are the real total for any
        // other slices still in the cache.
        setLong(data, "residentQuadBytes", before - victim.approxBytes);
        return victim.approxBytes;
    }

    private static ForgeBlockFaceData table(AtlasSpriteIndex sprites, IBakedModel model)
            throws Exception {
        ForgeBlockFaceData.Tables tables = new ForgeBlockFaceData.Tables();
        tables.size = 2;
        tables.allocate();
        IBlockState air = Blocks.AIR.getDefaultState();
        IBlockState stone = Blocks.STONE.getDefaultState();
        tables.statesList = List.of(air, stone);
        Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        ids.put(air, 0);
        ids.put(stone, 1);
        tables.stateIds = ids;
        tables.columnTintCacheable = new boolean[2];
        tables.blockColorMapSize = -1;
        Constructor<ForgeBlockFaceData> ctor = ForgeBlockFaceData.class.getDeclaredConstructor(
                AtlasSpriteIndex.class, ForgeBlockFaceData.Tables.class,
                Class.forName("org.soutalab.facet.shader.block_rendering.BlockRenderingSettings"));
        ctor.setAccessible(true);
        ForgeBlockFaceData data = ctor.newInstance(sprites, tables, null);
        try {
            Field lookup = ForgeBlockFaceData.class.getDeclaredField("rowModelLookup");
            lookup.setAccessible(true);
            lookup.set(data, (Function<IBlockState, IBakedModel>) state -> model);
        } catch (NoSuchFieldException ignored) {
            // Older tables have no model seam; the assertions below then fail on their
            // published-row contract instead of on fixture setup.
        }
        return data;
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setLong(Object target, String name, long value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(target, value);
    }
}
