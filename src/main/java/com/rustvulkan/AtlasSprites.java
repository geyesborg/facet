package com.rustvulkan;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collection;

import com.rustvulkan.mixin.TextureAtlasSpriteAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;

/** Atlas sprite strips snapshotted at the end of `TextureMap.loadTextureAtlas`
 * — before {@code ModelBakery} frees static sprites' frame data — and shipped
 * as TAG_ATLAS_SPRITE records ahead of the layout. Every sprite that stashes
 * skips the file-decode path in Rust entirely: the compose becomes a paste of
 * exactly the pixels vanilla uploaded, custom sprite classes included.
 * Sprites that never stashed fall back to the live-data/readback emit for
 * custom classes and missing files. */
final class AtlasSprites {
    /** Frames beyond this (or strips over the record limit) ship frame 0 only. */
    private static final int MAX_STRIP_BYTES = 1 << 20;

    /** One sprite's strip + animation spec, captured while framesTextureData
     * still lives. */
    private record Strip(int width, int height, int frames, int frameTime, int interpolate,
            int[] entries, byte[] rgba) {
    }

    /** Per-atlas (GL name) stash: strips and which of them already shipped. */
    private record Stash(java.util.Map<String, Strip> strips, java.util.Set<String> sent) {
        Stash() {
            this(new java.util.HashMap<>(), new java.util.HashSet<>());
        }
    }

    private static final java.util.Map<Integer, Stash> STASHES = new java.util.HashMap<>();

    /** Snapshot every uploaded sprite's pixels — called at `loadTextureAtlas`
     * return, the last point all `framesTextureData` is guaranteed live. */
    static void stash(int glId, java.util.Map<?, ?> sprites) {
        Stash stash = new Stash();
        for (Object value : sprites.values()) {
            TextureAtlasSprite sprite = (TextureAtlasSprite) value;
            int width = sprite.getIconWidth();
            int height = sprite.getIconHeight();
            if (width <= 0 || height <= 0 || (long) width * height * 4 > MAX_STRIP_BYTES) {
                continue;
            }
            int frames = sprite.getFrameCount();
            AnimationMetadataSection animation = animationOf(sprite, 2);
            boolean animated = animation != null && frames > 1
                    && (long) width * height * 4 * frames <= MAX_STRIP_BYTES;
            byte[] rgba = stripRgba(sprite, animated ? frames : 1);
            if (rgba == null) {
                continue;
            }
            int entries = animated ? animation.getFrameCount() : 0;
            int[] entryData = new int[entries * 2];
            for (int i = 0; i < entries; i++) {
                entryData[i * 2] = animation.getFrameIndex(i);
                entryData[i * 2 + 1] = Math.max(animation.getFrameTimeSingle(i), 1);
            }
            stash.strips.put(sprite.getIconName(), new Strip(width, height,
                    animated ? frames : 1, animated ? Math.max(animation.getFrameTime(), 1) : 1,
                    animated && animation.isInterpolate() ? 1 : 0, entryData, rgba));
        }
        STASHES.put(glId, stash);
        RustVulkanMod.LOGGER.info("Atlas gl={}: {} sprite strips stashed at stitch", glId, stash.strips.size());
    }

    /** Renderer-side caches reset — the next emit resends every strip. */
    static void resetSent() {
        for (Stash stash : STASHES.values()) {
            stash.sent.clear();
        }
    }

    /** Level-0 RGBA for `stripFrames` frames, or null when the frame data is
     * short/absent (the caller's readback fallback covers it). */
    private static byte[] stripRgba(TextureAtlasSprite sprite, int stripFrames) {
        int width = sprite.getIconWidth();
        int height = sprite.getIconHeight();
        byte[] rgba = new byte[width * height * 4 * stripFrames];
        for (int f = 0; f < stripFrames; f++) {
            int[] argb = sprite.getFrameTextureData(f)[0];
            if (argb.length < width * height) {
                return null;
            }
            int at = f * width * height * 4;
            for (int i = 0; i < width * height; i++) {
                int pixel = argb[i];
                rgba[at++] = (byte) (pixel >> 16);
                rgba[at++] = (byte) (pixel >> 8);
                rgba[at++] = (byte) pixel;
                rgba[at++] = (byte) (pixel >>> 24);
            }
        }
        return rgba;
    }

    private AtlasSprites() {
    }

