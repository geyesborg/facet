package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #3080 follow-up hardening in {@link FrameCoordinator}:
 * the two static borrow readers ({@code facet$isBorrowedColorView} and
 * {@code facet$borrowedColorImage}) must snapshot
 * {@code borrowedPresentImage()} exactly once into a local and dereference
 * only the snapshot.
 *
 * <p>This is a source-shape contract, and the header says so per the
 * repository rule: the defect is a check-then-act race between the present
 * thread (which releases the borrow) and the pack async worker thread (which
 * reads it through {@code VulkanDynamicRendering.beginRendering}, the #3080
 * stack). A device-free test cannot schedule that interleaving
 * deterministically, so the single-read shape of the code is the guarantee
 * being contracted here, not a behaviour a call can execute.
 */
class BorrowedPresentImageSnapshotContractTest {

    private static String sourceOf(String relative) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + relative);
        }
        return Files.readString(p);
    }

    private static String methodWindow(String src, String signature) {
        int seat = src.indexOf(signature);
        assertTrue(seat >= 0, "method must exist: " + signature);
        return src.substring(seat, Math.min(src.length(), seat + 1400));
    }

    @Test
    void borrowedColorImageSnapshotsOnce() throws IOException {
        String window = methodWindow(sourceOf("FrameCoordinator.java"),
                "facet$borrowedColorImage()");
        assertTrue(window.contains("borrow == null ? 0L : borrow.image()"),
                "the handle must come from the single snapshot local");
        assertFalse(window.contains("borrowedPresentImage().image()"),
                "no re-read of the borrow field may be dereferenced");
    }

    @Test
    void isBorrowedColorViewComparesTheSnapshot() throws IOException {
        String window = methodWindow(sourceOf("FrameCoordinator.java"),
                "facet$isBorrowedColorView(long colorViewHandle)");
        assertTrue(window.contains("borrow.view() == colorViewHandle"),
                "the comparison must be against the snapshot's view");
        assertFalse(window.contains("target.colorView() == colorViewHandle"),
                "the owned-view fallback of colorView() must not answer for the borrow");
        assertFalse(window.contains("borrowedPresentImage().image()"),
                "no re-read of the borrow field may be dereferenced");
    }
}
