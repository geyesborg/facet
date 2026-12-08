package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ProdWave24 µs bundle (PRODWAVE17-STATIC-LEVERS C3 + C4), source-pin form:
 * <ul>
 *   <li>C3 - the executor's three {@code has(output)} + {@code spec(output)}
 *       double lookups collapse into the single {@code specOrNull} lookup on
 *       {@link PackAttachments}. The old two-call shape must not reappear in
 *       the executor.</li>
 *   <li>C4 - the Lane 1 dynamic-state issue in {@code bindTerrainProgram}
 *       reuses the executor-owned heap viewport/scissor scratch instead of a
 *       per-stream {@code MemoryStack} push with two callocs. The values are
 *       rewritten on every issue, and vkCmdSetViewport/vkCmdSetScissor copy
 *       them at record time, so the recorded commands are identical.</li>
 * </ul>
 * C7 of the same scan (sink run-scan flag re-read) was already landed in an
 * earlier wave and is not re-pinned here.
 */
class Prodwave24LookupReductionContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/";

    private static String read(String file) throws IOException {
        Path direct = Paths.get(ROOT + file);
        if (!Files.exists(direct)) {
            direct = Paths.get("..").resolve(ROOT + file);
        }
        return Files.readString(direct).replace("\r\n", "\n");
    }

    @Test
    @DisplayName("C3: PackAttachments exposes the single-lookup specOrNull")
    void specOrNullExists() throws IOException {
        String attachments = read("PackAttachments.java");
        assertTrue(attachments.contains("RenderTargetSpec specOrNull(String name)"),
                "specOrNull must exist on PackAttachments");
        assertTrue(attachments.contains("target == null ? null : target.spec"),
                "specOrNull must be one targets.get with a null pass-through");
    }

    @Test
    @DisplayName("C3: executor no longer pairs has(output) with spec(output)")
    void executorUsesSingleLookup() throws IOException {
        String executor = read("PackFrameExecutor.java");
        assertFalse(executor.contains("attachments.has(output)"),
                "the has+spec double lookup must not return to the executor");
        assertTrue(executor.contains("attachments.specOrNull(output)"),
                "executor output loops must use specOrNull");
    }

    @Test
    @DisplayName("C4: Lane 1 viewport/scissor come from the reusable heap scratch")
    void lane1DynamicStateUsesScratch() throws IOException {
        String executor = read("PackFrameExecutor.java");
        assertTrue(executor.contains("lane1ViewportScratch"),
                "executor must own a reusable VkViewport scratch");
        assertTrue(executor.contains("lane1ScissorScratch"),
                "executor must own a reusable VkRect2D scratch");
        assertTrue(executor.contains("vkCmdSetViewport(cmd, 0, lane1ViewportScratch)"),
                "viewport issue must use the scratch");
        assertTrue(executor.contains("vkCmdSetScissor(cmd, 0, lane1ScissorScratch)"),
                "scissor issue must use the scratch");
    }
}
