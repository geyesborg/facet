package org.soutalab.facet.vulkan;

import java.util.function.IntSupplier;

/**
 * Where the terrain backend learns the light map's GL texture name.
 * <p>
 * Measured 2026-10-15 (leg {@code gv-cohort-vp1}): the lightmapped batches were refused with
 * {@code lightmapped batch with no lightmap texture mirrored (id=-1 unit=33985)} - the unit was right, the id was
 * not. The backend learns the id by asking GL for the texture bound on that unit, and in 1.12.2 the bind goes
 * through {@code GlStateManager.bindTexture}, which skips the GL call entirely when its own per-unit cache already
 * holds the name. Nothing here can see a call that was never made, so the id has to come from the object that owns
 * it: {@code EntityRenderer.lightmapTexture}, a {@code DynamicTexture} whose {@code getGlTextureId()} is the
 * authoritative answer.
 * <p>
 * That object lives in the game, which this module does not depend on, so the game side installs a supplier here -
 * the same direction the GL-less stub already travels, with {@code forge122} depending on this module rather than
 * the reverse.
 */
public final class LightmapIdSource {
    private static volatile IntSupplier source;
    private static volatile java.util.function.Supplier<int[]> pixelSource;
    private static volatile IntSupplier atlasSource;

    /**
     * How many supplier calls have failed, and the first failure's description. A failing
     * supplier answers exactly like an absent one at every call site below (-1 / null, which the
     * backend's existing refusal paths then report as a missing lightmap or atlas) - that answer
     * is the right behaviour, but until this census existed it was also indistinguishable from
     * absence: a supplier that threw on every call (a linkage failure on the game side, an owner
     * object not yet built) silently disabled the lightmap and atlas ids for the whole session,
     * and the leg logs showed only the downstream refusal with id=-1, never the cause. The census
     * keeps the answer and names the cause, in the shape the GL stub's failure summaries use.
     */
    private static final java.util.concurrent.atomic.AtomicLong SUPPLIER_FAILURES =
            new java.util.concurrent.atomic.AtomicLong();
    private static volatile String firstSupplierFailure;

    private static void noteSupplierFailure(String which, Throwable error) {
        SUPPLIER_FAILURES.incrementAndGet();
        if (firstSupplierFailure == null) {
            synchronized (LightmapIdSource.class) {
                if (firstSupplierFailure == null) {
                    firstSupplierFailure = which + ": " + error;
                }
            }
        }
    }

    /** {@return how many installed-supplier calls have failed since the last reset}. */
    public static long supplierFailures() {
        return SUPPLIER_FAILURES.get();
    }

    /** {@return the first supplier failure's description, or null when none has been recorded}. */
    public static String firstSupplierFailure() {
        return firstSupplierFailure;
    }

    /** Clears the failure census; for tests. */
    static void resetSupplierFailuresForTest() {
        SUPPLIER_FAILURES.set(0L);
        firstSupplierFailure = null;
    }

    private LightmapIdSource() {
    }

    /** Installs the supplier the game side provides; the last installation wins. */
    public static void install(IntSupplier supplier) {
        source = supplier;
    }

    /** Installs the block atlas id supplier the game side provides; the last installation wins. */
    public static void installAtlasId(IntSupplier supplier) {
        atlasSource = supplier;
    }

    /**
     * {@return the block atlas's GL texture name, or -1 when the game side has not installed a source}.
     * <p>
     * The terrain pass learns the atlas by asking GL for the texture bound on unit 0, which under the GL-less
     * window has no true answer: measured 2026-10-15 (leg gv-cohort-dev10), atlasGlId stayed -1 across 100 reports,
     * the pass was skipped for want of a descriptor, no native draw was recorded (draws=0) and 92% of the presented
     * image was black while the GUI - which does not need the atlas - drew correctly. The atlas object owns its
     * name, and TextureMap extends AbstractTexture, so getGlTextureId is the authoritative answer.
     */
    public static int atlasTextureId() {
        IntSupplier current = atlasSource;
        if (current == null) {
            return -1;
        }
        try {
            return current.getAsInt();
        } catch (RuntimeException | LinkageError error) {
            noteSupplierFailure("atlasTextureId", error);
            return -1;
        }
    }

    /** Installs the pixel supplier the game side provides; the last installation wins. */
    public static void installPixels(java.util.function.Supplier<int[]> supplier) {
        pixelSource = supplier;
    }

    /**
     * {@return the light map's pixels as the game's own ARGB ints, or null when none are available}.
     * <p>
     * The mirror needs the texels and cannot get them from the stub: 1.12.2 uploads the light map through
     * GlStateManager, which skips the GL calls when its cache already holds the state, so the stub captures no
     * upload for that level and uploadFromGlTexture throws 'the stub captured no upload for this texture level'
     * (measured on leg gv-cohort-lm5). The DynamicTexture that owns the pixels always has them.
     */
    public static int[] lightmapPixels() {
        java.util.function.Supplier<int[]> current = pixelSource;
        if (current == null) {
            return null;
        }
        try {
            return current.get();
        } catch (RuntimeException | LinkageError error) {
            noteSupplierFailure("lightmapPixels", error);
            return null;
        }
    }

    /** {@return the light map's GL texture name, or -1 when the game side has not installed a source} */
    public static int lightmapTextureId() {
        IntSupplier current = source;
        if (current == null) {
            return -1;
        }
        try {
            return current.getAsInt();
        } catch (RuntimeException | LinkageError error) {
            // A source that cannot answer must not take the frame down with it; -1 keeps the existing refusal path.
            noteSupplierFailure("lightmapTextureId", error);
            return -1;
        }
    }
}
