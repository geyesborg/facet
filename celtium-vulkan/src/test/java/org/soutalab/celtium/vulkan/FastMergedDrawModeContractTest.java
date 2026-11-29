package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fast-merge predicate compares the draw mode, as the slow predicate always did
 * (diagnosis {@code SELECTION-DIAGONAL-DIAGNOSIS-2026-11-29} section 5; slice
 * {@code v040/fastmerged-drawmode-fix}). Pinned by source reading in the house style
 * (see {@link Bh09LateScissorRemovalContractTest}), plus the behavioural premise that
 * makes the term necessary.
 *
 * <p>The defect: the group-open (slow) predicate splits on
 * {@code currentGroupDrawMode != drawMode}, but the fast-merge predicate
 * {@code fastMerged} in {@code submitImmediateBatch} compared format, texture and the
 * state key only. The state key separates lines from non-lines with its single
 * {@link Lane2ImmediateRecorder#LINE_KEY_BIT} and nothing finer, so a GL_LINES,
 * GL_LINE_STRIP and GL_LINE_LOOP batch of one format and state carry the same key.
 * Two such batches in a row under one state therefore fast-merged, and the second was
 * re-expanded in the open group's mode - the sibling of the state-key incident the
 * recorder's own docs record, where a quad drawn through the line pipeline became its
 * two opposing edges and its diagonal. The selection-box scene that prompted the
 * diagnosis offered no GL_LINES batch, so the defect was latent there; this test pins
 * the fix ahead of a scene that does offer one.
 */
class FastMergedDrawModeContractTest {

    private static final String RECORDER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java";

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

    /**
     * The {@code fastMerged} expression, from its declaration to its last term. The
     * window cannot end at the first semicolon: a comment inside the expression (the
     * texture-freshness explanation) contains one, before the last term.
     */
    private static String fastMergedWindow(String recorder) {
        int start = recorder.indexOf("boolean fastMerged =");
        assertTrue(start >= 0, "the fast-merge predicate is present");
        String lastTerm = "celtium$groupTextureUnchanged(boundTexture);";
        int end = recorder.indexOf(lastTerm, start);
        assertTrue(end > start, "the fast-merge predicate ends with the texture-freshness term");
        return recorder.substring(start, end + lastTerm.length());
    }

    @Test
    void theFastMergePredicateComparesTheDrawMode() throws IOException {
        String fast = fastMergedWindow(read(RECORDER));
        assertTrue(fast.contains("this.currentGroupDrawMode == drawMode"),
                "a batch whose mode differs from the open group's must not fast-merge, in either direction");
        // The fix adds the term; it must not displace the terms that were already there.
        assertTrue(fast.contains("this.currentGroupFormatId == formatId"),
                "the format term survives");
        assertTrue(fast.contains("this.currentGroupTexture == boundTexture"),
                "the texture term survives");
        assertTrue(fast.contains("this.currentGroupStateKey == stateKey"),
                "the state-key term survives");
        assertTrue(fast.contains("celtium$groupMaterialMatches(formatId)"),
                "the material mirror survives");
        assertTrue(fast.contains("celtium$groupTextureUnchanged(boundTexture)"),
                "the texture-freshness term survives");
    }

    @Test
    void theFastTermMirrorsTheSlowPredicate() throws IOException {
        String recorder = read(RECORDER);
        int slow = recorder.indexOf("if (NO_MERGE || retained != null");
        assertTrue(slow >= 0, "the slow group-open predicate is present");
        String slowWindow = recorder.substring(slow, Math.min(recorder.length(), slow + 2600));
        assertTrue(slowWindow.contains("this.currentGroupDrawMode != drawMode"),
                "the slow predicate still splits on the draw mode - the fast term is its mirror");
        assertTrue(recorder.contains("this.mergeRefusal(\"draw-mode\")"),
                "the merge census still names the draw-mode refusal");
    }

    @Test
    void theComparedFieldIsTheOpeningBatchsMode() throws IOException {
        // The equality only means what the slow predicate means if the field is stamped
        // from the batch that opened the group and carried onto the group at close.
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("this.currentGroupDrawMode = drawMode;"),
                "the group opens with its first batch's mode");
        assertTrue(recorder.contains("group.drawMode = this.currentGroupDrawMode;"),
                "the closed group is stamped with that mode for the re-expansion");
    }

    @Test
    void theThreeLineModesShareTheOneLineBit() {
        // The premise, behaviourally: three distinct GL modes, all line modes, and the
        // key has exactly one bit to tell lines from non-lines - so the key alone can
        // never separate them, and dropping the predicate term reopens the defect.
        assertNotEquals(GL11.GL_LINES, GL11.GL_LINE_STRIP);
        assertNotEquals(GL11.GL_LINES, GL11.GL_LINE_LOOP);
        assertNotEquals(GL11.GL_LINE_STRIP, GL11.GL_LINE_LOOP);
        assertTrue(VulkanImmediateDrawer.isLineMode(GL11.GL_LINES));
        assertTrue(VulkanImmediateDrawer.isLineMode(GL11.GL_LINE_STRIP));
        assertTrue(VulkanImmediateDrawer.isLineMode(GL11.GL_LINE_LOOP));
        assertEquals(1, Long.bitCount(Lane2ImmediateRecorder.LINE_KEY_BIT),
                "one bit separates lines from non-lines; nothing separates the line modes in the key");
    }
}
