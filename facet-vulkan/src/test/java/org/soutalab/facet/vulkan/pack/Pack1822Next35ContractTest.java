package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next35 bundle: the three remaining
 * {@code ArrayList}-build seats in {@code PackAttachments} on main
 * {@code 75ce560d3} (after PR #2007 landed), converted to the
 * trusted-array shape {@code activeTargets} already uses.
 *
 * <p>Converted (retention premise checked against the originals: each
 * builder list was consumed only by the record constructor; the array
 * that replaces it is filled to exactly its count and retained
 * nowhere - the memo tables keep the built record, never the array):
 * <ul>
 *   <li>{@code discardColorLoads}</li>
 *   <li>{@code discardUnusedColorAttachments} (the pre-check
 *       {@code foundColors == colorCount} guarantees the fill loop
 *       writes exactly {@code colorCount} slots)</li>
 *   <li>{@code deriveLoadVariant}</li>
 * </ul>
 *
 * <p>Deliberately NOT converted (premise-checked non-seats at the same
 * census): {@code PackFrameExecutor.EarlyZWrapCache.wrap} passes the
 * already-immutable {@code base.colorAttachments()} to the record, so
 * its {@code List.copyOf} returns the same list; the enhanced-for loops
 * over {@code variant.viewHandles} / {@code drained.handles()} /
 * {@code distinctTargets()} iterate arrays, which allocate no iterator.
 *
 * <p>The three converted methods are static and device-free, so their
 * behaviour is exercised directly against the production code. One pin
 * is structural (the trusted-array shape itself is the allocation
 * contract for these seats, as the repository's AGENTS.md permits when
 * stated so): the method bodies must build through
 * {@code immutableColorList} and must not allocate an {@code ArrayList}.
 */
class Pack1822Next35ContractTest {

    private static final String ATTACHMENTS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java";

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, ActiveRenderTargets.LoadOp load, ActiveRenderTargets.StoreOp store) {
        return new ActiveRenderTargets.RenderTargetView(handle, 37, load, store);
    }

    private static ActiveRenderTargets targets(ActiveRenderTargets.RenderTargetView... colors) {
        return new ActiveRenderTargets(List.of(colors), null, 64, 64);
    }

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("unbalanced method body: " + signature);
    }

    @Test
    @DisplayName("discardColorLoads rewrites CLEAR (and LOAD only when asked) to DONT_CARE")
    void discardColorLoadsRewrites() {
        ActiveRenderTargets.RenderTargetView clear =
                view(11, ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets.RenderTargetView load =
                view(12, ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets in = targets(clear, load);

        ActiveRenderTargets out = PackAttachments.discardColorLoads(in, false);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, out.colorAttachments().get(0).loadOp());
        assertEquals(11, out.colorAttachments().get(0).imageViewHandle());
        assertSame(load, out.colorAttachments().get(1));

        ActiveRenderTargets outLoad = PackAttachments.discardColorLoads(in, true);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, outLoad.colorAttachments().get(1).loadOp());

        ActiveRenderTargets noChange = targets(view(13, ActiveRenderTargets.LoadOp.DONT_CARE,
                ActiveRenderTargets.StoreOp.STORE));
        assertSame(noChange, PackAttachments.discardColorLoads(noChange, false),
                "no rewrite needed returns the input unchanged");
        assertThrows(UnsupportedOperationException.class,
                () -> out.colorAttachments().add(clear),
                "the built colour list stays immutable");
    }

    @Test
    @DisplayName("discardUnusedColorAttachments rewrites only dead targets and memoizes")
    void discardUnusedRewritesDeadOnly() {
        ActiveRenderTargets.RenderTargetView live =
                view(21, ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets.RenderTargetView dead =
                view(22, ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets in = targets(live, dead);
        List<String> outputs = List.of("colortex0", "colortex1");
        Set<String> deadNames = Set.of("colortex1");

        ActiveRenderTargets out =
                PackAttachments.discardUnusedColorAttachments(in, outputs, deadNames);
        assertSame(live, out.colorAttachments().get(0));
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, out.colorAttachments().get(1).loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.DONT_CARE, out.colorAttachments().get(1).storeOp());
        assertEquals(22, out.colorAttachments().get(1).imageViewHandle());

        assertSame(out, PackAttachments.discardUnusedColorAttachments(in, outputs, deadNames),
                "the memo returns the same built record for the same inputs");
        assertSame(in, PackAttachments.discardUnusedColorAttachments(in, outputs, Set.of()),
                "an empty dead set returns the input unchanged");
    }

    @Test
    @DisplayName("deriveLoadVariant rewrites every load op (and depth) to LOAD and memoizes")
    void deriveLoadVariantRewrites() {
        ActiveRenderTargets.RenderTargetView clear =
                view(31, ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets.RenderTargetView load =
                view(32, ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets.RenderTargetView depth = new ActiveRenderTargets.RenderTargetView(
                33, 44, ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets in = new ActiveRenderTargets(List.of(clear, load), depth, 64, 64);

        ActiveRenderTargets out = PackAttachments.deriveLoadVariant(in);
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, out.colorAttachments().get(0).loadOp());
        assertSame(load, out.colorAttachments().get(1));
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, out.depthAttachment().loadOp());
        assertEquals(33, out.depthAttachment().imageViewHandle());

        assertSame(out, PackAttachments.deriveLoadVariant(in),
                "the memo returns the same built record for the same input");
        ActiveRenderTargets alreadyLoad = targets(load);
        assertSame(alreadyLoad, PackAttachments.deriveLoadVariant(alreadyLoad),
                "an all-LOAD set returns the input unchanged");
    }

    @Test
    @DisplayName("the three builders use the trusted-array shape, not an ArrayList")
    void buildersUseTrustedArrayShape() throws IOException {
        String source = read(ATTACHMENTS);
        for (String signature : new String[] {
                "static ActiveRenderTargets discardColorLoads(",
                "static ActiveRenderTargets discardUnusedColorAttachments(",
                "static ActiveRenderTargets deriveLoadVariant("}) {
            String body = methodBody(source, signature);
            assertTrue(body.contains("immutableColorList(colors,"),
                    signature + " must build through immutableColorList");
            assertFalse(body.contains("new ArrayList"),
                    signature + " must not allocate an ArrayList builder");
        }
    }
}
