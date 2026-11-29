package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the R-125 atlas write journal: every pixel-write seat in
 * {@link VulkanGlTexture} notes the journal (so a route that writes the watched image
 * cannot skip the record), the journal arms on the atlas mirror before the establishment
 * supply runs and the establishment mark lands after it, and the verification summary
 * splices the journal unconditionally. The mechanisms live inside device-bound methods,
 * so - like {@link TextureCensusWiringTest} - these pins are by source shape.
 */
class AtlasWriteJournalWiringTest {

    private static final String TEXTURE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java";
    private static final String READ_SIDE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java";
    private static final String REGISTRY =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanTextureRegistry.java";
    private static final String DIAGNOSTICS =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java";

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
    void everyPixelWriteSeatNotesTheJournal() throws IOException {
        String texture = read(TEXTURE);
        // The copy funnel has two validated seats: the level-0 whole copy and the
        // per-level copy it delegates to.
        assertEquals(2, occurrences(texture, "journalNote(\"copy\""));
        assertEquals(1, occurrences(texture, "journalNote(\"patch\""));
        assertEquals(1, occurrences(texture, "journalNote(\"deferred\""));
        assertEquals(1, occurrences(texture, "journalNote(\"blitChain\""));
        assertEquals(1, occurrences(texture, "journalNote(\"blitRect\""));
        assertEquals(1, occurrences(texture, "journalNote(\"clear\""));
    }

    @Test
    void theJournalArmsBeforeEstablishmentAndMarksAfterIt() throws IOException {
        String readSide = read(READ_SIDE);
        int watch = readSide.indexOf("AtlasWriteJournal.watch(image, atlasId);");
        int establish = readSide.indexOf("funnel.celtium$establishAtlasImage(atlasId, image, \"atlas\");");
        int mark = readSide.indexOf("AtlasWriteJournal.markEstablished();");
        assertTrue(watch >= 0 && establish > watch && mark > establish,
                "watch=" + watch + " establish=" + establish + " mark=" + mark);
    }

    @Test
    void imageForWatchesBothTheHitAndTheCreation() throws IOException {
        String registry = read(REGISTRY);
        assertEquals(2, occurrences(registry, "AtlasWriteJournal.watch("));
    }

    @Test
    void theVerificationSummarySplicesTheJournal() throws IOException {
        String diagnostics = read(DIAGNOSTICS);
        assertEquals(1, occurrences(diagnostics, "AtlasWriteJournal.summary()"));
    }
}
