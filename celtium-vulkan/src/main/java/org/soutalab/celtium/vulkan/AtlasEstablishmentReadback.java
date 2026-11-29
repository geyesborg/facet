package org.soutalab.celtium.vulkan;

import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

/**
 * Establishment readback for the block atlas mirror: at the moment the atlas's establishment
 * supply completes, read every level of the very image the terrain pass samples back from the
 * device and compare it, whole and per sprite cell, against the capture store's filed surfaces
 * (the game's own uploads).
 * <p>
 * This instrument exists because the mirror dump cannot see that image in the state that
 * matters. The dump hangs on the upload sites (full upload, patch, announcement), so an atlas
 * established by the announcement-skip arm - whose establishment runs no upload at all - is
 * only ever dumped in its pre-establishment state, and the per-object dump allowance is spent
 * by those partial uploads besides (mirror-dump leg, 2026-11-29: the dumped gl13 mirror was a
 * shell holding one 32x32 block, while the sampled image was established by declaration and
 * never passed a dump site). The trigger here is the establishment itself: the read side calls
 * {@link #onAtlasEstablished} immediately after the establishment supply runs, on the same
 * {@code VulkanGlTexture} object whose view the terrain pass is handed, so the pixels read are
 * the pixels the pass samples - which is what separates "the mirror's content is wrong" from
 * "the binding names another image" for R-125, and what names the first mip level whose device
 * content diverges from the game's own level for the grass seam dots.
 * <p>
 * One shot per image generation: the key is the image handle plus the mirror's generation and
 * extent, so a re-stitched atlas (new image or new generation) is read again and a periodic
 * re-establishment of the same image is not. Levels whose recorded layout is not the sampling
 * layout are not forced through a transition to be read - moving them would change the state
 * being measured - so their line reports the layout and the write count instead, which is
 * itself the evidence for a level no write ever reached. Off unless
 * {@code -Dceltium.vulkan.atlasReadback=<dir>} is set; with the property unset the only cost
 * is the gate check on the establishment path.
 */
public final class AtlasEstablishmentReadback {

    private static final String READBACK_DIR = System.getProperty("celtium.vulkan.atlasReadback");

    /** PNGs stop above this many pixels per level; the numbers print regardless. */
    private static final long PNG_PIXEL_CAP = 1_048_576L;
    /** How many flagged cells one level prints in full (the rest is counted on the summary line). */
    private static final int CELL_PRINT_CAP = 12;
    /** How many flagged cells the comparison retains (enough for the print cap plus slack). */
    private static final int CELL_KEEP_CAP = 64;

    private static long dumpedImage;
    private static long dumpedGeneration;
    private static int dumpedWidth;
    private static int dumpedHeight;

    private AtlasEstablishmentReadback() {
    }

    /** {@return whether the establishment readback was asked for at all}. */
    public static boolean enabled() {
        return READBACK_DIR != null && !READBACK_DIR.isEmpty();
    }

    /**
     * Reads the established atlas mirror back, once per image generation. Called by the read
     * side immediately after the establishment supply runs, with the mirror object the terrain
     * pass samples and the driver's current sprite-rectangle table (or {@code null} when no
     * table has been pushed yet - the level lines and PNG pairs still land, only the in-log
     * cell comparison waits for a table). Never throws: a diagnostic must not break the frame
     * it measures.
     */
    public static synchronized void onAtlasEstablished(VulkanGlTexture image, int glTextureId, float[] rectTable) {
        if (!enabled() || image == null || image.image() == 0L) {
            return;
        }
        long handle = image.image();
        long generation = image.celtium$generation();
        if (handle == dumpedImage && generation == dumpedGeneration
                && image.width() == dumpedWidth && image.height() == dumpedHeight) {
            return;
        }
        dumpedImage = handle;
        dumpedGeneration = generation;
        dumpedWidth = image.width();
        dumpedHeight = image.height();
        try {
            dump(image, glTextureId, rectTable);
        } catch (Throwable failure) {
            System.out.println("[Celtium] CELTIUM_ATLAS_READBACK glTexture=" + glTextureId + " failed: " + failure);
        }
    }

    private static void dump(VulkanGlTexture image, int glTextureId, float[] rectTable) {
        int width = image.width();
        int height = image.height();
        int levels = Math.max(1, image.mipLevels());
        System.out.println("[Celtium] CELTIUM_ATLAS_READBACK glTexture=" + glTextureId
                + " obj=" + Integer.toHexString(System.identityHashCode(image))
                + " image=" + Long.toHexString(image.image()) + " generation=" + image.celtium$generation()
                + " size=" + width + "x" + height + " levels=" + levels
                + " full=" + image.hasFullContent() + " dir=" + READBACK_DIR);
        int[] extent = new int[2];
        for (int level = 0; level < levels; level++) {
            dumpLevel(image, glTextureId, rectTable, width, height, level, extent);
        }
    }

