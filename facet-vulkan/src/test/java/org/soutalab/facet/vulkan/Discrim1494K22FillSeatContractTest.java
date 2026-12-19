package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.K21FragmentCapture;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1Shaders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K22 capture fill-seat repair (successor of
 * PREREG-K22, which covered the drain seat and landed in PR #2131).
 *
 * The generated-GLSL half executes the production shader assembly: the K21
 * variants are the class-initialised products of Lane1Shaders.k21Fragment,
 * so asserting on them catches a silent replace miss in either source
 * variant (the K21 contract test only matched Java-side strings).
 *
 * The fill-seat half is a source-shape contract, per the repository rule
 * for seats that exist only as wiring inside record bodies: the recording
 * seat IS the contract. vkCmdFillBuffer is illegal inside a render pass
 * instance (VUID-vkCmdFillBuffer-renderpass), so the capture fills must
 * live in recordCaptureFills - invoked from recordCullDispatch, the one
 * per-frame seat recorded outside any pass - and nowhere else.
 */
class Discrim1494K22FillSeatContractTest {

    @Test
    void generatedK21VariantsCarryTheAtomicAppend() {
        assertFalse(Lane1Shaders.TERRAIN_FRAGMENT.contains("atomicAdd"),
                "base terrain source must not carry the capture append");
        assertFalse(Lane1Shaders.GENERAL_FRAGMENT.contains("atomicAdd"),
                "base general source must not carry the capture append");
        for (String variant : new String[]{
                Lane1Shaders.TERRAIN_FRAGMENT_K21, Lane1Shaders.GENERAL_FRAGMENT_K21}) {
            assertTrue(variant.contains("atomicAdd(k21Words[0], 1u)"),
                    "generated K21 variant must contain the atomic append");
            assertTrue(variant.contains("buffer K21Entries"),
                    "generated K21 variant must declare the capture buffer block");
            assertTrue(variant.contains("binding = " + K21FragmentCapture.CAPTURE_BINDING),
                    "generated K21 variant must bind the capture binding");
        }
        assertNotEquals(Lane1Shaders.TERRAIN_FRAGMENT, Lane1Shaders.TERRAIN_FRAGMENT_K21,
                "the terrain K21 replacement must have fired");
        assertNotEquals(Lane1Shaders.GENERAL_FRAGMENT, Lane1Shaders.GENERAL_FRAGMENT_K21,
                "the general K21 replacement must have fired");
    }

    private static String sourceOf(String relative) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + relative);
        }
        return Files.readString(p);
    }

    /** Brace-matched body of the first method whose signature contains {@code signature}. */
    private static String methodBody(String source, String signature) {
        int sig = source.indexOf(signature);
        assertTrue(sig >= 0, "method not found: " + signature);
        int open = source.indexOf('{', sig);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(open, i + 1);
            }
        }
        throw new AssertionError("unbalanced braces after " + signature);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void captureFillsLiveOnlyAtTheCullSeat() throws IOException {
        String frontend = sourceOf("terrain/lane1/Lane1TerrainFrontend.java");

        String recordPass = methodBody(frontend, "void recordPass(");
        assertFalse(recordPass.contains("vkCmdFillBuffer("),
                "recordPass records inside the open render pass; no fill may live there");

        String fills = methodBody(frontend, "void recordCaptureFills(");
        assertEquals(4, occurrences(fills, "vkCmdFillBuffer("),
                "recordCaptureFills must record exactly the four capture fills");
        for (String buffer : new String[]{
                "sampleCaptureBuffer", "vertexCaptureBuffer", "fragmentCaptureBuffer", "k21CaptureBuffer"}) {
            assertTrue(fills.contains("vkCmdFillBuffer(commandBuffer, " + buffer + ".buffer()"),
                    "recordCaptureFills must fill " + buffer);
            assertEquals(1, occurrences(frontend, "vkCmdFillBuffer(commandBuffer, " + buffer + ".buffer()"),
                    buffer + " must be filled at exactly one seat in the file");
        }

        String cull = methodBody(frontend, "void recordCullDispatch(");
        int fillCall = cull.indexOf("recordCaptureFills(commandBuffer);");
        assertTrue(fillCall >= 0, "recordCullDispatch must invoke the fill seat");
        assertTrue(fillCall < cull.indexOf("canCull()"),
                "the fills must record before the cull guard can return, so CPU-fallback "
                        + "frames still reset the capture buffers");
    }
}
