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
 * cannot skip the record), every registry door that creates or fills a mirror arms the
 * journal before its fill runs (so the establishment supply itself lands in the record,
 * not just the writes after it), the journal arms on the atlas mirror before the
 * establishment supply runs and the establishment mark lands after it, and the
 * verification summary splices the journal unconditionally. The mechanisms live inside
 * device-bound methods, so - like {@link TextureCensusWiringTest} - these pins are by
 * source shape.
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

    /** The source between two markers, so a pin can speak about one method's body. */
    private static String slice(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(start >= 0, "start marker not found: " + startMarker);
        assertTrue(end > start, "end marker not found after start: " + endMarker);
        return text.substring(start, end);
    }

    /** Asserts the journal arms inside {@code door} before that door's fill runs. */
    private static void assertArmsBeforeFill(String door, String watchCall, String... fillCalls) {
        int watch = door.indexOf(watchCall);
        assertTrue(watch >= 0, "door does not arm the journal: " + watchCall);
        for (String fillCall : fillCalls) {
            int fill = door.indexOf(fillCall);
            assertTrue(fill > watch, "fill " + fillCall + " is not after the arming at " + watch);
        }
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
        String imageFor = slice(registry,
                "public VulkanGlTexture imageFor(int glTextureId",
                "boolean hasMirrorEntry(int glTextureId)");
        assertEquals(2, occurrences(imageFor, "AtlasWriteJournal.watch("));
    }

    /**
     * The repair for XA-DISCRIMINATOR-VERDICTS-2026-11-29 judgment 1: the journal used to
     * arm only in imageFor and the atlas refresh, while a mirror is normally established
     * through the registry's fill doors first - so the establishment supply finished
     * before either arming seat ran and the record showed writes=0 for a run whose
     * symptom had reproduced. Every door that creates or fills a mirror now arms the
     * journal before its fill, which is what puts the establishment supply in the head.
     */
    @Test
    void everyRegistryDoorArmsTheJournalBeforeItFills() throws IOException {
        String registry = read(REGISTRY);
        // The whole registry holds exactly the eight arming calls the doors below make:
        // two in imageFor and one in each other door. A new fill door that forgets to arm
        // moves this count or leaves its slice below without a watch.
        assertEquals(8, occurrences(registry, "AtlasWriteJournal.watch("));

        assertArmsBeforeFill(
                slice(registry,
                        "int createTexture2d(int width, int height, boolean nearestFilter,"
                                + " java.nio.ByteBuffer rgba,",
                        "private int materializedStandalone;"),
                "AtlasWriteJournal.watch(texture, id);",
                "texture.uploadFromNamedImage(id, width, height, rgba)");

        assertArmsBeforeFill(
                slice(registry,
                        "public VulkanGlTexture materializeAllocated(int glTextureId)",
                        "Records that the whole image has been filled"),
                "AtlasWriteJournal.watch(texture, glTextureId);",
                "texture.uploadFromNamedImage(glTextureId, width, height, zeros)");

        assertArmsBeforeFill(
                slice(registry,
                        "private boolean fillFromCapture(int glTextureId",
                        "private VulkanGlTexture fromImage("),
                "AtlasWriteJournal.watch(entry.texture, glTextureId);",
                "entry.texture.uploadCapturedLevels(");

        assertArmsBeforeFill(
                slice(registry,
                        "private VulkanGlTexture fromImage(int glTextureId",
                        "public static int toRgba("),
                "AtlasWriteJournal.watch(texture, glTextureId);",
                "texture.uploadFromNamedImage(glTextureId, width, height, rgba)");

        assertArmsBeforeFill(
                slice(registry,
                        "public boolean announceFullPixels(int glTextureId",
                        "private java.nio.ByteBuffer announceScratch("),
                "AtlasWriteJournal.watch(entry.texture, glTextureId);",
                "entry.texture.uploadFromNamedImage(glTextureId, width, height, levelBytes[0])",
                "entry.texture.uploadPatchedLevels(");

        assertArmsBeforeFill(
                slice(registry,
                        "public boolean applyAnnouncedTo(VulkanGlTexture target, int glTextureId)",
                        "{@return the readback refreshes by origin}"),
                "AtlasWriteJournal.watch(target, glTextureId);",
                "target.uploadFromImage(");
    }

    @Test
    void theVerificationSummarySplicesTheJournal() throws IOException {
        String diagnostics = read(DIAGNOSTICS);
        assertEquals(1, occurrences(diagnostics, "AtlasWriteJournal.summary()"));
    }
}
