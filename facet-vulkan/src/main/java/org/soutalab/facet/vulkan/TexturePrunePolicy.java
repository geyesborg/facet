package org.soutalab.facet.vulkan;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Load-time pruning of textures that cannot be seen (issue #429 section 14: pruning unused
 * textures at load time,
 * the bindless-side half of TexFix's idea).
 * <p>
 * The registry's mirrors cost real VRAM and a real upload, and not every texture the game announces is ever
 * visible: a pack ships a fully transparent overlay sheet, a mod allocates its own texture and leaves it
 * empty, a GUI texture survives a resource reload with nothing drawn in it. A texture whose every pixel has
 * zero alpha draws nothing - sampling it and not sampling it produce the same picture - so uploading it is
 * pure cost.
 * <p>
 * The decision is deliberately narrow, because pruning a texture that <em>is</em> read would be a visible
 * bug:
 * <ul>
 *   <li>Only a whole-image scan can prune: one non-zero alpha pixel keeps the texture.</li>
 *   <li>Only images at least {@link #MIN_EDGE} pixels on both edges are candidates. A tiny transparent texture
 *   is often a data carrier a mod writes into or reads from (a shader's blank lookup), not something drawn,
 *   and the saving from a 1x1 or 8x8 image is nothing.</li>
 *   <li>The decision is per announcement, never permanent: an animated or dynamically updated texture is
 *   announced again with its new pixels and is mirrored then.</li>
 * </ul>
 * Kill switch {@code -Dfacet.debug.probes=facet.texturePrune=false} (the probes property; the direct
 * {@code -Dfacet.*} surface is full), for a leg that wants the old behaviour.
 */
public final class TexturePrunePolicy {

    /** Both edges must reach this many pixels before a blank image is worth skipping. */
    public static final int MIN_EDGE = 16;

    private static final boolean ENABLED = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.texturePrune", true);

    private static final AtomicLong EXAMINED = new AtomicLong();
    private static final AtomicLong PRUNED = new AtomicLong();
    private static final AtomicLong PRUNED_BYTES = new AtomicLong();

    private TexturePrunePolicy() {
    }

    /** {@return whether the policy is switched on}. */
    public static boolean enabled() {
        return ENABLED;
    }

    /**
     * {@return whether this image is fully transparent and large enough that skipping its upload saves
     * something}. A null image, a small image and an image with a single non-zero alpha all return false.
     */
    public static boolean pruneFullyTransparent(BufferedImage image) {
        if (!ENABLED || image == null) {
            return false;
        }
        int width = image.getWidth();
        int height = image.getHeight();
        if (width < MIN_EDGE || height < MIN_EDGE) {
            return false;
        }
        EXAMINED.incrementAndGet();
        if (!fullyTransparent(image, width, height)) {
            return false;
        }
        PRUNED.incrementAndGet();
        PRUNED_BYTES.addAndGet((long) width * height * 4L);
        return true;
    }

    /**
     * {@return whether every pixel's alpha is zero}. The byte-interleaved AWT forms are scanned through their
     * raster (one pass, no per-pixel call); any other form falls back to {@code getRGB}, which is slower but
     * only runs for an odd image type.
     */
    private static boolean fullyTransparent(BufferedImage image, int width, int height) {
        Raster raster = image.getRaster();
        DataBufferByte bytes = raster != null && raster.getDataBuffer() instanceof DataBufferByte buffer
                ? buffer : null;
        int type = image.getType();
        if (bytes != null && raster.getMinX() == 0 && raster.getMinY() == 0
                && raster.getWidth() == width && raster.getHeight() == height
                && (type == BufferedImage.TYPE_4BYTE_ABGR || type == BufferedImage.TYPE_4BYTE_ABGR_PRE)) {
            byte[] data = bytes.getData();
            int stride = raster.getSampleModel().getNumDataElements() * width;
            // ABGR byte order: alpha is the first component of every pixel.
            int components = Math.max(1, raster.getSampleModel().getNumDataElements());
            for (int y = 0; y < height; y++) {
                int row = y * stride;
                for (int x = 0; x < width; x++) {
                    if (data[row + x * components] != 0) {
                        return false;
                    }
                }
            }
            return true;
        }
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                if (((row[x] >>> 24) & 0xFF) != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** {@return how many images the policy has scanned}. */
    public static long examined() {
        return EXAMINED.get();
    }

    /** {@return how many announcements the policy pruned}. */
    public static long pruned() {
        return PRUNED.get();
    }

    /** {@return the approximate bytes the pruned announcements would have uploaded}. */
    public static long prunedBytes() {
        return PRUNED_BYTES.get();
    }

    /** Drops the counters; a leg reads a clean window with this. */
    public static void resetCounters() {
        EXAMINED.set(0);
        PRUNED.set(0);
        PRUNED_BYTES.set(0);
    }

    /** {@return one line for diagnostics: what was scanned and what it would have cost}. */
    public static String summary() {
        return "texturePrune examined=" + examined() + " pruned=" + pruned()
                + " prunedMiB=" + (prunedBytes() / (1024L * 1024L));
    }
}
