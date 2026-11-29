package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-command loop diagnostic variant for model-run indirect draws (slice
 * {@code v040/model-multidraw-variant}).
 *
 * <p>The seat it splits: the 2026-11-29 entity legs (ENTITY-RESHOOT-CONFIRM-VERDICTS) closed every
 * CPU-side account for the missing model parts - records appended == draws, the record census clean,
 * {@code modelRunDropped=0} at the deferred flush - which leaves the GPU execution of the multi-draw
 * form itself ({@code vkCmdDrawIndexedIndirect} with a run's whole count in one call) as the remaining
 * candidate the fix record's discrimination tree names (MODEL-LIST-RECORDER-FIX section 4, item 3).
 * The variant, {@code -Dceltium.debug.modelPerCommandDraw=true}, forces the same commands out one call
 * at a time so a confirmation leg can split the forms: parts back under the loop means the multi-draw
 * form is the seat; parts still missing means the instance data the commands point at is.
 *
 * <p>Pinned here: the form decision is one pure function of (device multi-draw, variant flag) with the
 * variant off by default, both draw seats route through the single issuing helper that resolves it, and
 * the helper tallies runs and commands per form into {@code describe()} so the tallies reconcile
 * against the runs the recorder reports drawn.
 */
class ModelPerCommandDrawVariantContractTest {

    private static final String VULKAN =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/";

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

    private static int occurrences(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }

    // --- The form decision, asserted without a device. ---

    @Test
    void deviceMultiDrawWithVariantOffKeepsTheMultiForm() {
        assertFalse(VulkanModelInstances.celtium$perCommandLoop(true, false));
    }

    @Test
    void variantOnForcesTheLoopEvenWithDeviceMultiDraw() {
        assertTrue(VulkanModelInstances.celtium$perCommandLoop(true, true));
    }

    @Test
    void noDeviceMultiDrawFallsBackToTheLoop() {
        assertTrue(VulkanModelInstances.celtium$perCommandLoop(false, false));
        assertTrue(VulkanModelInstances.celtium$perCommandLoop(false, true));
    }

    // --- The wiring: one issuing seat, the flag off by default, the tallies printed. ---

    @Test
    void variantFlagReadsTheDebugPropertyAndDefaultsOff() throws IOException {
        String instances = read(VULKAN + "VulkanModelInstances.java");
        assertTrue(instances.contains(
                "Boolean.parseBoolean(System.getProperty(\"celtium.debug.modelPerCommandDraw\", \"false\"))"),
                "the variant must read -Dceltium.debug.modelPerCommandDraw and default to off");
        assertTrue(instances.contains("FORCE_PER_COMMAND_DRAW"),
                "the flag must be held in the FORCE_PER_COMMAND_DRAW constant the issuing seat resolves with");
    }

    @Test
    void bothDrawSeatsIssueThroughTheOneHelper() throws IOException {
        String instances = read(VULKAN + "VulkanModelInstances.java");
        // The full draw and the cached draw are the only two seats that issue a run's commands, and
        // both must resolve the form the same way - a variant that only reaches one seat would split
        // nothing, because the recorder's deferred flush uses the full draw.
        assertEquals(2, occurrences(instances, "celtium$issueRun(commandBuffer, run, multiDraw);"));
        assertEquals(1, occurrences(instances,
                "celtium$perCommandLoop(multiDraw, FORCE_PER_COMMAND_DRAW)"));
    }

    @Test
    void eachFormIsIssuedExactlyOnceInsideTheHelper() throws IOException {
        String instances = read(VULKAN + "VulkanModelInstances.java");
        // The multi form: one call covering the run's whole count.
        assertEquals(1, occurrences(instances,
                "vkCmdDrawIndexedIndirect(commandBuffer, run.commandBuffer, offset, run.count, COMMAND_BYTES);"));
        // The loop form: one count-1 call per command, at that command's own offset.
        assertEquals(1, occurrences(instances,
                "vkCmdDrawIndexedIndirect(commandBuffer, run.commandBuffer, offset + (long) i * COMMAND_BYTES, 1,"));
    }

    @Test
    void helperTalliesBothFormsAndDescribePrintsThem() throws IOException {
        String instances = read(VULKAN + "VulkanModelInstances.java");
        int helperAt = instances.indexOf("celtium$issueRun(VkCommandBuffer commandBuffer, Run run, boolean multiDraw)");
        assertTrue(helperAt >= 0, "the issuing helper must exist");
        String helper = instances.substring(helperAt, instances.indexOf("String describe()", helperAt));
        assertTrue(helper.contains("this.perCommandRuns++;"));
        assertTrue(helper.contains("this.perCommandCommands += run.count;"));
        assertTrue(helper.contains("this.multiDrawRuns++;"));
        assertTrue(helper.contains("this.multiDrawCommands += run.count;"));
        assertTrue(instances.contains("\" multiDrawRuns=\" + this.multiDrawRuns"));
        assertTrue(instances.contains("\" multiDrawCommands=\" + this.multiDrawCommands"));
        assertTrue(instances.contains("\" perCommandRuns=\" + this.perCommandRuns"));
        assertTrue(instances.contains("\" perCommandCommands=\" + this.perCommandCommands"));
    }
}
