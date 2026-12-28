package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next41 bundle: the three remaining seats of the
 * next39 census (ranks 2, 5 and 8), re-censused at 8762629ee and converted
 * only where the premise check held.
 *
 * <ul>
 *   <li>Rank 2, {@code TerrainSectionStore} raw columns: {@code doUpload}
 *       cloned the three concatenated columns on retention because callers
 *       own the arrays they hand in and the parity contract re-reads them
 *       unpermuted after the in-place face bucketing. That premise does
 *       not hold for the raw path: {@code concatenatedAux} /
 *       {@code midTexCoords} / {@code midBlockColumn} build fresh arrays
 *       inside {@code uploadRaw} that never escape the call, and a repeat
 *       upload of the same carrier builds new ones. {@code uploadRaw}
 *       therefore passes {@code columnsAdopted=true} and the resident
 *       adopts those three arrays; the object path keeps the clone, and the
 *       staged path also passes {@code columnsAdopted=true} because its
 *       producer builds the columns fresh per descriptor.</li>
 *   <li>Rank 5, {@code PackAttachments.halfResPool}: a
 *       {@code Map<Long, HalfResScratch>} boxed a key on every lookup
 *       (per output per half-res pass, plus the two state-snapshot
 *       walks). It is now a fastutil
 *       {@code Long2ObjectLinkedOpenHashMap} - primitive {@code get(long)}
 *       and the same insertion-order iteration the snapshot capture
 *       walks.</li>
 *   <li>Rank 8, {@code PackFrameExecutor.readBackTimings}: the shadow
 *       judge boxed a {@code Long} out of the primitive
 *       {@code StageTimingSums} scratch and unboxed it on the next line;
 *       it now reads via {@code containsKey} + {@code getOrDefault}.
 *       {@code StageTimingSums.putAllInto} is deliberately NOT converted:
 *       the published {@code stageTimingsNanos} map's
 *       {@code Map<String, Long>} type is the public contract of
 *       {@code stageTimingsNanos()} and
 *       {@code GpuPassTimingReport.printIfDue}, and its values change on
 *       essentially every harvested frame.</li>
 * </ul>
 *
 * <p>Structural-pin justification (AGENTS.md): these seats run against a
 * live Vulkan device (attachment pool, timestamp harvest) or inside the
 * store's slab residency, so the converted shapes themselves are the
 * allocation contract. The raw path's behavioural parity (contents and
 * face-bucketing permutation of the retained columns) is executed by
 * {@code TerrainSectionStoreTest}'s raw/list parity suite, and the
 * timing sums' behaviour by {@code Pack1822Next29ContractTest}.
 */
class Pack1822Next41ContractTest {

    private static final String ATTACHMENTS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java";
    private static final String EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";
    private static final String STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p).replace("\r\n", "\n");
    }

    @Test
    void halfResPoolHasPrimitiveLongKeys() throws IOException {
        String src = read(ATTACHMENTS);
        assertFalse(src.contains("Map<Long, HalfResScratch> halfResPool"),
                "the half-res pool must not box its keys through Map<Long, _>");
        assertTrue(src.contains("Long2ObjectLinkedOpenHashMap<HalfResScratch> halfResPool"),
                "the pool is the linked fastutil primitive-key map");
        assertTrue(src.contains("halfResPool.long2ObjectEntrySet()"),
                "snapshot capture walks the primitive entry set");
        assertTrue(src.contains("e.getLongKey()"),
                "snapshot capture reads keys without unboxing");
    }

    @Test
    void rawAndStagedUploadsAdoptFreshColumnsAndObjectPathStillClones() throws IOException {
        String src = read(STORE);
        int rawStart = src.indexOf("public synchronized SectionDesc uploadRaw(");
        assertTrue(rawStart >= 0, "uploadRaw must be present");
        int rawCall = src.indexOf("return doUpload(", rawStart);
        assertTrue(rawCall > rawStart, "uploadRaw must call the shared doUpload seat");
        int rawCallEnd = src.indexOf(";", rawCall);
        String rawCallText = src.substring(rawCall, rawCallEnd);
        assertTrue(rawCallText.contains("legacyUploadIO"),
                "uploadRaw must use the store's reusable legacy upload seat");
        assertTrue(rawCallText.contains("raw.preparedFaceCounts()"),
                "uploadRaw passes the carrier's prepared face counts");
        assertTrue(rawCallText.endsWith("timelineValue, true)"),
                "uploadRaw still passes the caller's timeline with columnsAdopted=true");
        int stagedStart = src.indexOf("public synchronized SectionDesc uploadStaged(");
        assertTrue(stagedStart >= 0, "uploadStaged must be present");
        int stagedCall = src.indexOf("return doUpload(", stagedStart);
        assertTrue(stagedCall > stagedStart, "uploadStaged must call the shared doUpload seat");
        int stagedCallEnd = src.indexOf(";", stagedCall);
        String stagedCallText = src.substring(stagedCall, stagedCallEnd);
        assertTrue(stagedCallText.endsWith("timelineValue, true)"),
                "uploadStaged adopts its freshly built columns with columnsAdopted=true");
        assertTrue(src.contains("columnsAdopted ? mcEntityIds : mcEntityIds.clone()"),
                "the aux column is adopted only on the fresh-column paths");
        assertTrue(src.contains("columnsAdopted ? midTexCoords : midTexCoords.clone()"),
                "the mid-texcoord column is adopted only on the fresh-column paths");
        assertTrue(src.contains("columnsAdopted ? midBlock : midBlock.clone()"),
                "the mid-block column is adopted only on the fresh-column paths");
        assertTrue(src.contains("timelineValue, false);"),
                "the object upload path keeps the cloning default");
    }

    @Test
    void shadowJudgeReadsTheSumsPrimitively() throws IOException {
        String src = read(EXECUTOR);
        assertFalse(src.contains("Long renderedShadow = sums.get(\"shadow\")"),
                "the shadow judge must not box the primitive sums");
        assertTrue(src.contains("shadowWindowRenderedNanos += sums.getOrDefault(\"shadow\", 0L)"),
                "rendered frames accumulate the primitive shadow sum");
    }

    @Test
    void publishedTimingsMapKeepsItsPublicShape() throws IOException {
        String src = read(EXECUTOR);
        assertTrue(src.contains("private final Map<String, Long> stageTimingsNanos"),
                "the published timings map type is a public contract and stays");
        assertTrue(src.contains("public Map<String, Long> stageTimingsNanos()"),
                "the accessor keeps its published shape");
    }
}
