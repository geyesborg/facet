package org.soutalab.facet.vulkan;

/**
 * The mirror-content dump: the diagnostic that writes what a mirrored texture actually holds to PNG files,
 * split out of {@link VulkanGlTexture} (#449).
 * <p>
 * Everything here is static and gated by {@code -Dfacet.vulkan.mirrorDump}: with the property unset every entry
 * point is a no-op, so the split changes no behaviour. The per-object readback paths stay on
 * {@link VulkanGlTexture}; this class owns the gate, the shared counters, the PNG writer and the pixel summary
 * they all go through.
 */
final class VulkanGlTextureDump {

    private static final int BYTES_PER_PIXEL = 4;

    /**
     * Where the mirror-content dump writes, or {@code null} when it is off.
     * <p>
     * The question this answers is "what does the shader actually sample", which the source-side dump cannot: the pixels a
     * readback handed over and the pixels that ended up in the device image are two different facts, and a black frame can
     * come from either. One PNG per upload per level, plus one line of numbers per upload, so a run's log alone says
     * whether the readback was empty and whether the image that received it was empty too.
     */
    static final String MIRROR_DUMP_DIR = System.getProperty("facet.vulkan.mirrorDump");
    /** GL names to dump; empty means every texture, which a per-frame light map would flood. */
    private static final String MIRROR_DUMP_IDS = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.vulkan.mirrorDumpIds", "");
    /** Parsed once: it was split on every dumped upload because the property is a comma list. */
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet MIRROR_DUMP_ID_SET = VulkanGlTexturePoison.parseIds(MIRROR_DUMP_IDS);
    /** Dumps written so far, so a long run cannot fill the disk with the same 16x16 light map. */
    private static long mirrorDumpsWritten;
    /** Distinct images dumped; the dump runs inside the frame, so its cost has to stay out of the fixture's timing. */
    private static final long MIRROR_DUMP_LIMIT = 40;
    /**
     * The largest image the dump writes as a PNG. The frame-sized textures the immediate path mirrors are megabytes
     * each and encode slowly enough to change the frame being measured, so their numbers are logged and their pixels
     * are not written; the atlas is a quarter of a megapixel and stays inside this.
     */
    static final int MAX_PIXELS = 300000;

    /**
     * Claims one of the bounded global dump slots for a per-object dump, so a long run cannot fill the disk.
     *
     * @return {@code true} when a slot was claimed; the per-object path gives up for this run when it was not
     */
    static boolean claimGlobalDumpSlot() {
        synchronized (VulkanGlTextureDump.class) {
            if (mirrorDumpsWritten >= MIRROR_DUMP_LIMIT) {
                return false;
            }
            mirrorDumpsWritten++;
            return true;
        }
    }

    /** {@return where the dump writes}, for the per-object paths that name their own files. */
    static String dumpDir() {
        return MIRROR_DUMP_DIR;
    }
    /**
     * Dumps a mirror's level 0 as RGBA8 to {@code MIRROR_DUMP_DIR}, under the same gate, limit and counter as the
     * announce/upload sites - for the mirrors those sites never see. The copy path fills its destination through
     * {@code VulkanTextureRegistry.announceFullPixels}, which reaches neither {@code dumpSourcePixels} nor the
     * device-side dump, so the panorama's 256x256 viewport (GL name 21) was the one mirror that could not be dumped
     * (measured: 411 PNGs written, none of them gl-21). Unit: RGBA8 pixels of the mirror's level 0. Limit: skipped
     * when {@code width*height > MAX_PIXELS}; one file per call, named {@code mirror-gl<id>-<W>x<H>-n<k>.png}
     * with the counter in the name so successive fills are kept apart. Off unless {@code -Dfacet.vulkan.mirrorDump}
     * is set; on the native-blit arm the host-side pixels can be stale, so this is evidence on the host arm only.
     */
    public static void dumpMirrorPixels(int glTextureId, java.nio.ByteBuffer rgba, int width, int height) {
        if (!wanted(glTextureId) || rgba == null || width <= 0 || height <= 0
                || (long) width * height > MAX_PIXELS) {
            return;
        }
        System.out.println("[Facet] FACET_SRC glTexture=" + glTextureId + " owned=true size=" + width + "x" + height
                + " " + pixelSummary(rgba, width, height));
        writePng(rgba, width, height, new java.io.File(MIRROR_DUMP_DIR,
                "mirror-gl" + glTextureId + "-" + width + "x" + height + "-n" + (mirrorDumpsWritten++) + ".png"));
    }

