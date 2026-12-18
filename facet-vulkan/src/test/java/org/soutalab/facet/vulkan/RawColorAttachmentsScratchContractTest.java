package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next56 scratch contract for raw framebuffer registration
 * ({@link Lane2ImmediateRecorder#facet$registerRawFramebuffer}): the colour
 * attachment tuple the registration gates on and publishes is the recorder's
 * reused {@code rawColorAttachmentsScratch} refilled in place through
 * {@code facet$rawColorAttachmentsInto}, not a fresh
 * {@code int[FramebufferAttachmentTable.COLOR_SLOTS]} on every registration.
 * <p>
 * The execution tests drive the production into-form against the real
 * {@link FramebufferAttachmentTable} singleton and judge by the returned state:
 * the same array instance comes back, its length stays exactly
 * {@code COLOR_SLOTS}, and its values equal the allocating form's (a fresh array
 * filled by {@code colorAttachments}) for the same framebuffer - including the
 * no-slot-record path, where {@code colorAttachments} writes only slot 0 and the
 * into-form's zeroing is what keeps a refill from leaking the previous tuple into
 * the leading-count gate or the publish scan. That is sound because both
 * consumers read the tuple synchronously and retain nothing:
 * {@code facet$leadingColorAttachmentCount} scans it in place, and
 * {@code PublishedFrameTextures.bindColorAttachments} copies it into its own
 * tuple before storing; no call between the fill and those reads can re-enter a
 * registration.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which form the
 * registration calls is a wiring shape no device-free execution can observe
 * (registration itself is device-bound), so the shape itself is the contract
 * there. The pin is scoped to the registration body up to the colour-publish
 * section; the allocating form stays for this test's own reference fills.
 */
class RawColorAttachmentsScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // GL names no other test in this suite records attachments for.
    private static final int FBO_MULTI = 0x5EED_5601;
    private static final int FBO_UNKNOWN = 0x5EED_5602;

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

    private static int[] allocatingForm(int framebuffer) {
        int[] fresh = new int[FramebufferAttachmentTable.COLOR_SLOTS];
        FramebufferAttachmentTable.current().colorAttachments(framebuffer, fresh);
        return fresh;
    }

    @Test
    void theFillReturnsTheScratchCarryingTheSameTupleAsTheAllocatingForm() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_MULTI, 0, 101);
        table.attachColor(FBO_MULTI, 1, 102);
        table.attachColor(FBO_MULTI, 3, 104);
        try {
            int[] scratch = new int[FramebufferAttachmentTable.COLOR_SLOTS];
            Arrays.fill(scratch, -1);
            int[] filled = Lane2ImmediateRecorder.facet$rawColorAttachmentsInto(FBO_MULTI, scratch);
            assertSame(scratch, filled);
            assertEquals(FramebufferAttachmentTable.COLOR_SLOTS, filled.length);
            assertArrayEquals(new int[] {101, 102, 0, 104, 0, 0, 0, 0}, filled);
            assertArrayEquals(allocatingForm(FBO_MULTI), filled);
        } finally {
            table.framebufferDeleted(FBO_MULTI);
        }
    }

    @Test
    void aRefillForAFrambufferWithoutASlotRecordLeavesNothingOfThePreviousTuple() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_MULTI, 0, 201);
        table.attachColor(FBO_MULTI, 1, 202);
        try {
            int[] scratch = new int[FramebufferAttachmentTable.COLOR_SLOTS];
            Lane2ImmediateRecorder.facet$rawColorAttachmentsInto(FBO_MULTI, scratch);
            assertArrayEquals(new int[] {201, 202, 0, 0, 0, 0, 0, 0}, scratch);
            // FBO_UNKNOWN has no slot record: colorAttachments writes only slot 0
            // (the absent colour texture, 0), so without the into-form's zeroing the
            // previous tuple's slot 1 would survive into the consumers' scans.
            int[] filled = Lane2ImmediateRecorder.facet$rawColorAttachmentsInto(FBO_UNKNOWN, scratch);
            assertSame(scratch, filled);
            assertArrayEquals(new int[FramebufferAttachmentTable.COLOR_SLOTS], filled);
            assertArrayEquals(allocatingForm(FBO_UNKNOWN), filled);
        } finally {
            table.framebufferDeleted(FBO_MULTI);
        }
    }

    @Test
    void theRegistrationFillsTheRecorderScratchThroughTheIntoForm() throws IOException {
        String recorder = read(RECORDER);
        int registerAt = recorder.indexOf(
                "void facet$registerRawFramebuffer(int framebuffer, boolean selectTarget)");
        int endAt = recorder.indexOf(
                "// Publish the colour name over the pair image at registration", registerAt);
        assertTrue(registerAt >= 0 && endAt > registerAt, "the registration method must be found");
        String registration = recorder.substring(registerAt, endAt);
        assertTrue(registration.contains(
                        "facet$rawColorAttachmentsInto(framebuffer, this.rawColorAttachmentsScratch)"),
                "the registration must fill the recorder's reused scratch through the into-form");
        assertFalse(registration.contains("new int[FramebufferAttachmentTable.COLOR_SLOTS]"),
                "the registration must not allocate a fresh tuple array");
    }
}
