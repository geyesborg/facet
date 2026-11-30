package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the line-stream dump (R-134): the hook sits in the immediate
 * batch body at the last point where the offered block is still the stream as
 * received - after the state is materialised, before the append dispatch copies the
 * block or bakes the model view into it - and it is gated on the line modes of the
 * {@code POSITION_COLOR} family alone, so an armed run dumps exactly the family the
 * selection outline arrives in. The mechanisms live inside a device-bound method, so
 * - like {@link AtlasWriteJournalWiringTest} - these pins are by source shape.
 */
class LineStreamDumpWiringTest {

    private static final String RECORDER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java";
    private static final String DUMP =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/LineStreamDump.java";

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

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void dumpIsArmedByItsOwnPropertyAndPrintsItsMarker() throws IOException {
        String dump = read(DUMP);

        assertTrue(dump.contains("DebugProps.bool(\"celtium.debug.lineStreamDump\")"),
                "the dump arms on its own default-off property, through the shared switch parse");
        assertTrue(dump.contains("CELTIUM_LINE_STREAM"),
                "the dump prints under its index marker");
    }

    @Test
    void hookIsSingleAndGatedOnLineColourBatches() throws IOException {
        String recorder = read(RECORDER);

        assertEquals(1, occurrences(recorder, "LineStreamDump.noteLineBatch"),
                "the recorder notes each accepted batch at exactly one seat");
        assertTrue(recorder.contains("LineStreamDump.enabled() && formatId == VulkanImmediateFormats.POSITION_COLOR"),
                "the hook is gated on the dump being armed and the POSITION_COLOR family");
        assertTrue(recorder.contains("VulkanImmediateDrawer.isLineMode(drawMode)"),
                "the hook is gated on the line modes");
    }

    @Test
    void hookReadsTheStreamBeforeTheAppendCopiesIt() throws IOException {
        String recorder = read(RECORDER);
        int body = recorder.indexOf("boolean submitImmediateBatchBody(Object vertexFormat");
        int hook = recorder.indexOf("LineStreamDump.noteLineBatch");
        int append = recorder.indexOf("boolean appended = retained != null", body);

        assertTrue(body >= 0 && hook > body,
                "the hook lives inside the batch body");
        assertTrue(append > hook,
                "the hook reads the offered block before the append dispatch copies or bakes it");
        String between = recorder.substring(hook, append);
        assertTrue(between.contains("celtium$materializeOfferState()")
                        || recorder.substring(body, hook).contains("celtium$materializeOfferState()"),
                "the captured state is materialised on the way to the hook, so the dump's state columns are the batch's own");
    }
}
