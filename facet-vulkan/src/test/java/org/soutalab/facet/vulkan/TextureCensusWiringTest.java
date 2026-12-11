package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the R-125 texture censuses: the supply notes sit on the same seats as the
 * R-104 mip write census (so a route that writes a level cannot skip the record), the atlas
 * watch is armed before the establishment supply runs, and the verification summary splices
 * all three censuses unconditionally.
 * <p>
 * Execution tests exercise the real {@link AtlasRectHashCensus}, {@link SectionQuadCensus},
 * {@link FaceTableCensus}, {@link Lane1TerrainFrontend} (through the terrain.lane1 package's
 * snapshot reader) and {@link BackendDiagnostics} classes:
 * <ul>
 *   <li>{@link AtlasRectHashCensus#fnv1a} hashes from the buffer's position under its byte
 *   cap.</li>
 *   <li>{@link AtlasRectHashCensus#watchAtlas} arms the watched mirror, re-watching the same
 *   GL name keeps the supply record while a new name resets it, unwatched textures are
 *   ignored, and the {@code noteSupplyLevel}/{@code noteSupplyWhole}/{@code notePatched}
 *   kinds and hashes surface in {@link AtlasRectHashCensus#summary(float[])}.</li>
 *   <li>{@link SectionQuadCensus#noteSlab} records a watched section's read-back aggregation
 *   and {@link SectionQuadCensus#clearSection} removes the reading.</li>
 *   <li>{@link BackendDiagnostics#verificationSummary()} splices the face-table, section and
 *   rect-hash census fragments unconditionally.</li>
 * </ul>
 * Structural exceptions remain per {@code docs/test-contracts.md} for the device-bound write
 * seats: the supply notes inside {@code VulkanGlTexture}'s upload paths, the watch-arm
 * ordering in {@code CopyReadSide}, the rect-table retention inside {@code Lane1TerrainFrontend}'s
 * push, and the slab read-back seats inside {@code TerrainSectionStore}.
 */
class TextureCensusWiringTest {

    private static final String TEXTURE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java";
    private static final String READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java";

    private static final int ATLAS_NAME = 4242;

    @AfterEach
    void disarmCensuses() {
        AtlasRectHashCensus.watchAtlas(0, null);
        SectionQuadCensus.resetWatchedForTest();
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("fnv1a hashes the buffer's bytes from its position under the byte cap")
    void fnv1aHashesFromPositionUnderTheCap() {
        ByteBuffer empty = ByteBuffer.allocate(0);
        assertEquals(0xcbf29ce484222325L, AtlasRectHashCensus.fnv1a(empty, 0),
                "an empty input hashes to the FNV offset basis");

        byte[] bytes = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long whole = AtlasRectHashCensus.fnv1a(buffer.duplicate(), 8);
        assertEquals(whole, AtlasRectHashCensus.fnv1a(buffer.duplicate(), 8),
                "the hash is deterministic over the same bytes");
        assertNotEquals(whole, AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5, 6, 7, 9}), 8),
                "the hash differs when the bytes differ");

        ByteBuffer positioned = ByteBuffer.wrap(bytes);
        positioned.position(2);
        assertEquals(AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[]{3, 4, 5, 6, 7, 8}), 6),
                AtlasRectHashCensus.fnv1a(positioned, 8),
                "the hash starts at the buffer's position");
        assertEquals(AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[]{1, 2, 3}), 8),
                AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(bytes), 3),
                "the byte cap bounds the hashed span");
        assertEquals(0, buffer.position(),
                "hashing does not consume the caller's buffer position");
    }

    @Test
    @DisplayName("the rect hash census tracks supply kinds and hashes for the watched mirror only")
    void atlasRectHashCensusTracksSupplyKinds() throws ReflectiveOperationException {
        VulkanGlTexture mirror = TestInstances.allocate(VulkanGlTexture.class);
        setField(mirror, "encodeLabel", ATLAS_NAME);
        VulkanGlTexture other = TestInstances.allocate(VulkanGlTexture.class);
        setField(other, "encodeLabel", ATLAS_NAME + 1);

        assertFalse(AtlasRectHashCensus.isWatched(mirror), "nothing is watched before the arm");
        assertEquals("atlasRectHash=[unwatched]", AtlasRectHashCensus.summary(null),
                "an unarmed census reports unwatched");

        AtlasRectHashCensus.watchAtlas(ATLAS_NAME, mirror);
        assertTrue(AtlasRectHashCensus.isWatched(mirror), "the armed mirror is watched by identity");
        assertFalse(AtlasRectHashCensus.isWatched(other),
                "a different GL name's texture is not watched");
        assertFalse(AtlasRectHashCensus.isWatched(null), "null is never watched");

        ByteBuffer level0 = ByteBuffer.wrap(new byte[]{10, 20, 30, 40});
        AtlasRectHashCensus.noteSupplyLevel(mirror, 0, level0.duplicate(), 4);
        String captured = AtlasRectHashCensus.summary(null);
        assertTrue(captured.contains("atlasRectHash=[atlas=" + ATLAS_NAME),
                "the summary names the watched atlas: " + captured);
        assertTrue(captured.contains("supply=CAPTURED"),
                "a per-level supply reads CAPTURED: " + captured);
        assertTrue(captured.contains("supplyHash=" + Long.toHexString(
                        AtlasRectHashCensus.fnv1a(level0.duplicate(), 4))),
                "the supply hash is the source bytes' FNV-1a: " + captured);
        assertTrue(captured.contains("capture=absent"),
                "a mirror the capture store never filed reads capture=absent: " + captured);

        AtlasRectHashCensus.noteSupplyWhole(mirror, level0.duplicate(), 4, 3);
        String whole = AtlasRectHashCensus.summary(null);
        assertTrue(whole.contains("L0=[capture=absent supply=CAPTURED"),
                "a whole-image supply is CAPTURED at level 0: " + whole);
        assertTrue(whole.contains("L1=[capture=absent supply=BLIT]"),
                "the regenerated level reads BLIT with no hash: " + whole);

        AtlasRectHashCensus.notePatched(mirror, 2);
        String patched = AtlasRectHashCensus.summary(null);
        assertTrue(patched.contains("L0=[capture=absent supply=PATCHED]"),
                "a patch write invalidates level 0's single-source record: " + patched);
        assertTrue(patched.contains("L1=[capture=absent supply=PATCHED]"),
                "a patch write invalidates level 1's single-source record: " + patched);
        assertFalse(patched.contains("supplyHash"),
                "patched levels carry no source hash: " + patched);

        AtlasRectHashCensus.noteSupplyLevel(other, 0, level0.duplicate(), 4);
        String unwatched = AtlasRectHashCensus.summary(null);
        assertTrue(unwatched.contains("supply=PATCHED"),
                "notes against an unwatched texture are ignored: " + unwatched);

        AtlasRectHashCensus.noteSupplyLevel(mirror, 0, level0.duplicate(), 4);
        AtlasRectHashCensus.watchAtlas(ATLAS_NAME, mirror);
        assertTrue(AtlasRectHashCensus.summary(null).contains("supply=CAPTURED"),
                "re-arming the same GL name keeps the supply record");

        AtlasRectHashCensus.watchAtlas(ATLAS_NAME + 7, mirror);
        String rearmed = AtlasRectHashCensus.summary(null);
        assertTrue(rearmed.contains("atlas=" + (ATLAS_NAME + 7)),
                "a new GL name re-arms the census: " + rearmed);
        assertTrue(rearmed.contains("supply=NONE"),
                "a new GL name resets the supply record: " + rearmed);

        AtlasRectHashCensus.noteSupplyLevel(mirror, 8, level0.duplicate(), 4);
        AtlasRectHashCensus.noteSupplyLevel(mirror, -1, level0.duplicate(), 4);
        String outOfRange = AtlasRectHashCensus.summary(null);
        assertTrue(outOfRange.contains("supply=NONE"),
                "out-of-range levels are ignored without throwing: " + outOfRange);
    }

    @Test
    @DisplayName("the section census records a watched slab's read-back and clearSection removes it")
    void sectionQuadCensusNotesAndClearsWatchedSlabs() {
        try {
            SectionQuadCensus.setWatchedForTest("3,4,5");
            assertTrue(SectionQuadCensus.isWatched(3, 4, 5), "the watched section is watched");
            assertFalse(SectionQuadCensus.isWatched(3, 4, 6), "other sections are not watched");

            Map<Long, Integer> aggregation = new HashMap<>();
            aggregation.put(SectionQuadCensus.aggKey(11, 2, 3), 5);
            aggregation.put(SectionQuadCensus.aggKey(11, 2, 4), 7);
            SectionQuadCensus.noteSlab(3, 4, 5, aggregation, 12);

            String noted = SectionQuadCensus.summary();
            assertTrue(noted.contains("sectionCensus[3,4,5]=["),
                    "the summary names the watched section: " + noted);
            assertTrue(noted.contains("slab=[quads=12 distinct=2"),
                    "the read-back aggregation prints its totals: " + noted);

            SectionQuadCensus.clearSection(3, 4, 5);
            String cleared = SectionQuadCensus.summary();
            assertTrue(cleared.contains("slab=[absent]"),
                    "removal clears the section's readings: " + cleared);
        } finally {
            SectionQuadCensus.resetWatchedForTest();
        }
        assertEquals("sectionCensus=[off]", SectionQuadCensus.summary(),
                "with no watched sections the census reports off");
    }

    @Test
    @DisplayName("the frontend's rect table snapshot returns the retained table")
    void frontendRectTableSnapshotReturnsTheRetainedTable() throws ReflectiveOperationException {
        org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend frontend =
                TestInstances.allocate(org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend.class);
        float[] retained = new float[]{0.0f, 0.0f, 1.0f, 1.0f, 0.5f, 0.5f, 0.25f, 0.25f};
        setField(frontend, "textureRectSnapshot", retained);
        assertEquals(retained, frontend.textureRectTableSnapshot(),
                "the diagnostics read the rect table the push retained");
    }

    @Test
    @DisplayName("the verification summary splices all three censuses unconditionally")
    void verificationSummarySplicesAllThreeCensuses() {
        Harness h = newHarness();

        String summary = h.reports.verificationSummary();

        assertTrue(summary.contains("faceTable=["),
                "the face table census fragment rides the verification summary: missing in output");
        assertTrue(summary.contains("sectionCensus"),
                "the section census fragment rides the verification summary: missing in output");
        assertTrue(summary.contains("atlasRectHash=["),
                "the rect hash census fragment rides the verification summary: missing in output");
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) -----------

    /**
     * Structural exception: the supply note seats sit inside {@code VulkanGlTexture}'s
     * device-bound upload paths (staging, barriers and copy commands on a live device), so the
     * wiring itself is pinned by shape. The census the seats feed is executed directly above.
     */
    @Test
    @DisplayName("structural: every mip write seat also notes the rect hash supply")
    void everyMipWriteSeatAlsoNotesTheRectHashSupply() throws IOException {
        String texture = read(TEXTURE);
        assertTrue(occurrences(texture, "AtlasRectHashCensus.noteSupplyLevel(this, level, pixels, bytes);") == 2,
                "the per-level supply is noted on both the direct and the service route");
        assertTrue(occurrences(texture, "AtlasRectHashCensus.noteSupplyWhole(this, pixels, bytes, this.mipLevels);") == 2,
                "the whole-image supply is noted on both the direct and the service route");
        assertTrue(texture.contains("AtlasRectHashCensus.notePatched(this, depth);"),
                "the patch path marks its reach as patch-supplied");
    }

    /**
     * Structural exception: the watch-arm ordering and the establishment supply run inside
     * {@code CopyReadSide}'s device-bound refresh, and the slab read-back seats run inside
     * {@code TerrainSectionStore}'s device-bound upload path; the census behavior they drive
     * is executed directly above.
     */
    @Test
    @DisplayName("structural: the watch arms before the establishment supply, and the store seats read back and clear")
    void watchArmOrderingAndStoreSeats() throws IOException {
        String readSide = read(READ_SIDE);
        int arm = readSide.indexOf("AtlasRectHashCensus.watchAtlas(atlasId, image);");
        int establish = readSide.indexOf("if (!funnel.facet$establishAtlasImage(atlasId, image, \"atlas\")) {");
        assertTrue(arm >= 0 && establish > arm,
                "the watch arms before establishAtlasImage runs the establishment supply");

        String store = read(STORE);
        assertTrue(store.contains("SectionQuadCensus.noteSlab(sectionX, sectionY, sectionZ, aggregation, axisCount);"),
                "the store notes the read-back aggregation for watched sections");
        assertTrue(store.contains("PackedAxisQuad.readFrom(axisSegment"),
                "the aggregation reads the stored slab words, not the upload inputs");
        assertTrue(store.contains("SectionQuadCensus.clearSection(sectionX, sectionY, sectionZ);"),
                "removal clears the section's readings");

        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("textureRectSnapshot = java.util.Arrays.copyOf(rects, count * 4);"),
                "the pushed rect table is retained on the CPU");
    }

    // ---- harness / helpers ----------------------------------------------------

    private record Harness(
            BackendDiagnostics reports,
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel) {
    }

    private static Harness newHarness() {
        try {
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "submitReasons", new java.util.LinkedHashMap<String, Integer>());
            setField(context, "retiredSlabBuffers", new java.util.ArrayList<>());
            setField(context, "deviceLocalSlabsByType", new java.util.HashMap<>());
            setField(context, "hostVisibleSlabsByType", new java.util.HashMap<>());
            setField(context, "deviceLocalImageSlabsByType", new java.util.HashMap<>());
            setField(context, "frameTargetImageSlabsByType", new java.util.HashMap<>());
            setField(context, "flushBatchedSubmitCallers", new long[VulkanContext.FlushSubmitCaller.values().length]);
            setField(context, "uploadBytesByKind", new long[2]);
            setField(context, "uploadCopiesByKind", new long[2]);
            setField(context, "pendingUploads", new java.util.ArrayList<>());
            setField(context, "pendingBatchedSubmits", new java.util.ArrayList<>());

            BackendDiagnostics reports = new BackendDiagnostics();
            FrameCoordinator frame = new FrameCoordinator(context, reports);
            Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
            PresentSwapchain present = new PresentSwapchain(frame, funnel);
            VulkanBackendAdapter owner = TestInstances.allocate(VulkanBackendAdapter.class);
            setField(owner, "modelGeometry", new ModelGeometryCache());
            CopyReadSide copyReadSide = new CopyReadSide(frame, funnel, present);
            setField(owner, "textureCopyService", copyReadSide.textureCopyService);
            funnel.modelStats = new ModelStatistics(owner.modelGeometry);
            frame.funnel = funnel;
            frame.presentSwapchain = present;
            frame.owner = owner;
            frame.commandBuffer = TestInstances.allocate(VkCommandBuffer.class);
            frame.commandState = new VulkanCommandBufferState(0L);
            funnel.presentSwapchain = present;
            funnel.owner = owner;
            present.seatOwner = owner;
            reports.bind(frame, funnel, present, owner);
            return new Harness(reports, frame, funnel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
