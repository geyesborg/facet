package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fallback census' contract (symptom-5 discrimination): every image
 * binding the executor answers with the 1x1 white fallback - or, for a
 * storage binding, the storage placeholder - is counted in the
 * {@link PackTextures} census, split by why the resolution failed, with the
 * first frame that fell, and the five readings print on the FACET_VERIFY
 * summary. The split is the discrimination: an environment-owned spelling
 * (atlas, lightmap) the environment answered empty is a null supply, the
 * terrain gtexture's live hypothesis; a recorded name nothing answers is
 * unresolved; a binding with no recorded name is neither.
 */
class PackFallbackCensusContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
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

    @Test
    void eachReasonMovesItsOwnCounterAndTheTotal() {
        long total = PackTextures.fallbackTotal();
        long nullSupply = PackTextures.fallbackNullSupply();
        long unresolved = PackTextures.fallbackNameUnresolved();
        long other = PackTextures.fallbackOther();
        PackTextures.noteFallback(PackTextures.FallbackReason.NULL_SUPPLY, 1L);
        PackTextures.noteFallback(PackTextures.FallbackReason.NAME_UNRESOLVED, 1L);
        PackTextures.noteFallback(PackTextures.FallbackReason.OTHER, 1L);
        assertEquals(total + 3, PackTextures.fallbackTotal(),
                "every noted fall advances the total");
        assertEquals(nullSupply + 1, PackTextures.fallbackNullSupply(),
                "a null-supply fall advances only its own counter");
        assertEquals(unresolved + 1, PackTextures.fallbackNameUnresolved(),
                "an unresolved-name fall advances only its own counter");
        assertEquals(other + 1, PackTextures.fallbackOther(),
                "an other fall advances only its own counter");
    }

    @Test
    void firstFallSticksAsTheFirstFrame() {
        long firstBefore = PackTextures.fallbackFirstFrame();
        long stamp = firstBefore == -1L ? 777L : firstBefore + 100_000L;
        PackTextures.noteFallback(PackTextures.FallbackReason.OTHER, stamp);
        assertEquals(firstBefore == -1L ? 777L : firstBefore,
                PackTextures.fallbackFirstFrame(),
                "the first frame that fell is never overwritten by a later fall");
    }

    @Test
    void verifySummaryCarriesTheFallbackCensus() {
        String summary = ShaderPackRuntime.verifySummary();
        assertTrue(summary.contains(" packFallbacks=" + PackTextures.fallbackTotal()),
                "the summary prints the fallback total: " + summary);
        assertTrue(summary.contains(
                        " packFallbackNullSupply=" + PackTextures.fallbackNullSupply()),
                "the summary prints the null-supply split: " + summary);
        assertTrue(summary.contains(
                        " packFallbackNameUnresolved=" + PackTextures.fallbackNameUnresolved()),
                "the summary prints the unresolved-name split: " + summary);
        assertTrue(summary.contains(" packFallbackOther=" + PackTextures.fallbackOther()),
                "the summary prints the other split: " + summary);
        assertTrue(summary.contains(
                        " packFallbackFirstFrame=" + PackTextures.fallbackFirstFrame()),
                "the summary prints the first fallen frame: " + summary);
    }

    @Test
    void everyTerminalFallbackBranchNotesTheCensus() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int write = executor.indexOf("private PackDescriptorManager.Write imageWrite(");
        int helper = executor.indexOf("private void noteImageFallback");
        assertTrue(write >= 0 && helper > write, "imageWrite / census helper not found");
        String body = executor.substring(write, helper);
        assertEquals(3, occurrences(body, "noteImageFallback(name,"),
                "each of the three terminal fallback branches notes the census exactly once");
        int storage = body.indexOf("DescriptorBindingPlan.Kind.STORAGE_IMAGE");
        int storageNote = body.indexOf("noteImageFallback(name, true);");
        int sampled = body.indexOf("DescriptorBindingPlan.Kind.SAMPLED_IMAGE");
        int sampledNote = body.indexOf("noteImageFallback(name, false);");
        int combinedNote = body.indexOf("noteImageFallback(name, false);", sampledNote + 1);
        int combinedFallback = body.indexOf("PackTextures.TextureImage fallback = textures.fallback(declaredType);");
        assertTrue(storage >= 0 && storageNote > storage && sampled > storageNote,
                "the storage placeholder branch notes the census as a storage fall");
        assertTrue(sampledNote > sampled && combinedNote > sampledNote
                        && combinedFallback > combinedNote,
                "the sampled and combined fallback branches each note the census before falling");
    }

    @Test
    void classifierMapsTheBranchesToTheCensusReasons() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int helper = executor.indexOf("private void noteImageFallback");
        int dummy = executor.indexOf("/** The executor's dummy storage buffer");
        assertTrue(helper >= 0 && dummy > helper, "census helper not found");
        String body = executor.substring(helper, dummy);
        assertTrue(body.contains("name == null")
                        && body.contains("PackTextures.FallbackReason.OTHER"),
                "a binding with no recorded name classifies as OTHER");
        assertTrue(body.contains("PackFrameEnvironment.isAtlasTextureName(name)")
                        && body.contains("PackFrameEnvironment.isLightmapTextureName(name)")
                        && body.contains("PackTextures.FallbackReason.NULL_SUPPLY"),
                "an environment-owned spelling classifies as NULL_SUPPLY");
        assertTrue(body.contains("PackTextures.FallbackReason.NAME_UNRESOLVED"),
                "a recorded name nothing answers classifies as NAME_UNRESOLVED");
        assertTrue(body.contains("PackTextures.noteFallback(reason, currentFrameId);"),
                "the classification is recorded with the frame in flight");
    }

    @Test
    void censusAdvancesAtTheOneRecordingSeat() throws IOException {
        String textures = source("org/soutalab/facet/vulkan/pack/PackTextures.java");
        assertEquals(1, occurrences(textures, "FALLBACK_TOTAL.incrementAndGet()"),
                "the total advances at the one recording seat only");
        assertEquals(1, occurrences(textures, "FALLBACK_NULL_SUPPLY.incrementAndGet()"),
                "the null-supply split advances at the one recording seat only");
        assertEquals(1, occurrences(textures, "FALLBACK_NAME_UNRESOLVED.incrementAndGet()"),
                "the unresolved-name split advances at the one recording seat only");
        assertEquals(1, occurrences(textures, "FALLBACK_OTHER.incrementAndGet()"),
                "the other split advances at the one recording seat only");
        assertEquals(1, occurrences(textures, "FALLBACK_FIRST_FRAME.compareAndSet(-1L, frameId)"),
                "the first frame is claimed once, at the one recording seat");
    }
}