    /**
     * Dumps a whole image at any size under the same {@code -Dfacet.vulkan.mirrorDump} gate as the mirror dump, but
     * without its pixel cap: the image that has to be looked at to answer "is the frame the game built the frame that
     * is presented" is the frame image's own 1920x1080, which {@code MAX_PIXELS} (300000) refuses. Named
     * {@code stage-<label>-<W>x<H>.png}, the label being the caller's, so the file says which image it is rather than
     * which GL name happened to be bound to it. Unit: RGBA8 pixels; limit: none beyond the gate, so callers bound
     * their own calls (one dump per run at the copy site).
     * <p>
     * <b>Orientation:</b> the rows are the image's own, which for every image this renderer owns means row 0 is the
     * picture's <em>bottom</em> - GL texture order, with the present doing the one flip. A viewer that puts row 0 at
     * the top therefore shows any dump of one upside down, and an upside-down logo reads as mirrored text: that
     * misreading produced two "defects" that did not exist. Use {@link #dumpStageImageAsPicture} when a human is going
     * to look at the file.
     */
    public static void dumpStageImage(String label, java.nio.ByteBuffer rgba, int width, int height) {
        if (!configured() || rgba == null || width <= 0 || height <= 0) {
            return;
        }
        writePng(rgba, width, height, new java.io.File(MIRROR_DUMP_DIR,
                "stage-" + label + "-" + width + "x" + height + ".png"));
    }

    /**
     * The same pixels as {@link #dumpStageImage}, written in picture order instead of image order.
     * <p>
     * Every image this renderer owns is in GL texture order - row 0 is the picture's <em>bottom</em>, and the present
     * flips once - so a dump of one is upside down in any viewer that puts row 0 at the top. Measured: an upside-down
     * Mojang logo reads as mirrored text, and two rounds were spent on a "horizontally mirrored logo" and a "panorama
     * tile in the top-left corner" that do not exist in the picture; flipped, the logo is upright and the tile is
     * bottom-left, exactly where {@code glViewport(0,0,256,256)} puts it. This variant writes the rows in the order a
     * viewer draws them, so the two readings cannot be confused again. Label the file so the orientation is in its
     * name; only the callers that need a picture for a human should pay for the copy.
     */
    public static void dumpStageImageAsPicture(String label, java.nio.ByteBuffer rgba, int width, int height) {
        if (!configured() || rgba == null || width <= 0 || height <= 0) {
            return;
        }
        java.nio.ByteBuffer flipped = org.lwjgl.system.MemoryUtil.memAlloc(width * height * 4);
        try {
            for (int row = 0; row < height; row++) {
                long source = (long) row * width * 4L;
                long target = (long) (height - 1 - row) * width * 4L;
                for (int column = 0; column < width * 4; column++) {
                    flipped.put((int) (target + column), rgba.get((int) (source + column)));
                }
            }
            writePng(flipped, width, height, new java.io.File(MIRROR_DUMP_DIR,
                    "stage-" + label + "-" + width + "x" + height + ".png"));
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(flipped);
        }
    }

    /** {@return whether the bounded mirror dump was asked for at all}, so a caller can skip building the pixels. */
    public static boolean configured() {
        return MIRROR_DUMP_DIR != null && !MIRROR_DUMP_DIR.isEmpty();
    }

    /** {@return whether this GL name is one the dump was asked for}, so a per-frame light map cannot flood the log. */
    static boolean wanted(int glTextureId) {
        if (MIRROR_DUMP_DIR == null || MIRROR_DUMP_DIR.isEmpty()) {
            return false;
        }
        if (MIRROR_DUMP_IDS.isEmpty() || glTextureId < 0) {
            // A negative id is a caller that has no GL name to give (the announcement and patch paths); those are the
            // directly held textures, which is exactly where a black light map would come from.
            return true;
        }
        return MIRROR_DUMP_ID_SET.contains(glTextureId);
    }

    /**
     * Writes one line of numbers describing a pixel buffer: how much of it is not zero, the byte sum and the extremes.
     * <p>
     * The count of non-zero bytes is the fact a black frame is made of: a readback of an all-zero surface and an image
     * that received one both report zero here, and a texture of real content cannot. The byte sum distinguishes
     * "black" from "empty" when alpha is the only non-zero channel, which is exactly the difference between a mirror a
     * shader draws as transparent and one it draws as black.
     */
    static String pixelSummary(java.nio.ByteBuffer pixels, int width, int height) {
        long nonZero = 0;
        long sum = 0;
        int min = 255;
        int max = 0;
        long count = Math.min((long) width * height * BYTES_PER_PIXEL, pixels.capacity());
        for (int i = 0; i < count; i++) {
            int value = pixels.get(i) & 0xFF;
            if (value != 0) {
                nonZero++;
            }
            sum += value;
            if (value < min) {
                min = value;
            }
            if (value > max) {
                max = value;
            }
        }
        return "bytes=" + count + " nonZero=" + nonZero + " sum=" + sum + " min=" + min + " max=" + max;
    }

    /**
     * Writes RGBA8 rows to a PNG, top row first, exactly as the pixels are laid out in memory.
     * <p>
     * No vertical flip: the source dump and the device dump have to be comparable row for row, and a flip here would
     * silently apply to one of them only.
     */
    static void writePng(java.nio.ByteBuffer pixels, int width, int height, java.io.File target) {
        try {
            target.getParentFile().mkdirs();
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height,
                    java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = ((y * width) + x) * BYTES_PER_PIXEL;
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
