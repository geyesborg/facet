package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #3545: the hand stage flips every target it both samples and writes. The write side still
 * holds the scene from before the translucent half, so a flip without a snapshot removed the
 * colour of all water, glass and ice while their depth stayed.
 */
class HandStageSceneSnapshotContractTest {

    private static String handStage() throws IOException {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java"))
                .replace("\r\n", "\n");
        int start = source.indexOf("private void runHandStage(");
        int end = source.indexOf("private void runHandWindow(", start);
        assertTrue(start >= 0 && end > start, "hand stage found");
        return source.substring(start, end);
    }

    @Test
    @DisplayName("every isolated hand target starts from the current scene")
    void isolatedTargetsAreSnapshottedBeforeTheHandDraws() throws IOException {
        String body = handStage();
        int snapshot = body.indexOf("attachments.copyReadsToOwnWrites(cmd, alternateOutputs);");
        int draw = body.indexOf("runHandWindow(cmd, load, slot, env);");
        int flip = body.indexOf("attachments.flip(alternateOutputs.get(flipIdx));");
        assertTrue(snapshot >= 0, "colour targets are snapshotted, not only depthtex0");
        assertTrue(snapshot < draw && draw < flip, "snapshot, then draw, then flip");
        assertFalse(body.contains("copyReadToOwnWrite(cmd, \"depthtex0\")"),
                "no depth-only snapshot remains");
    }

    @Test
    @DisplayName("a frame without a hand copies and flips nothing")
    void noHandMeansNoCopyAndNoFlip() throws IOException {
        String body = handStage();
        int guard = body.indexOf("if (!env.lane2().hasMainHandInputs()) {");
        int guardReturn = body.indexOf("return;", guard);
        assertTrue(guard >= 0 && guardReturn > guard, "empty hand window returns early");
        assertTrue(guardReturn < body.indexOf("copyReadsToOwnWrites"), "before the snapshot");
        assertTrue(body.indexOf("applyBarrier(cmd, pass.barrier());") < guard,
                "the pass barrier is still applied");
    }
}
