package org.soutalab.facet.vulkan;

/**
 * Which per-page font textures live inside the current facet font atlas, and where (QUEUE 631).
 * <p>
 * The atlas is built and published on the game side ({@code FacetFontAtlas} in forge122), which is also the side
 * that knows the page textures' GL names; the run keying that can use the mapping lives here, in {@link FontBatch}.
 * This registry is the meeting point: the game side registers a {@link FontAtlasRemap} per page texture whenever an
 * atlas is (re)built, and the backend's font state view answers {@code FontBatch.FontRunState.atlasRemap} from it.
 * <p>
 * A registration is only honoured while its atlas is the current one. An atlas rebuild deletes the old GL texture
 * and publishes a new name; a page entry left pointing at the dead name must go inert rather than key a run by a
 * texture that no longer holds the atlas, so {@link #remapFor} compares against the current atlas texture,
 * which the game side moves (and {@link #invalidate()} zeroes when a build fails). The name comparison alone is
 * not enough: GL names are recycled, so a later build can publish the very name an earlier build used, and an
 * entry the earlier build registered for a page the later build does not have would then pass the comparison as
 * if it described the current atlas. {@link #setCurrentAtlas} therefore drops every registration that does not
 * name the atlas it installs; the game side registers the new build's pages immediately after moving the gate,
 * so nothing live is lost.
 * <p>
 * Static because the game side registers from static atlas code that holds no backend instance; the render thread
 * is the only writer in practice. The ask side is per glyph: {@code FontBatch} asks {@link #remapFor} for every
 * textured glyph segment it appends, so the registrations live in an immutable primitive snapshot - the current
 * atlas name and an open-addressing int table in one object, published through a volatile field - and the ask is
 * a lock-free probe that boxes nothing. Writers are serialised and rebuild the snapshot on the cold
 * register/rebuild path; a reader sees either the whole old generation or the whole new one, never a gate that
 * has moved over a table that has not. Page names are positive by the registration guard, so 0 is the table's
 * empty slot.
 */
public final class FontAtlasRegistry {

    private FontAtlasRegistry() {
    }

    /** One published generation: the atlas registrations describe, and the page table describing it. */
    private static final class Snapshot {
        final int atlasTexture;
        final int[] pageTextures;
        final FontAtlasRemap[] remaps;
        final int size;

        Snapshot(int atlasTexture, int[] pageTextures, FontAtlasRemap[] remaps, int size) {
            this.atlasTexture = atlasTexture;
            this.pageTextures = pageTextures;
            this.remaps = remaps;
            this.size = size;
        }
    }

    private static final Snapshot EMPTY = new Snapshot(0, new int[0], new FontAtlasRemap[0], 0);

    private static volatile Snapshot snapshot = EMPTY;

    /**
     * Names {@code atlasTexture} as the atlas the registrations describe. Called on every atlas (re)build,
     * before that build's pages are registered. Registrations naming any other atlas are dropped: they belong
     * to an earlier build, and keeping them would let one resurface if a later build reuses the earlier name.
     */
    public static synchronized void setCurrentAtlas(int atlasTexture) {
        Snapshot old = snapshot;
        int[] pages = new int[old.size];
        FontAtlasRemap[] remaps = new FontAtlasRemap[old.size];
        int kept = 0;
        for (int i = 0; i < old.pageTextures.length; i++) {
            FontAtlasRemap remap = old.remaps[i];
            if (remap != null && remap.atlasTexture == atlasTexture) {
                pages[kept] = old.pageTextures[i];
                remaps[kept] = remap;
                kept++;
            }
        }
        snapshot = build(atlasTexture, pages, remaps, kept);
    }

    /**
     * Registers (or replaces) the atlas rectangle for one page texture's GL name. A remap naming
     * the page itself as its atlas is refused and stores nothing: a page cannot live inside
     * itself, {@link #remapFor} never answers for the atlas texture, and storing it would only
     * evict the page's live registration with one that can never resolve.
     */
    public static synchronized void register(int pageTexture, FontAtlasRemap remap) {
        if (pageTexture <= 0 || remap == null || remap.atlasTexture <= 0
                || remap.atlasTexture == pageTexture) {
            return;
        }
        Snapshot old = snapshot;
        int[] pages = new int[old.size + 1];
        FontAtlasRemap[] remaps = new FontAtlasRemap[old.size + 1];
        int kept = 0;
        for (int i = 0; i < old.pageTextures.length; i++) {
            if (old.remaps[i] != null && old.pageTextures[i] != pageTexture) {
                pages[kept] = old.pageTextures[i];
                remaps[kept] = old.remaps[i];
                kept++;
            }
        }
        pages[kept] = pageTexture;
        remaps[kept] = remap;
        snapshot = build(old.atlasTexture, pages, remaps, kept + 1);
    }

    /** Drops every registration: the atlas build failed, so no page may be keyed into it. */
    public static synchronized void invalidate() {
        snapshot = EMPTY;
    }

    /**
     * {@return the remap for {@code texture} when it is a registered page of the current atlas, else {@code null}}.
     * The atlas texture itself is not a key, so a segment already bound with it answers null and keeps its UVs.
     */
    public static FontAtlasRemap remapFor(int texture) {
        Snapshot current = snapshot;
        int atlas = current.atlasTexture;
        if (atlas == 0 || texture <= 0 || texture == atlas) {
            return null;
        }
        int[] pages = current.pageTextures;
        int mask = pages.length - 1;
        int slot = spread(texture) & mask;
        while (true) {
            int page = pages[slot];
            if (page == 0) {
                return null;
            }
            if (page == texture) {
                FontAtlasRemap remap = current.remaps[slot];
                return remap.atlasTexture == atlas ? remap : null;
            }
            slot = (slot + 1) & mask;
        }
    }

    /** Builds a snapshot table at most half full, so every probe reaches an empty slot. */
    private static Snapshot build(int atlasTexture, int[] pages, FontAtlasRemap[] remaps, int size) {
        int capacity = 4;
        while (capacity < size * 2) {
            capacity <<= 1;
        }
        int[] tablePages = new int[capacity];
        FontAtlasRemap[] tableRemaps = new FontAtlasRemap[capacity];
        int mask = capacity - 1;
        for (int i = 0; i < size; i++) {
            int slot = spread(pages[i]) & mask;
            while (tablePages[slot] != 0) {
                slot = (slot + 1) & mask;
            }
            tablePages[slot] = pages[i];
            tableRemaps[slot] = remaps[i];
        }
        return new Snapshot(atlasTexture, tablePages, tableRemaps, size);
    }

    private static int spread(int pageTexture) {
        int hash = pageTexture * 0x9E3779B1;
        return hash ^ (hash >>> 16);
    }
}
