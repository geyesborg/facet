package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The centre-depth upload's frame-path contract (ledger R-214, hunt S-1):
 * the supply used to run a one-shot {@code submitAndWait} - command pool
 * creation, a queue submission and a full GPU wait - in the middle of frame
 * recording, on every frame the smoothed value moved, which is nearly every
 * frame under camera motion. The upload now rides the frame's own command
 * buffer through a per-slot staging cell. These pins hold that shape:
 *
 * <ul>
 *   <li>the synchronous upload seat is gone from {@code PackTextures}: no
 *       method and no submission label of it survives, and the record seat
 *       itself submits nothing;</li>
 *   <li>the record seat copies from the per-slot staging buffer and closes
 *       with the exit barrier that publishes to fragment and compute;</li>
 *   <li>the executor records the upload at the head of {@code executeFrame},
 *       after the supply seat has taken the frame state's value and before
 *       any pass binds the texture, and the textures are built with the
 *       executor's frames-in-flight count so the staging cells match the
 *       slot discipline.</li>
 * </ul>
 */
class PackCenterDepthInlineUploadContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        String text = Files.isRegularFile(direct)
                ? Files.readString(direct)
                : Files.readString(Path.of("facet-vulkan").resolve(direct));
        return text.replace("\r\n", "\n");
    }

    private static String recordSeat(String textures) {
        int start = textures.indexOf(
                "void recordCenterDepthUpload(VkCommandBuffer cmd, int slot)");
        int end = textures.indexOf("private TextureImage uploadPng", start);
        assertTrue(start >= 0 && end > start, "the inline record seat exists");
        return textures.substring(start, end);
    }

    @Test
    void synchronousUploadSeatIsGone() throws IOException {
        String textures = source("org/soutalab/facet/vulkan/pack/PackTextures.java");
        assertFalse(textures.contains("uploadCenterDepthValue"),
                "the submitAndWait upload method must not survive under any name");
        assertFalse(textures.contains("\"centerDepthSmooth upload\""),
                "the one-shot submission label of the frame-path upload is gone");
    }

    @Test
    void recordSeatSubmitsNothingAndCopiesFromTheSlotCell() throws IOException {
        String seat = recordSeat(
                source("org/soutalab/facet/vulkan/pack/PackTextures.java"));
        assertFalse(seat.contains("submitAndWait"),
                "the frame path records; it never submits or waits");
        assertTrue(seat.contains("PackGpuBuffer.USAGE_TRANSFER_SRC"),
                "the staging cells are transfer sources");
        assertTrue(seat.contains("CENTER_DEPTH_SLOT_BYTES * framesInFlight"),
                "one staging cell per frame in flight, in a single buffer");
        assertTrue(seat.contains(
                        "vkCmdCopyBufferToImage(cmd, centerDepthStaging.bufferHandle()"),
                "the texel copy is recorded into the frame's command buffer");
        assertTrue(seat.contains("centerDepthUploadExitBarrier()"),
                "the recorded upload closes with the fragment+compute exit barrier");
        assertTrue(seat.contains("centerDepthUploadPending"),
                "the change-only discipline survives: an unchanged value records nothing");
    }

    @Test
    void executorRecordsTheUploadAtTheFrameHead() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int supply = executor.indexOf(
                "textures.setCenterDepthSmooth(pack.frameState().centerDepthSmooth);");
        int record = executor.indexOf("textures.recordCenterDepthUpload(cmd, slot);");
        assertTrue(supply >= 0, "the supply seat exists in executeFrame");
        assertTrue(record > supply,
                "the upload is recorded right after the supply takes the value,"
                        + " ahead of every pass that binds the texture");
        assertTrue(executor.contains(
                        "new PackTextures(context, submitter, this.framesInFlight)"),
                "the staging cells follow the executor's frames-in-flight count");
    }
}
