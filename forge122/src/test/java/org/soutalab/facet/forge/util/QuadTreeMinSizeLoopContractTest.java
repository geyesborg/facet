package org.soutalab.facet.forge.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The atlas stitch's quad-tree floor: {@code TextureAtlasMixin.generateQuadTree} sizes the
 * tree's {@code minSize} as the smallest sprite's larger side, and {@link QuadTree#minSize}
 * now answers it with one plain loop where a {@code stream().mapToInt(...).min().getAsInt()}
 * pipeline ran on every atlas load. The stream expression is kept here as the oracle: same
 * minimum, every entry sized exactly once in encounter order, and the same refusal on an
 * empty collection.
 */
class QuadTreeMinSizeLoopContractTest {

    /** A sprite's larger side, as the mixin sizes it. */
    private record SpriteSize(int width, int height) {
    }

    private static final ToIntFunction<SpriteSize> LARGER_SIDE =
            sprite -> Math.max(sprite.width(), sprite.height());

    private static int streamOracle(List<SpriteSize> sprites) {
        return sprites.stream().mapToInt(LARGER_SIDE).min().getAsInt();
    }

    @Test
    void fixedShapesMatchTheStreamOracle() {
        List<List<SpriteSize>> shapes = List.of(
                List.of(new SpriteSize(16, 16)),
                List.of(new SpriteSize(16, 16), new SpriteSize(64, 64), new SpriteSize(32, 16)),
                List.of(new SpriteSize(64, 16), new SpriteSize(16, 64), new SpriteSize(8, 256)),
                List.of(new SpriteSize(0, 0), new SpriteSize(16, 16)),
                List.of(new SpriteSize(-4, -8), new SpriteSize(16, 16)));
        for (List<SpriteSize> shape : shapes) {
            assertEquals(streamOracle(shape), QuadTree.minSize(shape, LARGER_SIDE));
        }
        // The floor is the smallest larger side, not the smallest side overall.
        assertEquals(32, QuadTree.minSize(
                List.of(new SpriteSize(64, 16), new SpriteSize(16, 32), new SpriteSize(8, 256)),
                LARGER_SIDE));
    }

    @Test
    void randomizedShapesMatchTheStreamOracle() {
        Random random = new Random(0xA71A5L);
        for (int trial = 0; trial < 500; trial++) {
            int count = 1 + random.nextInt(64);
            List<SpriteSize> sprites = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                sprites.add(new SpriteSize(random.nextInt(520) - 8, random.nextInt(520) - 8));
            }
            assertEquals(streamOracle(sprites), QuadTree.minSize(sprites, LARGER_SIDE),
                    "trial " + trial);
        }
    }

    @Test
    void everyEntryIsSizedExactlyOnceInEncounterOrder() {
        List<SpriteSize> sprites = List.of(
                new SpriteSize(64, 64), new SpriteSize(16, 16), new SpriteSize(32, 32));
        List<SpriteSize> sized = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        int min = QuadTree.minSize(sprites, sprite -> {
            calls.incrementAndGet();
            sized.add(sprite);
            return LARGER_SIDE.applyAsInt(sprite);
        });
        assertEquals(16, min);
        assertEquals(sprites.size(), calls.get());
        assertEquals(sprites, sized);
    }

    @Test
    void emptyCollectionRefusesLikeTheStreamMinimum() {
        NoSuchElementException oracle = assertThrows(NoSuchElementException.class,
                () -> streamOracle(List.of()));
        NoSuchElementException loop = assertThrows(NoSuchElementException.class,
                () -> QuadTree.minSize(List.<SpriteSize>of(), LARGER_SIDE));
        assertEquals(oracle.getMessage(), loop.getMessage());
    }

    @Test
    void nullCollectionAndNullEntryStillThrowNullPointer() {
        assertThrows(NullPointerException.class, () -> QuadTree.minSize(null, LARGER_SIDE));
        List<SpriteSize> withNull = new ArrayList<>();
        withNull.add(new SpriteSize(16, 16));
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> QuadTree.minSize(withNull, LARGER_SIDE));
    }
}
