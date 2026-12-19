package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next-seat contract for the three production readers of the former
 * allocating form {@code GllessFrameTarget.sharedDepthExtent}: the depth copy
 * in {@code CopyReadSide.facet$serveDepthCopy} (source and destination), the
 * depth publication in
 * {@code Lane2ImmediateRecorder.facet$publishDepthFromSharedStore}, and the
 * stale-name depth republish in
 * {@code PresentSwapchain.facet$pruneStalePublishedNames}. All three read the
 * extent's two components synchronously into locals and retain nothing, so
 * all three now read the scalar getters {@code sharedDepthWidth} /
 * {@code sharedDepthHeight} instead of taking a fresh {@code int[2]} on every
 * call; the allocating form itself is gone.
 * <p>
 * The substitution is sound because a live shared depth entry's extent is
 * always positive: the only production path that creates one,
 * {@code ensureChainPairSharedDepth}, refuses a non-positive depth size. A
 * scalar component of 0 therefore means exactly what the allocating form's
 * null meant: no entry for the key. The depth-copy seat is the one
 * perfnext11 set aside for a shared scratch (the source and destination
 * extents are held and compared interleaved, so one scratch would clobber);
 * the scalar form needs no scratch at all.
 * <p>
 * The execution tests drive the production presence predicate the three seats
 * resolve through and the recorder's production refusal-reason overload, and
 * judge by their return values. One assertion is a source pin, and says so
 * per AGENTS.md: which form these seats call is a wiring shape no device-free
 * execution can observe (all three seats are device-bound), so the shape
 * itself is the contract there. The pin is scoped to each seat's own method
 * body.
 */
class SharedDepthExtentScalarContractTest {

    private static final String TARGET =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java";
    private static final String COPY_READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String PRESENT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }

    private static String body(String source, String startMarker, String endMarker) {
        int startAt = source.indexOf(startMarker);
        int endAt = source.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return source.substring(startAt, endAt);
    }

    @Test
    void aLiveExtentIsPresent() {
        assertTrue(GllessFrameTarget.facet$sharedDepthExtentPresent(1920, 1080));
        assertTrue(GllessFrameTarget.facet$sharedDepthExtentPresent(1, 1));
    }

    @Test
    void anAbsentEntryIsAbsentExactlyAsTheNullFormWas() {
        // The allocating form returned null when no entry existed, and the
        // scalar getters report 0 for both components in that case.
        assertFalse(GllessFrameTarget.facet$sharedDepthExtentPresent(0, 0));
    }

    @Test
    void aZeroComponentIsNeverALiveExtent() {
        // ensureChainPairSharedDepth refuses non-positive sizes, so no live
        // entry can carry a 0 component; either component at 0 is absence.
        assertFalse(GllessFrameTarget.facet$sharedDepthExtentPresent(0, 1080));
        assertFalse(GllessFrameTarget.facet$sharedDepthExtentPresent(1920, 0));
    }

    @Test
    void theRecorderRefusalSplitFollowsTheScalarPresence() {
        int undefined = org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;
        int general = org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL;
        // Present extent + only the layout unrecorded: the layout-only reason.
        assertEquals("depth-layout-unrecorded", Lane2ImmediateRecorder
                .facet$depthPublishRefusalReason(0x209L, 0x20bL, true, undefined));
        // Absent extent: the standing not-in-store reason, as the null form gave.
        assertEquals("depth-not-in-store", Lane2ImmediateRecorder
                .facet$depthPublishRefusalReason(0x209L, 0x20bL, false, undefined));
        // A recorded layout is not the layout-only case either way.
        assertEquals("depth-not-in-store", Lane2ImmediateRecorder
                .facet$depthPublishRefusalReason(0x209L, 0x20bL, true, general));
    }

    @Test
    void theThreeSynchronousSeatsReadTheScalarGettersNotTheAllocatingForm() throws IOException {
        String copy = body(read(COPY_READ_SIDE),
                "public String facet$serveDepthCopy(int sourceDepthTexture, int destDepthTexture,",
                "private static int depthLayoutAccess(int layout)");
        assertTrue(copy.contains("target.sharedDepthWidth(sourceKey)"),
                "the depth copy must read the source width through the scalar getter");
        assertTrue(copy.contains("target.sharedDepthHeight(sourceKey)"),
                "the depth copy must read the source height through the scalar getter");
        assertTrue(copy.contains("target.sharedDepthWidth(destKey)"),
                "the depth copy must read the destination width through the scalar getter");
        assertTrue(copy.contains("target.sharedDepthHeight(destKey)"),
                "the depth copy must read the destination height through the scalar getter");
        assertFalse(copy.contains(".sharedDepthExtent("),
                "the depth copy must not take a fresh int[2] per copy");

        String publish = body(read(RECORDER),
                "boolean facet$publishDepthFromSharedStore(int glTextureName, long identity) {",
                "void facet$notePublishFrameDepthTextureRefusal(int glTextureName");
        assertTrue(publish.contains("target.sharedDepthWidth(depthKey)"),
                "the depth publication must read the width through the scalar getter");
        assertTrue(publish.contains("target.sharedDepthHeight(depthKey)"),
                "the depth publication must read the height through the scalar getter");
        assertFalse(publish.contains(".sharedDepthExtent("),
                "the depth publication must not take a fresh int[2] per publication");

        String prune = body(read(PRESENT),
                "void facet$pruneStalePublishedNames() {",
                "void facet$syncPublishedChainOutput(long identity, long chainPairColorImage) {");
        assertTrue(prune.contains("offTarget.sharedDepthWidth(depthKey)"),
                "the stale-name republish must read the width through the scalar getter");
        assertTrue(prune.contains("offTarget.sharedDepthHeight(depthKey)"),
                "the stale-name republish must read the height through the scalar getter");
        assertFalse(prune.contains(".sharedDepthExtent("),
                "the stale-name republish must not take a fresh int[2] per republish");

        assertFalse(read(TARGET).contains("int[] sharedDepthExtent("),
                "the allocating form itself is gone once every reader is scalar");
    }
}
