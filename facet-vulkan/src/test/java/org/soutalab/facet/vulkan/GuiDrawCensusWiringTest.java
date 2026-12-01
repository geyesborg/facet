package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for R-118's GUI draw census: the gate is the tree's one boolean parse,
 * and every seat that touches the census sits behind an {@code if (GuiDrawCensus.ENABLED)}
 * guard, so a run without the switch pays one static-final boolean read per seat and
 * nothing else - no stack capture, no bounds work, no allocation. The seats themselves are
 * pinned so a refactor cannot quietly move the census off the accept path, the queueing
 * path or the Lane 3 acceptance point.
 */
class GuiDrawCensusWiringTest {

    private static final String CENSUS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GuiDrawCensus.java";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    /** The source between two markers, so a pin can speak about one method's body. */
    private static String slice(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        assertTrue(start >= 0, "start marker missing: " + startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "end marker missing after start: " + endMarker);
        return text.substring(start, end);
    }

    /** Every occurrence of {@code call} must be preceded, within {@code window} chars, by the gate. */
    private static void assertGuarded(String text, String call, int window) {
        int count = 0;
        for (int at = text.indexOf(call); at >= 0; at = text.indexOf(call, at + call.length())) {
            count++;
            String before = text.substring(Math.max(0, at - window), at);
            assertTrue(before.contains("GuiDrawCensus.ENABLED"),
                    "unguarded census call at index " + at + ": ..." + before);
        }
        assertTrue(count > 0, "census call missing entirely: " + call);
    }

    @Test void gateIsTheSharedBooleanParse() throws IOException {
        String census = read(CENSUS);
        assertTrue(census.contains(
                "public static final boolean ENABLED = DebugProps.bool(\"facet.debug.guiDrawCensus\");"),
                "the gate must resolve through DebugProps under facet.debug.guiDrawCensus");
    }

    @Test void acceptPathCapturesTheStackAndNotesAtCloseBehindTheGate() throws IOException {
        String recorder = read(RECORDER);
        assertGuarded(recorder, "GuiDrawCensus.callerStack()", 400);
        assertGuarded(recorder, "GuiDrawCensus.noteGroup(", 400);
        String close = slice(recorder, "void closeCurrentImmediateGroupBody()", "void discardImmediateGroups()");
        assertTrue(close.contains(
                "GuiDrawCensus.noteGroup(\"lane2\", this.frame.frameId, group, this.currentGroupCensusStack)"),
                "the accept path must note the closed group with its opening stack");
    }

    @Test void queueingPathNotesBehindTheGate() throws IOException {
        String recorder = read(RECORDER);
        String queue = slice(recorder, "void facet$queueImmediateGroup(ImmediateGroup group)",
                "void facet$retainQueuedImmediateGroups");
        assertTrue(queue.contains("GuiDrawCensus.noteGroup(\"lane2q\", this.frame.frameId, group, null)"),
                "the queueing path must note groups that bypass the accept path");
    }

    @Test void sinkNotesAcceptedDrawsBehindTheGate() throws IOException {
        String sink = read(SINK);
        assertGuarded(sink, "GuiDrawCensus.noteLane3Draw(", 400);
        String submit = slice(sink, "public void submitDraw(", "private void emitHeldMainDraw(");
        assertTrue(submit.contains("GuiDrawCensus.noteLane3Draw(state, vertices, draw)"),
                "the sink must note each accepted draw once, before the direct/held split");
    }
}