    private static void dumpLevel(VulkanGlTexture image, int glTextureId, float[] rectTable,
                                  int width, int height, int level, int[] extent) {
        int devW = Math.max(1, width >> level);
        int devH = Math.max(1, height >> level);
        int layout = image.celtium$levelLayout(level);
        long writes = image.celtium$levelWrites(level);
        boolean behind = image.celtium$levelBehind(level);
        ByteBuffer capture = VulkanTextureRegistry.captureStore().textureUploadRgba8(glTextureId, level, extent);
        int capW = capture == null ? 0 : extent[0];
        int capH = capture == null ? 0 : extent[1];
        ByteBuffer device = null;
        String readState;
        if (layout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
            // The readback's barrier names the sampling layout as the level's rest state. A level
            // recorded in any other layout is not transitioned for a diagnostic: the line below
            // reports the layout and the write count, which is the evidence for that level.
            readState = "skipped-layout";
        } else {
            device = image.celtium$readLevel(level);
            readState = device == null ? "unreadable" : "ok";
        }
        try {
            long devFnv = device == null ? 0L : AtlasRectHashCensus.fnv1a(device, (long) devW * devH * 4L);
            long devNonZero = device == null ? -1L : nonZeroBytes(device, (long) devW * devH * 4L);
            long capFnv = capture == null ? 0L : AtlasRectHashCensus.fnv1a(capture, (long) capW * capH * 4L);
            long capNonZero = capture == null ? -1L : nonZeroBytes(capture, (long) capW * capH * 4L);
            boolean extentsEqual = capture != null && capW == devW && capH == devH;
            String wholeMatch = device == null || capture == null ? "na"
                    : !extentsEqual ? "na-extent" : Boolean.toString(devFnv == capFnv);
            System.out.println("[Celtium] CELTIUM_ATLAS_READBACK_LEVEL glTexture=" + glTextureId
                    + " level=" + level + " size=" + devW + "x" + devH
                    + " layout=" + VulkanGlTexture.celtium$layoutName(layout)
                    + " writes=" + writes + " behind=" + (behind ? "yes" : "no")
                    + " read=" + readState
                    + " devFnv=" + (device == null ? "none" : Long.toHexString(devFnv))
                    + " devNonZero=" + devNonZero
                    + " capture=" + (capture == null ? "absent" : capW + "x" + capH)
                    + " capFnv=" + (capture == null ? "none" : Long.toHexString(capFnv))
                    + " capNonZero=" + capNonZero
                    + " wholeMatch=" + wholeMatch);
            if (device != null && (long) devW * devH <= PNG_PIXEL_CAP) {
                writePng(device, devW, devH, new java.io.File(READBACK_DIR,
                        "atlas-gl" + glTextureId + "-dev-l" + level + "-" + devW + "x" + devH + ".png"));
            }
            if (capture != null && (long) capW * capH <= PNG_PIXEL_CAP) {
                writePng(capture, capW, capH, new java.io.File(READBACK_DIR,
                        "atlas-gl" + glTextureId + "-cap-l" + level + "-" + capW + "x" + capH + ".png"));
            }
            dumpCells(glTextureId, level, device, devW, devH, capture, capW, capH, rectTable, width, height);
        } finally {
            if (device != null) {
                org.lwjgl.system.MemoryUtil.memFree(device);
            }
        }
    }

    /** Prints the per-cell comparison for one level, or the reason there is none. */
    private static void dumpCells(int glTextureId, int level, ByteBuffer device, int devW, int devH,
                                  ByteBuffer capture, int capW, int capH, float[] rectTable,
                                  int atlasW, int atlasH) {
        String prefix = "[Celtium] CELTIUM_ATLAS_READBACK_CELLS glTexture=" + glTextureId + " level=" + level;
        if (device == null || capture == null) {
            System.out.println(prefix + " cells=na reason=" + (device == null ? "level-unread" : "capture-absent"));
            return;
        }
        if (rectTable == null) {
            System.out.println(prefix + " cells=na reason=no-rect-table");
            return;
        }
        if (capW != devW || capH != devH) {
            System.out.println(prefix + " cells=na reason=extent-mismatch");
            return;
        }
        CellComparison comparison = compareCells(device, devW, devH, capture, rectTable, atlasW, atlasH);
        System.out.println(prefix + " rects=" + comparison.rects + " diverged=" + comparison.diverged
                + " devPattern=" + comparison.devPatterns + " capPattern=" + comparison.capPatterns);
        int printed = 0;
        for (CellLine cell : comparison.flagged) {
            if (printed >= CELL_PRINT_CAP) {
                break;
            }
            printed++;
            System.out.println("[Celtium] CELTIUM_ATLAS_READBACK_CELL glTexture=" + glTextureId
                    + " level=" + level + " idx" + cell.index
                    + " cell=(" + cell.cellU + "," + cell.cellV + ")"
                    + " devFnv=" + Long.toHexString(cell.devFnv)
                    + " capFnv=" + Long.toHexString(cell.capFnv)
                    + " match=" + cell.match
                    + " devPattern=" + cell.devPattern
                    + " capPattern=" + cell.capPattern);
        }
    }

