/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract tests for L2 C-12 per-draw fixed-cost reductions in {@link PackLane2Windows}
 * and {@link PackFrameExecutor} (q-facet-v040-0765).
 */
class Lane2PerDrawReductionContractTest {

    private static final String WINDOWS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java";
    private static final String SESSION =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/Lane2CaptureSession.java";
    private static final String EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";

    private static String readSource(String relPath) throws IOException {
        Path p = Path.of(relPath);
        if (!Files.exists(p)) {
            p = Path.of("..").resolve(relPath);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signaturePrefix) {
        int start = source.indexOf(signaturePrefix);
        assertTrue(start >= 0, "missing method: " + signaturePrefix);
        int open = source.indexOf('{', start);
        assertTrue(open >= 0, "missing body brace for: " + signaturePrefix);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(open, i + 1);
                }
            }
        }
        fail("unterminated method: " + signaturePrefix);
        return "";
    }

    @Test
    @DisplayName("tryDraw stages 352B draw record in L1 scratch and commits with one sequential copy")
    void tryDrawUsesL1DrawRecordScratchAndSingleCommit() throws IOException {
        String body = methodBody(readSource(WINDOWS), "private Lane2CaptureLedger.SkipReason tryDraw(");
        assertTrue(body.contains("executor.reserveWindowDrawIndex(slot)"),
                "tryDraw must reserve record index without allocating WindowDraw/slice");
        assertTrue(body.contains("executor.windowDrawTemplate(slot, slice)"),
                "tryDraw must copy template into L1 drawRecordScratch");
        assertTrue(body.contains("patchUniforms(drawRecordScratch,"),
                "patchUniforms must write into L1 drawRecordScratch instead of WC GPU memory");
        assertTrue(body.contains("executor.commitWindowDrawRecord(recordIndex, drawRecordScratch)"),
                "tryDraw must commit 352B record with one sequential copy");
        assertFalse(body.contains("executor.nextWindowDraw("),
                "tryDraw must not allocate WindowDraw/MemorySegment slice per draw");
    }

    @Test
    @DisplayName("tryDraw checks O(1) stagedIdx cache before PackRepackCache.lookupProbe")
    void tryDrawProbesCrossPassStagedCacheBeforeRepackCache() throws IOException {
        String body = methodBody(readSource(WINDOWS), "private Lane2CaptureLedger.SkipReason tryDraw(");
        int stagedIdx = body.indexOf("findCachedStagedVertexIndex(input.id(), attributes)");
        int cacheProbe = body.indexOf("cache.lookupProbe(");
        assertTrue(stagedIdx >= 0 && cacheProbe > stagedIdx,
                "O(1) cross-pass staged index lookup must run ahead of repack cache hashing/probe");
    }

    @Test
    @DisplayName("tryDraw stages CPU vertex repack in L1 scratch and uses nvkCmdBindVertexBuffers")
    void tryDrawStagesCpuRepackInL1AndUsesNativeVboBind() throws IOException {
        String body = methodBody(readSource(WINDOWS), "private Lane2CaptureLedger.SkipReason tryDraw(");
        assertTrue(body.contains("ensureRepackScratch("),
                "CPU vertex repack must write into L1 scratch array instead of strided WC GPU memory");
        assertTrue(body.contains("executor.stageWindowVerticesFrom("),
                "non-promoted CPU repack must commit with one sequential copy via stageWindowVerticesFrom");
        assertTrue(body.contains("nvkCmdBindVertexBuffers("),
                "VBO bind must use raw native address without LongBuffer wrapper overhead");
        assertTrue(body.contains("vkCmdBindPipeline(cmd,"),
                "same-extent pipeline switches within one window must skip redundant viewport/scissor/frontFace");
    }

    @Test
    @DisplayName("bindWindowDrawSets merges Set 0 + Set 1 bind and pushes draw index without MemoryStack")
    void bindWindowDrawSetsMergesDescriptorBindsAndUsesNativePush() throws IOException {
        String executor = readSource(EXECUTOR);
        String body = methodBody(executor,
                "boolean bindWindowDrawSets(VkCommandBuffer cmd, MemoryStack stack,");
        assertTrue(body.contains("prepareSet0("),
                "bindWindowDrawSets must prepare Set 0 without prematurely binding it");
        assertTrue(body.contains("descriptorSetBind2Addr")
                        && body.contains("0, 2, descriptorSetBind2Addr"),
                "bindWindowDrawSets must bind Set 0 and Set 1 in one vkCmdBindDescriptorSets call");
        assertTrue(body.contains("nvkCmdPushConstants(cmd, layout,"),
                "bindWindowDrawSets must push draw index via pre-allocated native buffer");
        assertFalse(body.contains("stack.malloc("),
                "bindWindowDrawSets must not allocate from MemoryStack per draw");
        assertFalse(body.contains("stack.longs("),
                "bindWindowDrawSets must not allocate LongBuffer from MemoryStack per draw");
    }

    @Test
    @DisplayName("resolutionStamp uses frame-cached envTextureStamp instead of 4 per-bind Optional lookups")
    void resolutionStampUsesFrameCachedEnvTextureStamp() throws IOException {
        String executor = readSource(EXECUTOR);
        String body = methodBody(executor, "private long resolutionStamp(");
        assertTrue(body.contains("envTextureStamp(env)"),
                "resolutionStamp must fold frame-cached envTextureStamp");
        assertFalse(body.contains("foldEnvTexture("),
                "resolutionStamp must not issue 4 per-bind env.texture() lookups directly");
    }

    @Test
    @DisplayName("tryDraw resolves session facts once, reuses constants, memoizes pipelineHandle")
    void tryDrawResolvesFactsOnceAndMemoizesPipeline() throws IOException {
        String body = methodBody(readSource(WINDOWS), "private Lane2CaptureLedger.SkipReason tryDraw(");
        String resolveCall = "session.resolveInputFacts(input.id(), drawFacts)";
        assertTrue(body.indexOf(resolveCall) >= 0
                        && body.indexOf(resolveCall) == body.lastIndexOf(resolveCall),
                "tryDraw must resolve the session store exactly once per draw");
        assertFalse(body.contains("session.inputConstants("),
                "tryDraw must not re-acquire inputConstants; srcConstants is reused");
        assertFalse(body.contains("session.inputPresent(")
                        || body.contains("session.inputTextureView(")
                        || body.contains("session.inputRenderedItemId("),
                "tryDraw scalar facts must come from the resolved drawFacts snapshot");
        assertTrue(body.contains("lastPipelineTarget == target")
                        && body.contains("lastPipelineProgram == programName"),
                "pipelineHandle must be memoized by (target, program) identity");
        String windows = readSource(WINDOWS);
        String reset = methodBody(windows, "private void resetBindDiff()");
        assertTrue(reset.contains("lastPipelineValid = false"),
                "pipeline memo must be cleared at every window entry (handle maps swap)");
        String session = readSource(SESSION);
        assertTrue(session.contains("public void resolveInputFacts(long id, InputFacts facts)"),
                "session must offer the one-shot facts resolution");
    }
}
