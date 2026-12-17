package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next31 seat (next25 census rank 17):
 * {@code PackFrameExecutor.newLane1Stream} allocated a
 * {@code Lane1CommandStream} (~48 B) once per shadow stage and each
 * G-buffer pass (~3/frame).
 *
 * <p>The executor now owns one stream and re-arms it per stage through
 * {@code Lane1CommandStream.reset(...)}. Reuse is sound only under the
 * retention premise this test pins: a stream is consumed synchronously
 * inside its stage (begin/end rendering and the driver draw callbacks run
 * before the stage returns), no consumer stores the stream in a field,
 * and the executor's {@code lane1Bind*} context already relies on the
 * same single-stage-at-a-time premise. {@code reset} must restore every
 * constructor-set field, including the coarse shading rate level the
 * G-buffer depth prepass lowers mid-stage, so no stage state leaks into
 * the next stage.
 *
 * <p>The seat is device-bound (Vulkan command buffers), so the contract
 * is the allocation shape itself and the pins are structural, in the
 * style of {@code Pack1822Next30ContractTest}: the transformed bodies
 * must not reintroduce the per-stage allocation, and the reuse
 * invariants must stay visible in the source.
 */
class Pack1822Next31ContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";
    private static final String STREAM = ROOT + "terrain/lane1/Lane1CommandStream.java";
    private static final String FRONTEND = ROOT + "terrain/lane1/Lane1TerrainFrontend.java";
    private static final String DRAW_STAGE = ROOT + "terrain/lane1/TerrainDrawStage.java";
    private static final String SNAPSHOT_DRIVER = ROOT + "terrain/lane1/SnapshotPackTerrainDriver.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    /** The body of the first method whose declaration contains {@code signature}. */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + signature);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = source.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    @Test
    @DisplayName("rank 17: the executor owns one stream field and re-arms it per stage")
    void executorReusesSingleStream() throws IOException {
        String executor = read(EXECUTOR);
        assertTrue(executor.contains("private Lane1CommandStream lane1Stream;"),
                "the reusable stream stays a single executor field");
        String body = methodBody(executor, "private Lane1CommandStream newLane1Stream(");
        assertTrue(body.contains("lane1Stream.reset(cmd, lane1Binder, clearColors, clearDepth, 0,"),
                "newLane1Stream re-arms the owned stream on the steady path");
        assertTrue(body.contains("return lane1Stream;"),
                "newLane1Stream hands out the owned stream");
        assertEquals(1, occurrences(body, "new Lane1CommandStream("),
                "the only allocation left in newLane1Stream is the first-use lazy init");
    }

    @Test
    @DisplayName("rank 17: reset re-arms every constructor field and the shading-rate level")
    void resetRestoresAllState() throws IOException {
        String stream = read(STREAM);
        String body = methodBody(stream, "public void reset(VkCommandBuffer commandBuffer");
        for (String field : new String[]{"commandBuffer", "pipelineBinder", "clearColors",
                "clearDepth", "clearStencil", "frameId", "frameSlot"}) {
            assertTrue(body.contains("this." + field + " = " + field + ";"),
                    "reset must re-arm " + field);
        }
        assertTrue(body.contains("this.coarseShadingRateLevel = 1;"),
                "reset restores the constructor's shading-rate default so a stage's "
                        + "lowered level cannot leak into the next stage");
        assertFalse(stream.contains("private final VkCommandBuffer commandBuffer"),
                "the stream's fields must stay re-armable (not final)");
    }

    @Test
    @DisplayName("rank 17: no consumer retains the stream in a field")
    void noStreamRetention() throws IOException {
        for (String path : new String[]{EXECUTOR, FRONTEND, DRAW_STAGE, SNAPSHOT_DRIVER}) {
            String src = read(path);
            assertFalse(src.contains("private VulkanCommandStream"),
                    path + " must not store a command stream in a field");
        }
    }
}
