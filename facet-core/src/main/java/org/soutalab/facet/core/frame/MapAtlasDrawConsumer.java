package org.soutalab.facet.core.frame;

import java.util.ArrayList;
import java.util.List;

/**
 * Draw-side consumption of the map atlas upload plan (issue #429 section 2,
 * q-facet-v040-1945): the bookkeeping half of the renderer seat that
 * executes what {@link MapAtlasUploadScheduler} publishes.
 *
 * <p>The scheduler hands the same plan to every map draw of a frame, and a
 * plan stays current until the next frame drains again, so executing a plan
 * verbatim on every draw would upload each tile many times. This consumer
 * remembers, per slot, the newest tile version it has handed to the texture
 * seat: {@link #uploadsDue} returns exactly the plan entries not yet
 * executed at their version, and the seat calls {@link #markUploaded} after
 * each successful upload. A tile re-dirtied after execution carries a newer
 * version in the next plan and is due again; a tile whose upload failed is
 * never marked, so it stays due in every later plan that still carries it.
 *
 * <p>Device-free, like the rest of the map atlas core: the GL bind and
 * sub-image upload live in the forge seat that drains this consumer.
 */
public final class MapAtlasDrawConsumer {

    private final int[] uploadedVersionBySlot;

    public MapAtlasDrawConsumer(MapAtlas atlas) {
        this.uploadedVersionBySlot = new int[atlas.capacity()];
    }

    /**
     * The entries of {@code plan} whose tile version has not been executed
     * yet, in plan order. Pure query: nothing is marked, so a seat that
     * fails mid-plan can retry the remainder against the next plan.
     */
    public synchronized List<MapAtlasUploadScheduler.TileUpload> uploadsDue(
            List<MapAtlasUploadScheduler.TileUpload> plan) {
        List<MapAtlasUploadScheduler.TileUpload> due = new ArrayList<>(plan.size());
        for (MapAtlasUploadScheduler.TileUpload upload : plan) {
            if (upload.version() != uploadedVersionBySlot[upload.slot()]) {
                due.add(upload);
            }
        }
        return due;
    }

    /** Records that {@code upload}'s tile version reached the atlas texture. */
    public synchronized void markUploaded(MapAtlasUploadScheduler.TileUpload upload) {
        uploadedVersionBySlot[upload.slot()] = upload.version();
    }

    /** The newest tile version executed for {@code slot} (0 = none). */
    public synchronized int uploadedVersion(int slot) {
        return uploadedVersionBySlot[slot];
    }

    /** Resource reload: every tile is due again at its next plan. */
    public synchronized void clear() {
        java.util.Arrays.fill(uploadedVersionBySlot, 0);
    }
}
