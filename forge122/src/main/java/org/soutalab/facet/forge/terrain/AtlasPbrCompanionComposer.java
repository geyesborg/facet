package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.io.IOUtils;
import org.soutalab.facet.shader.texture.AtlasPbrCompanionSource;
import org.soutalab.facet.shader.texture.PBRType;
import org.soutalab.facet.shader.texture.format.TextureFormat;
import org.soutalab.facet.shader.texture.mipmap.ChannelMipmapGenerator;
import org.soutalab.facet.shader.texture.mipmap.CustomMipmapGenerator;
import org.soutalab.facet.shader.texture.mipmap.LinearBlendFunction;
import org.soutalab.facet.shader.texture.mipmap.PixelImage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Composes the block atlas's PBR companions ({@code _n} / {@code _s}) at stitch time and
 * offers them to {@link AtlasPbrCompanionSource}: for every sprite of the freshly stitched
 * atlas, the companion resource the resource packs carry beside the sprite's own texture
 * ({@code textures/blocks/stone.png} &rarr; {@code stone_n.png} / {@code stone_s.png}) is
 * decoded, scaled to the sprite's slot and drawn into a canvas of the atlas's own extent,
 * per mip level, so the backend can upload the pair as the atlas mirror's companions and
 * the pack environment can answer {@code normals} / {@code specular} with real data.
 * <p>
 * The composition rules are the game's and the pack format's own, not new inventions:
 * <ul>
 *   <li>a sprite with no companion samples exactly what it sampled before any supply
 *   existed - the canvas is pre-filled with the executor's own constant defaults (flat
 *   normal {@code (128, 128, 255, 255)}, zero specular), so the fallback becomes
 *   per-sprite rather than global and a companion-less sprite is indistinguishable from
 *   the old global supply;</li>
 *   <li>mip levels are generated per sprite with the LabPBR generators the texture model
 *   already carries (discrete channel selection for specular, plain averaging for
 *   normals) and placed by Minecraft's own upload rule ({@code origin >> level},
 *   {@code size >> level}), never by averaging the whole canvas across sprite borders;</li>
 *   <li>an animated companion contributes its first frame only - the base atlas's
 *   animation rewrites its region per tick and no companion follows it (recorded as a
 *   remainder in the lane record, not silently claimed).</li>
 * </ul>
 * Composition is a pure function of the sprite rectangles and a pixel source, so the
 * engine is testable without the game; only {@link #composeAndOffer} and the resource
 * read behind it touch Minecraft types.
 */
public final class AtlasPbrCompanionComposer {

    /** One sprite's rectangle in the stitched atlas, in level-0 pixels. */
    public record SpriteRect(String iconName, int originX, int originY, int width, int height) {
    }

    /**
     * The pixels of one sprite's companion: ABGR ints (the {@link PixelImage} packing) at
     * exactly the sprite's slot size, or {@code null} when the sprite carries no such
     * companion.
     */
    @FunctionalInterface
    public interface CompanionSource {
        int[] pixels(String iconName, PBRType type, int width, int height);
    }

    /** One companion kind's composed canvases: per-level RGBA8 bytes plus the data census. */
    public record ComposedCompanion(byte[][] levels, int spritesWithData) {
    }

    /** The flat-normal fill, in ABGR: the executor's own constant texel (128, 128, 255, 255). */
    private static final int FLAT_NORMAL_ABGR = 0xFFFF8080;

    private AtlasPbrCompanionComposer() {
    }

    /** The fill a companion-less sprite samples: the executor's constant for the kind. */
    static int fillAbgr(PBRType type) {
        return type == PBRType.NORMAL ? FLAT_NORMAL_ABGR : 0x00000000;
    }

    /**
     * The mip generator of one companion kind: the LabPBR format's own generator where it
     * defines one (specular's discrete channels), plain per-channel averaging where the
     * format defines none (normals are linearly interpolable by the format's own rule).
     */
    static CustomMipmapGenerator generatorFor(PBRType type) {
        TextureFormat labPbr = TextureFormat.Registry.INSTANCE.create("lab-pbr", null);
        CustomMipmapGenerator generator = labPbr == null ? null : labPbr.getMipmapGenerator(type);
        if (generator != null) {
            return generator;
        }
        return new ChannelMipmapGenerator(LinearBlendFunction.INSTANCE, LinearBlendFunction.INSTANCE,
                LinearBlendFunction.INSTANCE, LinearBlendFunction.INSTANCE);
    }

    /**
     * Composes one companion kind's canvases over the whole atlas.
     *
     * @param atlasWidth  the stitched atlas's level-0 extent
     * @param atlasHeight the stitched atlas's level-0 extent
     * @param mipLevels   the atlas's own mip level count (the game's setting): levels
     *                    {@code 0..mipLevels} are composed, further capped by the canvas
     *                    extents themselves
     * @param sprites     every sprite of the atlas, with its stitched rectangle
     * @param type        which companion kind to compose
     * @param source      where companion pixels come from
     * @return the per-level RGBA8 canvases and how many sprites carried real data
     */
    public static ComposedCompanion compose(int atlasWidth, int atlasHeight, int mipLevels,
                                            List<SpriteRect> sprites, PBRType type,
                                            CompanionSource source) {
        int depth = 0;
        while (depth <= mipLevels && (atlasWidth >> depth) > 0 && (atlasHeight >> depth) > 0) {
            depth++;
        }
        int fill = fillAbgr(type);
        int[][] canvases = new int[depth][];
        for (int level = 0; level < depth; level++) {
            canvases[level] = new int[(atlasWidth >> level) * (atlasHeight >> level)];
            Arrays.fill(canvases[level], fill);
        }
        CustomMipmapGenerator generator = generatorFor(type);
        int withData = 0;
        for (SpriteRect sprite : sprites) {
            int width = sprite.width();
            int height = sprite.height();
            if (width <= 0 || height <= 0) {
                continue;
            }
            int[] pixels = source.pixels(sprite.iconName(), type, width, height);
            if (pixels == null || pixels.length != width * height) {
                continue;
            }
            withData++;
            PixelImage image = new PixelImage(width, height, false);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    image.setPixelRGBA(x, y, pixels[y * width + x]);
                }
            }
            // The deepest level this sprite's own extents survive, by the same break rule
            // Minecraft's upload uses: a level whose scaled extent reaches zero is not
            // produced, and the canvas keeps the fill there.
            int spriteDepth = Math.min(mipLevels,
                    Math.min(floorLog2(width), floorLog2(height)));
            PixelImage[] levels = generator.generateMipLevels(image, spriteDepth);
            for (int level = 0; level < depth && level <= spriteDepth; level++) {
                blit(canvases[level], atlasWidth >> level, atlasHeight >> level,
                        levels[level], sprite.originX() >> level, sprite.originY() >> level);
            }
        }
        byte[][] rgbaLevels = new byte[depth][];
        for (int level = 0; level < depth; level++) {
            rgbaLevels[level] = abgrToRgbaBytes(canvases[level]);
        }
        return new ComposedCompanion(rgbaLevels, withData);
    }

    /** Draws one sprite level into a canvas at its shifted origin, clipped to the canvas. */
    private static void blit(int[] canvas, int canvasWidth, int canvasHeight,
                             PixelImage image, int originX, int originY) {
        int copyWidth = Math.min(image.getWidth(), canvasWidth - originX);
        int copyHeight = Math.min(image.getHeight(), canvasHeight - originY);
        for (int y = 0; y < copyHeight; y++) {
            for (int x = 0; x < copyWidth; x++) {
                canvas[(originY + y) * canvasWidth + originX + x] = image.getPixelRGBA(x, y);
            }
        }
    }

    /** The largest {@code e} with {@code (value >> e) >= 1}; {@code value} must be positive. */
    private static int floorLog2(int value) {
        return 31 - Integer.numberOfLeadingZeros(value);
    }

    /** ABGR ints to the RGBA8 byte order every Vulkan upload here takes. */
    static byte[] abgrToRgbaBytes(int[] abgr) {
        byte[] rgba = new byte[abgr.length * 4];
        for (int i = 0; i < abgr.length; i++) {
            int pixel = abgr[i];
            rgba[i * 4] = (byte) (pixel & 0xFF);
            rgba[i * 4 + 1] = (byte) ((pixel >> 8) & 0xFF);
            rgba[i * 4 + 2] = (byte) ((pixel >> 16) & 0xFF);
            rgba[i * 4 + 3] = (byte) ((pixel >>> 24) & 0xFF);
        }
        return rgba;
    }

    /** ARGB ints (the {@code BufferedImage.getRGB} packing) to ABGR ints. */
    static int[] argbToAbgr(int[] argb) {
        int[] abgr = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int pixel = argb[i];
            abgr[i] = (pixel & 0xFF00FF00) | ((pixel >> 16) & 0xFF) | ((pixel & 0xFF) << 16);
        }
        return abgr;
    }

    /**
     * Bilinear scaling of an ABGR field, centre-aligned: a destination texel samples the
     * source at its own centre, so an equal-size scale is the identity and a 2:1 downscale
     * is the mean of the covered 2x2 block. Channels are interpolated independently - the
     * same treatment the format's own averaging gives normal data.
     */
    static int[] scaleBilinear(int[] src, int srcWidth, int srcHeight, int dstWidth, int dstHeight) {
        if (srcWidth == dstWidth && srcHeight == dstHeight) {
            return src;
        }
        int[] dst = new int[dstWidth * dstHeight];
        for (int y = 0; y < dstHeight; y++) {
            double srcY = clamp((y + 0.5) * srcHeight / dstHeight - 0.5, 0.0, srcHeight - 1.0);
            int y0 = (int) Math.floor(srcY);
            int y1 = Math.min(y0 + 1, srcHeight - 1);
            double fy = srcY - y0;
            for (int x = 0; x < dstWidth; x++) {
                double srcX = clamp((x + 0.5) * srcWidth / dstWidth - 0.5, 0.0, srcWidth - 1.0);
                int x0 = (int) Math.floor(srcX);
                int x1 = Math.min(x0 + 1, srcWidth - 1);
                double fx = srcX - x0;
                int c00 = src[y0 * srcWidth + x0];
                int c10 = src[y0 * srcWidth + x1];
                int c01 = src[y1 * srcWidth + x0];
                int c11 = src[y1 * srcWidth + x1];
                int pixel = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    double value = ((c00 >> shift) & 0xFF) * (1 - fx) * (1 - fy)
                            + ((c10 >> shift) & 0xFF) * fx * (1 - fy)
                            + ((c01 >> shift) & 0xFF) * (1 - fx) * fy
                            + ((c11 >> shift) & 0xFF) * fx * fy;
                    pixel |= (int) Math.round(value) << shift;
                }
                dst[y * dstWidth + x] = pixel;
            }
        }
        return dst;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------------ game side

    /**
     * The stitch-time entry: composes both companion kinds for the atlas that just
     * stitched and offers them under the atlas's own GL name. Called for the block atlas
     * only, on the render thread, at the stitch's return - the moment the sprite
     * rectangles are final and the resource manager of this load is in hand.
     */
    public static void composeAndOffer(int atlasTextureId, Iterable<TextureAtlasSprite> sprites,
                                       IResourceManager resourceManager, String basePath,
                                       int atlasWidth, int atlasHeight, int mipLevels) {
        List<SpriteRect> rects = new ArrayList<>();
        for (TextureAtlasSprite sprite : sprites) {
            rects.add(new SpriteRect(sprite.getIconName(), sprite.getOriginX(), sprite.getOriginY(),
                    sprite.getIconWidth(), sprite.getIconHeight()));
        }
        CompanionSource source = (iconName, type, width, height) ->
                loadCompanionPixels(resourceManager, basePath, iconName, type, width, height);
        ComposedCompanion normals = compose(atlasWidth, atlasHeight, mipLevels, rects,
                PBRType.NORMAL, source);
        ComposedCompanion specular = compose(atlasWidth, atlasHeight, mipLevels, rects,
                PBRType.SPECULAR, source);
        AtlasPbrCompanionSource.offer(atlasTextureId, atlasWidth, atlasHeight,
                normals.spritesWithData() > 0 ? normals.levels() : null, normals.spritesWithData(),
                specular.spritesWithData() > 0 ? specular.levels() : null, specular.spritesWithData());
    }

    /**
     * One sprite's companion pixels from the resource manager: the resource beside the
     * sprite's own texture, with the companion suffix the {@link PBRType} carries. The
     * first frame of an animated companion is taken (the frame height follows the
     * sprite's own aspect, as the game's frame split does); the frame is scaled to the
     * sprite's slot when the pack authored it at another resolution. Absence is the
     * ordinary answer for most sprites - it is reported as {@code null}, never an error.
     */
    private static int[] loadCompanionPixels(IResourceManager resourceManager, String basePath,
                                             String iconName, PBRType type,
                                             int targetWidth, int targetHeight) {
        ResourceLocation icon = new ResourceLocation(iconName);
        String fileLocation = String.format("%s/%s%s", basePath, icon.getPath(), ".png");
        ResourceLocation location = new ResourceLocation(icon.getNamespace(),
                type.appendToFileLocation(fileLocation));
        BufferedImage image;
        IResource resource = null;
        try {
            resource = resourceManager.getResource(location);
            image = ImageIO.read(resource.getInputStream());
        } catch (IOException | RuntimeException failure) {
            return null;
        } finally {
            IOUtils.closeQuietly((Closeable) resource);
        }
        if (image == null) {
            return null;
        }
        int pngWidth = image.getWidth();
        int pngHeight = image.getHeight();
        // An animated companion stacks its frames vertically; the frame height follows
        // from the sprite's aspect. A height that does not split evenly is authored as a
        // single frame and is taken whole.
        int frameHeight = pngWidth * targetHeight / targetWidth;
        if (frameHeight <= 0 || pngHeight % frameHeight != 0) {
            frameHeight = pngHeight;
        }
        int[] argb = image.getRGB(0, 0, pngWidth, frameHeight, null, 0, pngWidth);
        int[] abgr = argbToAbgr(argb);
        if (pngWidth == targetWidth && frameHeight == targetHeight) {
            return abgr;
        }
        return scaleBilinear(abgr, pngWidth, frameHeight, targetWidth, targetHeight);
    }
}
