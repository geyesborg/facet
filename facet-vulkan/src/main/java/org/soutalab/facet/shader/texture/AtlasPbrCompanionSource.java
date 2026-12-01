/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (MC/GLSM-free).
 */
package org.soutalab.facet.shader.texture;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Where the block atlas's PBR companions ({@code normals} / {@code specular}) wait between
 * their composition and their upload: the game side composes the two companion canvases at
 * atlas stitch time - the one moment the sprite list, the sprite rectangles and the resource
 * manager are all in hand - and offers them here; the backend takes the offer at the atlas
 * mirror's own establishment seat and uploads the levels into the textures the pack frame
 * environment then answers the two names with.
 * <p>
 * The offer is keyed to the atlas it was composed from (its GL texture name and extent):
 * companions are a per-atlas layout, so an offer composed for one stitch must never be
 * sampled as another atlas's companions. An offer whose every sprite lacked one companion
 * kind carries {@code null} levels for that kind - the seat for that name stays empty and
 * the executor's constant default answers it, exactly as it did before any supply existed.
 * An offer is published for every stitch of the block atlas, including one that found no
 * companions at all: a resource reload that removes a PBR pack must retire the previous
 * stitch's supply, and the empty offer is what retires it.
 * <p>
 * Levels are the composer's own per-sprite mip chain (levels {@code 0..depth-1}, RGBA8,
 * tightly packed rows), composed with the LabPBR mip semantics the texture model already
 * carries - never a whole-atlas average, which would bleed one sprite's material into its
 * neighbours' levels exactly as it would for colour.
 */
public final class AtlasPbrCompanionSource {

    /**
     * One stitch's composed companions.
     *
     * @param atlasTextureId the GL texture name of the atlas these companions belong to
     * @param width          the atlas extent the canvases were composed at
     * @param height         the atlas extent the canvases were composed at
     * @param normalsLevels  per-level RGBA8 canvases of the {@code _n} companions, or
     *                       {@code null} when no sprite carried one
     * @param normalsSprites how many sprites carried a {@code _n} companion
     * @param specularLevels per-level RGBA8 canvases of the {@code _s} companions, or
     *                       {@code null} when no sprite carried one
     * @param specularSprites how many sprites carried a {@code _s} companion
     * @param generation     a process-wide sequence number: two offers are the same supply
     *                       only when their generations are equal
     */
    public record Companions(int atlasTextureId, int width, int height,
                             byte[][] normalsLevels, int normalsSprites,
                             byte[][] specularLevels, int specularSprites,
                             long generation) {

        /** Whether any sprite carried a normal-map companion. */
        public boolean hasNormals() {
            return normalsLevels != null;
        }

        /** Whether any sprite carried a specular-map companion. */
        public boolean hasSpecular() {
            return specularLevels != null;
        }
    }

    private static final AtomicLong GENERATIONS = new AtomicLong();
    private static final AtomicLong OFFERS = new AtomicLong();
    private static volatile Companions current;

    private AtlasPbrCompanionSource() {
    }

    /** Publishes one stitch's composed companions, replacing any previous stitch's. */
    public static void offer(int atlasTextureId, int width, int height,
                             byte[][] normalsLevels, int normalsSprites,
                             byte[][] specularLevels, int specularSprites) {
        current = new Companions(atlasTextureId, width, height,
                normalsLevels, normalsSprites, specularLevels, specularSprites,
                GENERATIONS.incrementAndGet());
        OFFERS.incrementAndGet();
    }

    /** The latest stitch's companions, or {@code null} when no stitch has offered any. */
    public static Companions current() {
        return current;
    }

    /** Drops the current supply (the state before the first stitch, and the test reset). */
    public static void clear() {
        current = null;
    }

    /** How many offers have been published in this process. */
    public static long offers() {
        return OFFERS.get();
    }

    /**
     * The supply as one verify-summary token: which atlas the current offer belongs to and
     * how many sprites carried each companion kind, or {@code none} before the first offer.
     * Exposure only - no reading feeds back into the supply.
     */
    public static String supplySummary() {
        Companions offer = current;
        if (offer == null) {
            return "none";
        }
        return "atlas=" + offer.atlasTextureId()
                + " normals=" + (offer.hasNormals() ? offer.normalsSprites() + "sprites" : "none")
                + " specular=" + (offer.hasSpecular() ? offer.specularSprites() + "sprites" : "none")
                + " offers=" + OFFERS.get();
    }
}
