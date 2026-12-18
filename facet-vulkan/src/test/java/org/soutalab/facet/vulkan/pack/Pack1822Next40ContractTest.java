package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next40 bundle: three remaining per-frame
 * allocation seats from the next39 census, re-verified against the
 * current tree at aa684c163.
 *
 * <ul>
 *   <li>{@code PackAttachments.activeTargets} (4-arg): the enhanced-for
 *       over the caller's {@code outputNames} list allocated a
 *       {@code List} iterator on every pass/stage build (~7-12/frame:
 *       shadow, G-buffer, hand, fullscreen callers in
 *       PackFrameExecutor). The loop never mutates {@code outputNames};
 *       it is now an indexed loop. TRANSIENT iterator, retained nowhere.</li>
 *   <li>{@code PackAttachments.halfResActiveTargets}: built a new
 *       {@code RenderTargetView} record per scratch on every half-res
 *       pass. The view is a pure value of (view handle, format) with
 *       DONT_CARE/STORE fixed, so it is now cached on the scratch itself
 *       ({@code HalfResScratch.halfResView}), keyed on the handle exactly
 *       like {@code TargetImage.attachmentView} - a recreated/destroyed
 *       scratch presents a different handle and rebuilds.</li>
 *   <li>{@code Lane1TerrainFrontend.wrapRawCommandBuffer}: the
 *       single-entry last-handle cache missed every frame because
 *       FrameCoordinator rotates one command buffer per frame slot
 *       (FRAME_SLOTS=4), re-allocating the {@code VkCommandBuffer}
 *       wrapper per frame. The cache now holds one entry per slot.</li>
 * </ul>
 *
 * <p>These methods record Vulkan commands / need a device and cannot
 * run device-free; the pin is structural - the converted shape itself
 * is the allocation contract, as the repository's AGENTS.md permits
 * when stated so. Behaviour is unchanged code around the conversions,
 * covered by the existing pack test suite on CI. The scratch view
 * cache is additionally exercised behaviourally below through the
 * package-private scratch type (pure value object, no device).
 */
class Pack1822Next40ContractTest {

    private static final String ATTACHMENTS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "signature not found: " + signature);
        int depth = 0;
        int open = source.indexOf('{', start);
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
        throw new AssertionError("unterminated method: " + signature);
    }

    @Test
    void activeTargetsWalksOutputNamesByIndex() throws IOException {
        String body = methodBody(read(ATTACHMENTS),
                "ActiveRenderTargets activeTargets(List<String> outputNames, boolean clear,\n");
        assertFalse(body.contains("for (String name : outputNames)"), body);
        assertTrue(body.contains("outputNames.get(nameIdx)"), body);
    }

    @Test
    void halfResActiveTargetsUsesCachedScratchView() throws IOException {
        String body = methodBody(read(ATTACHMENTS),
                "ActiveRenderTargets halfResActiveTargets(List<HalfResScratch> scratches)");
        assertFalse(body.contains("new ActiveRenderTargets.RenderTargetView("), body);
        assertTrue(body.contains("s.halfResView()"), body);
    }

    @Test
    void halfResViewIsCachedPerHandleAndRebuiltOnHandleChange() {
        PackAttachments.HalfResScratch scratch = new PackAttachments.HalfResScratch(37, 64, 32);
        scratch.view = 111L;
        ActiveRenderTargets.RenderTargetView first = scratch.halfResView();
        assertSame(first, scratch.halfResView());
        scratch.view = 222L;
        ActiveRenderTargets.RenderTargetView rebuilt = scratch.halfResView();
        assertTrue(rebuilt != first);
        assertTrue(rebuilt.imageViewHandle() == 222L);
        assertSame(rebuilt, scratch.halfResView());
    }

    @Test
    void wrapRawCommandBufferCachesPerSlot() throws IOException {
        String body = methodBody(read(FRONTEND),
                "private VkCommandBuffer wrapRawCommandBuffer(long handle)");
        assertTrue(body.contains("rawCommandBuffers.length"), body);
        assertFalse(body.contains("rawCommandBuffer = new VkCommandBuffer"), body);
        String source = read(FRONTEND);
        assertTrue(source.contains("new long[FRAME_SLOTS]"), source);
        assertTrue(source.contains("new VkCommandBuffer[FRAME_SLOTS]"), source);
    }
}