    /** Emits a record per sprite with pixels to ship: every stashed sprite
     * (the normal case — the whole table) plus the legacy generated/missing
     * fallbacks for sprites that never stashed. False when the feed lacks
     * room — the caller retries on the next bind and the sent-set keeps the
     * retry to only the remainder. The atlas must be the bound texture. */
    static boolean emit(FeedBuffer feed, int glId, Collection<?> sprites, int atlasWidth, int atlasHeight) {
        IResourceManager resources = Minecraft.getMinecraft().getResourceManager();
        Stash stash = STASHES.get(glId);
        ByteBuffer atlas = null;
        int sent = 0, readBack = 0;
        java.util.List<String> invisible = new java.util.ArrayList<>();
        for (Object value : sprites) {
            TextureAtlasSprite sprite = (TextureAtlasSprite) value;
            String iconName = sprite.getIconName();
            Strip stashed = stash == null ? null : stash.strips.get(iconName);
            if (stashed != null) {
                if (!stash.sent.add(iconName)) {
                    continue;
                }
                byte[] name = iconName.getBytes(StandardCharsets.UTF_8);
                int entries = stashed.entries.length / 2;
                long bytes = 4 + 4 + name.length + 24 + 8L * entries + stashed.rgba.length;
                if (feed.headroom() < bytes + 64) {
                    return false;
                }
                feed.begin(FeedBuffer.TAG_ATLAS_SPRITE, bytes).putString(name)
                        .putInt(stashed.width).putInt(stashed.height).putInt(stashed.frames)
                        .putInt(stashed.frameTime).putInt(stashed.interpolate).putInt(entries);
                for (int i = 0; i < entries; i++) {
                    feed.putInt(stashed.entries[i * 2]).putInt(stashed.entries[i * 2 + 1]);
                }
                feed.putBytes(stashed.rgba);
                sent++;
                continue;
            }
            if (!generated(sprite, resources)) {
                // A plain file-backed sprite Rust composes from the shipped
                // store — make sure its PNG (+ .mcmeta) is on the wire.
                ResourceLocation name = new ResourceLocation(iconName);
                RustVulkanMod.ensureAssetFile("assets/" + name.getNamespace()
                        + "/textures/" + name.getPath() + ".png");
                continue;
            }
            int width = sprite.getIconWidth();
            int height = sprite.getIconHeight();
            if (width <= 0 || height <= 0 || (long) width * height * 4 > MAX_STRIP_BYTES) {
                continue;
            }
            int frames = sprite.getFrameCount();
            AnimationMetadataSection animation = animationOf(sprite, 2);
            boolean animated = animation != null && frames > 1
                    && (long) width * height * 4 * frames <= MAX_STRIP_BYTES;
            int stripFrames = animated ? frames : 1;
            byte[] rgba = frames > 0 ? stripRgba(sprite, stripFrames) : null;
            if (rgba == null) {
                // Static sprites drop their pixels after the upload: the
                // stitched atlas is the only copy left.
                int x = sprite.getOriginX();
                int y = sprite.getOriginY();
                if (x < 0 || y < 0 || x + width > atlasWidth || y + height > atlasHeight) {
                    continue;
                }
                if (atlas == null) {
                    atlas = EntityTextures.readBoundLevel0(atlasWidth, atlasHeight);
                }
                readBack++;
                rgba = new byte[width * height * 4];
                for (int row = 0; row < height; row++) {
                    atlas.get(((y + row) * atlasWidth + x) * 4, rgba, row * width * 4, width * 4);
                }
            }
            byte[] name = iconName.getBytes(StandardCharsets.UTF_8);
            int entries = animated ? animation.getFrameCount() : 0;
            long bytes = 4 + 4 + name.length + 24 + 8L * entries + rgba.length;
            if (feed.headroom() < bytes + 64) {
                return false;
            }
            feed.begin(FeedBuffer.TAG_ATLAS_SPRITE, bytes).putString(name)
                    .putInt(width).putInt(height).putInt(stripFrames)
                    .putInt(animated ? Math.max(animation.getFrameTime(), 1) : 1)
                    .putInt(animated && animation.isInterpolate() ? 1 : 0).putInt(entries);
            for (int i = 0; i < entries; i++) {
                feed.putInt(animation.getFrameIndex(i)).putInt(Math.max(animation.getFrameTimeSingle(i), 1));
            }
            feed.putBytes(rgba);
            sent++;
            boolean visible = false;
            for (int i = 3; i < width * height * 4 && !visible; i += 4) {
                visible = rgba[i] != 0;
            }
            if (!visible) {
                invisible.add(iconName);
            }
        }
        if (sent > 0) {
            RustVulkanMod.LOGGER.info("Atlas: {} sprites sent as pixels ({} read back from the stitched atlas)",
                    sent, readBack);
        }
        if (!invisible.isEmpty()) {
            RustVulkanMod.LOGGER.warn("Atlas: {} sent sprites are fully transparent: {}", invisible.size(),
                    invisible.subList(0, Math.min(invisible.size(), 12)));
        }
        return true;
    }

    /** The sprite's animation schedule — its own, or (for wrapper sprites that
     * delegate to an inner sprite, which keep none themselves) the wrapped one's. */
    private static AnimationMetadataSection animationOf(TextureAtlasSprite sprite, int depth) {
        AnimationMetadataSection own = ((TextureAtlasSpriteAccessor) sprite).rvAnimationMetadata();
        if (own != null || depth == 0) {
            return own;
        }
        for (Class<?> type = sprite.getClass(); type != null && type != TextureAtlasSprite.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        || !TextureAtlasSprite.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    if (field.get(sprite) instanceof TextureAtlasSprite inner && inner != sprite) {
                        AnimationMetadataSection wrapped = animationOf(inner, depth - 1);
                        if (wrapped != null) {
                            return wrapped;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException inaccessible) {
                    // Not readable: treat the sprite as static.
                }
            }
        }
        return null;
    }

    /** A sprite Rust can't load by name: any custom sprite class (its pixels
     * may differ from the file even when one exists), or no file at all. */
    private static boolean generated(TextureAtlasSprite sprite, IResourceManager resources) {
        if (sprite.getClass() != TextureAtlasSprite.class) {
            return true;
        }
        ResourceLocation name = new ResourceLocation(sprite.getIconName());
        try (IResource file = resources.getResource(
                new ResourceLocation(name.getNamespace(), "textures/" + name.getPath() + ".png"))) {
            return false;
        } catch (IOException | RuntimeException missing) {
            return true;
        }
    }
}
