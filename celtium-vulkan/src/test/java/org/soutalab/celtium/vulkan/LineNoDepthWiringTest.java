package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the line no-depth switch (R-134): the edit sits at the same seat as
 * the sky plane's no-depth switch - inside the batch body, on the captured values, after the
 * offer key is taken and before the line flag is set on it - because that is the one point
 * where editing the captured depth slot rekeys the batch into its own group without touching
 * the live GL state the rest of the frame reads. The mechanism lives inside a device-bound
 * method, so - like {@link LineStreamDumpWiringTest} - these pins are by source shape.
 */
class LineNoDepthWiringTest {

    private static final String RECORDER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java";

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
    void switchIsArmedByItsOwnDefaultOffProperty() throws IOException {
        String recorder = read(RECORDER);

        assertEquals(1, occurrences(recorder, "Boolean.getBoolean(\"celtium.debug.lineNoDepth\")"),
                "the switch arms on its own property, read once");
        assertTrue(recorder.contains("celtium$lineNoDepthTarget(int formatId, int drawMode, int vertexCount)"),
                "the target gate is a named predicate the behaviour test can pin");
    }

    @Test
    void editIsSingleAndSeatedBetweenTheKeyAndTheLineFlag() throws IOException {
        String recorder = read(RECORDER);

        assertEquals(1, occurrences(recorder,
                        "LINE_NO_DEPTH && celtium$lineNoDepthTarget(formatId, drawMode, vertexCount)"),
                "the edit is applied at exactly one seat");
        int body = recorder.indexOf("boolean submitImmediateBatchBody(Object vertexFormat");
        int key = recorder.indexOf("long stateKey = celtium$offerStateKey(formatId)", body);
        int edit = recorder.indexOf(
                "LINE_NO_DEPTH && celtium$lineNoDepthTarget(formatId, drawMode, vertexCount)", body);
        int lineFlag = recorder.indexOf("stateKey |= LINE_KEY_BIT", body);
        assertTrue(body >= 0 && key > body, "the offer key is taken inside the batch body");
        assertTrue(edit > key, "the edit follows the key it replaces");
        assertTrue(lineFlag > edit,
                "the line flag is set after the edit, so the rekeyed value is the one that carries it");

        String block = recorder.substring(edit, lineFlag);
        int materialise = block.indexOf("celtium$materializeOfferState()");
        int clear = block.indexOf("state[3] = 0");
        int rekey = block.indexOf("stateKey = celtium$stateKey(formatId, state)");
        assertTrue(materialise >= 0 && clear > materialise,
                "the captured values are materialised before the depth slot is cleared");
        assertTrue(rekey > clear, "the key is recomputed from the edited values");
    }
}
