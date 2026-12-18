package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next80 contract for the repack arrangement's padded vertex layout.
 * The canonical arrangement's layout already goes through an identity cache
 * ({@code layoutFor}: the layout is a pure function of the resolved-attribute
 * list and the program), but {@code repack} called {@code paddedLayoutOf}
 * directly, so every repack draw allocated a fresh {@code AttribDesc[]} array
 * plus one {@code AttribDesc} record per attribute. The seat now routes repack
 * through {@code paddedLayoutFor}, which memoises on the same identity
 * discipline as the generic-column cache in the same class: the padded layout
 * is a pure function of the resolved list and the declared types, and the
 * declared types are a pure function of the compiled program, so (list
 * identity, compiled identity) is a sound key. Only the identity-stable lists
 * (the resolved-attribute cache and the generic-column merge result) are
 * memoised; any other list is rebuilt on every call, exactly as before, and a
 * resolved-attribute rebuild drops the memo alongside the canonical layout's.
 * The cached array is handed to the span under the same read-only discipline
 * as the canonical arrangement's cached layout.
 * <p>
 * The execution tests drive the production builder directly and pin the
 * purity the cache key rests on: same inputs, equal outputs, fresh instances.
 * One assertion set is a source pin, and says so per AGENTS.md: that repack
 * routes through the cache, that the cache stores only for the identity-stable
 * lists, and that the resolved-attribute rebuild invalidates it are wiring
 * shapes no device-free execution can observe (the entry point needs a live
 * sink), so the shape itself is the contract there.
 */
class PaddedLayoutCacheContractTest {

    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_INT = 0x1405;

    private static DirectGlDrawAssembler.ResolvedAttrib attrib(int index, int size, int type,
                                                               boolean normalized) {
        return new DirectGlDrawAssembler.ResolvedAttrib(index, 1, size, type, normalized,
                false, 0, 0L, false, 0);
    }

    @Test
    void paddedFormatsWidenToTheSlot() {
        List<DirectGlDrawAssembler.ResolvedAttrib> attribs = List.of(
                attrib(0, 3, GL_FLOAT, false),
                attrib(1, 4, GL_UNSIGNED_BYTE, true),
                attrib(2, 3, GL_UNSIGNED_BYTE, false));
        DirectGlVulkanSink.AttribDesc[] layout =
                DirectGlDrawAssembler.paddedLayoutOf(attribs, Map.of());
        assertEquals(3, layout.length);
        // float3: 12 data bytes already fill the padded slot.
        assertEquals(0, layout[0].location());
        assertEquals(VK10.VK_FORMAT_R32G32B32_SFLOAT, layout[0].vkFormat());
        // ubyte4 normalized: 4 bytes, 4 components, UNORM.
        assertEquals(1, layout[1].location());
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UNORM, layout[1].vkFormat());
        // ubyte3: 3 data bytes padded to a 4-byte slot, so the format widens
        // to 4 components - the property that separates the padded layout
        // from the tight canonical one.
        assertEquals(2, layout[2].location());
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UINT, layout[2].vkFormat());
    }

    @Test
    void builderIsPureSoTheIdentityKeyIsSound() {
        List<DirectGlDrawAssembler.ResolvedAttrib> attribs = List.of(
                attrib(0, 1, GL_UNSIGNED_INT, false),
                attrib(1, 4, GL_UNSIGNED_BYTE, true));
        Map<Integer, String> declared = Map.of(0, "int");
        DirectGlVulkanSink.AttribDesc[] first =
                DirectGlDrawAssembler.paddedLayoutOf(attribs, declared);
        DirectGlVulkanSink.AttribDesc[] second =
                DirectGlDrawAssembler.paddedLayoutOf(attribs, declared);
        assertNotSame(first, second, "the builder itself still allocates; the cache is the seat");
        assertEquals(first.length, second.length);
        for (int i = 0; i < first.length; i++) {
            assertEquals(first[i], second[i], "same inputs must yield equal layouts");
        }
        // The declared-type reconciliation flows through the padded builder:
        // unsigned-int data feeding a declared int input flips signedness.
        assertEquals(VK10.VK_FORMAT_R32_SINT, first[0].vkFormat());
    }

    @Test
    void repackRoutesThroughTheIdentityCache() throws IOException {
        String source = source("org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java");
        assertTrue(source.contains("paddedLayoutFor(attribs, declaredTypes, program)"),
                "repack must hand the span the cached padded layout");
        assertTrue(source.contains(
                        "attribs == this.cachedAttribs || attribs == this.cachedGenericResult"),
                "the cache may only store for the identity-stable lists");
        assertTrue(source.contains("compiled == this.cachedPaddedLayoutCompiled"),
                "the cache key must include the compiled program identity");
        assertTrue(source.contains("this.cachedPaddedLayout = null;"),
                "the resolved-attribute rebuild must invalidate the padded memo");
    }

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }
}
