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
 * R-155: the selection box floated off the block face because every line batch was drawn one pixel
 * wide - the line pipeline baked {@code .lineWidth(1.0f)} and the accept path narrowed a 2.0 ask to
 * 1.0 (counted by {@code FACET_LINE_NARROWED}), leaving the vanilla grow offset exposed around a
 * thinner line than GL draws. The fix honours the ask where the device can: the device is created
 * with {@code wideLines} enabled when supported (VulkanContext), the line variant of the colour
 * records pipeline declares the width dynamic, each group carries its captured effective width, and
 * the draw seats set it with {@code vkCmdSetLineWidth}.
 *
 * <p>No Vulkan backend exists in this JVM, so what is pinned here is the width policy itself
 * ({@link Lane2ImmediateRecorder#facet$effectiveLineWidth} - the whole rule: honour, fall back,
 * clamp) plus the wiring's source shape, in the house style: the dynamic-state declaration on the
 * line variant only, the width as group state compared by the merge predicates and the batch state
 * tuple, and the issue seats at the drain and in the batch sink.
 */
class LineWidthHonourContractTest {

    private static final String VULKAN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";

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

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    // (1) With wideLines supported, an ask of 2.0 is drawn at 2.0: the effective width equals the
    // ask, which is also exactly the condition under which the accept path does not count the
    // batch as narrowed.
    @Test
    void askedWidthIsHonouredWhenTheDeviceSupportsWideLines() {
        float drawn = Lane2ImmediateRecorder.facet$effectiveLineWidth(2.0F, true, 1.0F, 8.0F);
        assertEquals(2.0F, drawn, "a 2.0 ask inside the range is drawn at 2.0, not narrowed to 1.0");
        assertTrue(Math.abs(2.0F - drawn) <= 0.01F,
                "drawn == asked is the no-narrowing condition the accept path tallies on");
    }

    // (2) Without wideLines the honest fallback is unchanged: drawn at 1.0, and drawn != asked is
    // what makes the narrowing tally increment.
    @Test
    void onePixelAndCountedAsNarrowedWithoutWideLines() {
        float drawn = Lane2ImmediateRecorder.facet$effectiveLineWidth(2.0F, false, 1.0F, 1.0F);
        assertEquals(1.0F, drawn, "a device created without wideLines draws lines one pixel wide");
        assertTrue(Math.abs(2.0F - drawn) > 0.01F,
                "drawn != asked is the narrowing condition the accept path tallies on");
    }

    // (3) The ask is clamped to the device range on both ends, and an ask that is not a positive
    // number never reaches the rasterizer.
    @Test
    void asksOutsideTheRangeClampToIt() {
        assertEquals(8.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(100.0F, true, 1.0F, 8.0F),
                "an ask above the range max clamps to the max");
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(0.25F, true, 1.0F, 8.0F),
                "an ask below the range min clamps to the min");
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(0.0F, true, 1.0F, 8.0F),
                "a zero ask draws at 1.0");
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(Float.NaN, true, 1.0F, 8.0F),
                "a NaN ask draws at 1.0");
    }

    @Test
    void theWidthPolicyIsMonotonicAndExactAtTheRangeEdges() {
        float previous = 0.0F;
        for (float asked = 0.0F; asked <= 16.0F; asked += 0.25F) {
            float drawn = Lane2ImmediateRecorder.facet$effectiveLineWidth(asked, true, 1.0F, 8.0F);
            assertTrue(drawn >= previous, "a wider ask never draws narrower: asked=" + asked);
            assertTrue(drawn >= 1.0F && drawn <= 8.0F, "the drawn width stays in range: " + drawn);
            previous = drawn;
        }
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(1.0F, true, 1.0F, 8.0F));
        assertEquals(8.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(8.0F, true, 1.0F, 8.0F));
        assertEquals(8.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(
                Float.POSITIVE_INFINITY, true, 1.0F, 8.0F),
                "an infinite ask clamps to the max rather than reaching the rasterizer");
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(-2.0F, true, 1.0F, 8.0F));
        assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(
                Float.NEGATIVE_INFINITY, true, 1.0F, 8.0F));
        // Without wideLines every ask, however small, draws at exactly 1.0.
        for (float asked : new float[] {0.5F, 1.0F, 2.0F, 100.0F}) {
            assertEquals(1.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(asked, false, 1.0F, 8.0F));
        }
        // A degenerate single-width range pins every honoured ask to that width.
        assertEquals(2.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(5.0F, true, 2.0F, 2.0F));
        assertEquals(2.0F, Lane2ImmediateRecorder.facet$effectiveLineWidth(0.5F, true, 2.0F, 2.0F));
    }

    // The width is dynamic state on the line variant only: one pipeline per drawing state serves
    // every honoured width, and the triangle/point variants do not declare a state they never set.
    @Test
    void lineVariantDeclaresTheWidthDynamicAndTheOthersDoNot() throws IOException {
        String pipeline = read(VULKAN + "VulkanImmediateColourRecordsPipeline.java");
        assertEquals(1, occurrences(pipeline, "VK_DYNAMIC_STATE_LINE_WIDTH)"),
                "the line width is declared dynamic exactly once (in the state list itself)");
        assertTrue(pipeline.contains("VK_DYNAMIC_STATE_DEPTH_BIAS, VK_DYNAMIC_STATE_LINE_WIDTH"),
                "the dynamic width rides the line variant's state list");
        assertTrue(pipeline.contains("VK_DYNAMIC_STATE_DEPTH_BIAS));"),
                "the non-line variants keep the original three dynamic states");
        // (the fallback branch's state list ends at the depth bias - no line width after it)
    }

    // The width is group state end to end: computed on the accept path, compared by both merge
    // predicates (a shared group would draw the second batch at the first batch's width), stamped
    // onto the group at close, and part of the batch state tuple the executor's state key names.
    @Test
    void widthRidesTheGroupFromAcceptToDraw() throws IOException {
        String recorder = read(VULKAN + "Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("drawnLineWidth = facet$effectiveLineWidth(askedWidth"),
                "the accept path computes the drawn width where the ask is read");
        assertFalse(recorder.contains("drawn=1.0 (device maximum"),
                "the pre-fix narrowing report (every wide ask drawn at 1.0) is gone");
        assertTrue(recorder.contains("this.currentGroupLineWidth == drawnLineWidth"),
                "the fast merge compares the width");
        assertTrue(recorder.contains("this.currentGroupLineWidth != drawnLineWidth"),
                "the split predicate compares the width");
        assertTrue(recorder.contains("group.lineWidth = this.currentGroupLineWidth;"),
                "the close stamps the width onto the group");
        assertTrue(recorder.contains("&& facet$sameLineWidth(a, b);"),
                "the batch state tuple compares the width for line groups");

        String group = read(VULKAN + "ImmediateGroup.java");
        assertTrue(group.contains("public float lineWidth = 1.0f;"),
                "the group carries its width, defaulting to 1.0");
    }

    // The issue seats: the drain sets the group's width once, at the fallback seat - after the
    // batch capture attempt and after the segment flush that seat performs, whose execution ends
    // on its own last entry's state - so the direct draws that follow read this group's width.
    // A captured group never reaches that seat: the batch sink sets its width at state changes
    // and re-issues it when a line twin binds, and the offload packet carries the width to the
    // worker's sink. The drain used to also issue before the capture attempt; no draw read that
    // issuance (the captured route re-issues in its own buffer, the fallback re-issues after the
    // flush), so #1822 removed it and this test now pins the single fallback issuance.
    @Test
    void widthIsIssuedAtTheDrainAndInTheBatchSink() throws IOException {
        String recorder = read(VULKAN + "Lane2ImmediateRecorder.java");
        assertTrue(occurrences(recorder, "vkCmdSetLineWidth") >= 3,
                "the width is set at the drain helper and at the sink's two seats");
        assertEquals(1, occurrences(recorder, "facet$issueGroupLineWidth(group, prepared);"),
                "the drain issues the width once, at the fallback seat after the segment flush");
        int capture = recorder.indexOf("batchCaptured = facet$tryCaptureBatchGroup(");
        int fallbackIssue = recorder.indexOf("facet$issueGroupLineWidth(group, prepared);");
        assertTrue(capture >= 0 && fallbackIssue > capture,
                "the drain's only width issuance sits after the capture attempt, at the fallback seat");
        assertTrue(recorder.contains("if (this.twin.lines && this.boundStateKey >= 0)"),
                "a line twin's bind re-issues the current state's width");
    }
}