    /** One sprite rectangle whose device content diverges from the capture, or carries the missing pattern. */
    static final class CellLine {
        int index;
        int cellU;
        int cellV;
        long devFnv;
        long capFnv;
        boolean match;
        boolean devPattern;
        boolean capPattern;
    }

    /** The outcome of one level's per-cell comparison. */
    static final class CellComparison {
        int rects;
        int diverged;
        int devPatterns;
        int capPatterns;
        final java.util.List<CellLine> flagged = new java.util.ArrayList<>();
    }

    /**
     * Compares every sprite rectangle of one level between the device readback and the capture
     * surface, which must share one extent. Rectangles follow the rect-hash census's convention
     * (index 0 is not a sprite; a rectangle is placed by rounding its UV rect into the level's
     * extent, and one that falls outside is not evaluated). A rectangle is flagged when its
     * device hash differs from its capture hash or either side is the missing pattern.
     */
    static CellComparison compareCells(ByteBuffer device, int width, int height,
                                       ByteBuffer capture, float[] rectTable, int atlasW, int atlasH) {
        CellComparison comparison = new CellComparison();
        int rectCount = rectTable.length / 4;
        for (int index = 1; index < rectCount; index++) {
            float minU = rectTable[index * 4];
            float minV = rectTable[index * 4 + 1];
            float sizeU = rectTable[index * 4 + 2];
            float sizeV = rectTable[index * 4 + 3];
            if (sizeU <= 0.0f || sizeV <= 0.0f) {
                continue;
            }
            int rx = Math.round(minU * width);
            int ry = Math.round(minV * height);
            int rw = Math.max(1, Math.round(sizeU * width));
            int rh = Math.max(1, Math.round(sizeV * height));
            if (rx < 0 || ry < 0 || rx + rw > width || ry + rh > height) {
                continue;
            }
            comparison.rects++;
            long devFnv = AtlasRectHashCensus.fnv1aRect(device, width, rx, ry, rw, rh);
            long capFnv = AtlasRectHashCensus.fnv1aRect(capture, width, rx, ry, rw, rh);
            boolean devPattern = AtlasRectHashCensus.isMissingPattern(device, width, rx, ry, rw, rh);
            boolean capPattern = AtlasRectHashCensus.isMissingPattern(capture, width, rx, ry, rw, rh);
            boolean match = devFnv == capFnv;
            if (!match) {
                comparison.diverged++;
            }
            if (devPattern) {
                comparison.devPatterns++;
            }
            if (capPattern) {
                comparison.capPatterns++;
            }
            if (!match || devPattern || capPattern) {
                if (comparison.flagged.size() < CELL_KEEP_CAP) {
                    CellLine cell = new CellLine();
                    cell.index = index;
                    cell.cellU = Math.round(minU * atlasW / 16.0f);
                    cell.cellV = Math.round(minV * atlasH / 16.0f);
                    cell.devFnv = devFnv;
                    cell.capFnv = capFnv;
                    cell.match = match;
                    cell.devPattern = devPattern;
                    cell.capPattern = capPattern;
                    comparison.flagged.add(cell);
                }
            }
        }
        return comparison;
    }

    /** {@return how many of the first {@code bytes} bytes are not zero}, the content-presence reading. */
    private static long nonZeroBytes(ByteBuffer pixels, long bytes) {
        ByteBuffer view = pixels.duplicate();
        long count = Math.min(bytes, view.remaining());
        long nonZero = 0;
        for (long i = 0; i < count; i++) {
            if (view.get() != 0) {
                nonZero++;
            }
        }
        return nonZero;
    }

    /**
     * Writes RGBA8 rows to a PNG, top row first, exactly as the pixels are laid out in memory -
     * the mirror dump's convention, so a device PNG and a capture PNG compare row for row.
     */
    private static void writePng(ByteBuffer pixels, int width, int height, java.io.File target) {
        try {
            target.getParentFile().mkdirs();
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height,
                    java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = ((y * width) + x) * 4;
                    if (offset + 3 >= pixels.capacity()) {
                        continue;
                    }
                    int r = pixels.get(offset) & 0xFF;
                    int g = pixels.get(offset + 1) & 0xFF;
                    int b = pixels.get(offset + 2) & 0xFF;
                    int a = pixels.get(offset + 3) & 0xFF;
                    image.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                }
            }
            javax.imageio.ImageIO.write(image, "png", target);
        } catch (Throwable ignored) {
            // Debug-only path: never let a dump failure affect rendering.
        }
    }
}
