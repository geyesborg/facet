package org.soutalab.facet.impl.util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Drains the sprites queued for stitching. The queue is emptied before the first sprite is awaited, so a
 * failure while waiting on one sprite cannot leave the rest in it for the next load of the same atlas.
 */
public final class PendingStitchDrain {
    private PendingStitchDrain() { }

    /** Waits for a queued sprite and says whether it loaded and must be stitched. */
    @FunctionalInterface
    public interface Awaiter<T> {
        boolean await(T sprite) throws Throwable;
    }

    public static <T> void drain(List<T> pending, Awaiter<T> awaiter, Consumer<T> stitch) {
        List<T> sprites = new ArrayList<>(pending);
        pending.clear();
        for (T sprite : sprites) {
            try {
                if (awaiter.await(sprite)) {
                    stitch.accept(sprite);
                }
            } catch (RuntimeException | Error passThrough) {
                throw passThrough;
            } catch (Throwable throwable) {
                throw new RuntimeException(throwable);
            }
        }
    }
}
