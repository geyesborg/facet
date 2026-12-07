package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for play-report item 1 (black F2 screenshots): the {@code facet$getTexImage} serve
 * line is a permanent instrument that must state the serve's selection facts - whether a
 * present borrow was live at selection time, the selected image, the owned and borrowed
 * images apart, and the image the frame's passes attached - because
 * {@code frameTarget().colorImage()} is a state-dependent accessor whose answer changes with
 * the borrow state, and a serve that succeeded on an image the pass never attached returned
 * an empty (black) picture in the player's 22:36 session. {@code GllessFrameTarget} must
 * therefore expose the owned and borrowed images separately from the accessor.
 */
final class TextureCopyServiceGetTexImageServeSelectionContractTest {

    @Test
    void serveLinePrintsBorrowStateAndSelectionFacts() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("hasLivePresentBorrow()"),
                "the serve must capture the borrow state at selection time");
        assertTrue(body.contains("facet$ownedColorImage()"),
                "the serve must read the owned image apart from the accessor");
        assertTrue(body.contains("facet$borrowedColorImage()"),
                "the serve must read the borrowed image apart from the accessor");
        assertTrue(body.contains("passAttachedColorImage()"),
                "the serve must compare its selection against the pass-attached image");
        assertTrue(body.contains("borrowLive=") && body.contains("selectedIsPassAttached="),
                "the serve line must print borrowLive and selectedIsPassAttached");
    }

    @Test
    void frameTargetExposesOwnedAndBorrowedImagesApart() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java"));
        assertTrue(source.contains("public long facet$ownedColorImage()"),
                "GllessFrameTarget must expose the owned colour image");
        assertTrue(source.contains("public long facet$borrowedColorImage()"),
                "GllessFrameTarget must expose the borrowed colour image");
    }

    @Test
    void betweenFramesServeReadsLastPresentedFrame() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("facet$lastPresentedColorImage()"),
                "a between-frames main-frame serve must read the last presented frame's image");
        assertTrue(body.contains("serveViaLastPresented"),
                "the serve must record whether it served via the last presented frame");
        assertTrue(body.contains("serveVia="),
                "the serve line must print serveVia");
        assertTrue(source.contains("facet$lastPresentedColorLayout()"),
                "the readback must name the last presented image's resting layout");
        assertTrue(source.contains("facet$lastPresentedWasBorrowed()"),
                "the borrowed row-order conversion must cover the released borrow");
    }

    @Test
    void presentPathRecordsThePresentedFrame() throws Exception {
        String present = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java"));
        assertTrue(present.contains("facet$notePresentedFrame(presentedCandidateImage"),
                "a successful present must record the image it put on screen");
        String target = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java"));
        assertTrue(target.contains("public void facet$notePresentedFrame("),
                "GllessFrameTarget must record the presented frame");
    }
}
