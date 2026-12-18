package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next83 contract for the repack divisor-broadcast source
 * offsets. {@code repack} allocated a fresh {@code long[attribs.size()]}
 * on every call that carried a divisor attribute, even though the array
 * is written by the broadcast scan and read by the vertex loop inside
 * that one call only: it never escapes repack, no write path runs during
 * assembly, and assembly is single-threaded with no re-entry into
 * repack. {@code prepareRepackBroadcastSrc} now serves the scan from one
 * assembler scratch, refilled with -1 (the "no broadcast source" marker)
 * on every call.
 * <p>
 * The execution tests drive the production preparation directly. One
 * assertion set is a source pin, and says so per AGENTS.md: that repack
 * prepares the scratch instead of allocating is a wiring shape no
 * device-free execution can observe (the repack entry point needs a
 * live sink), so the shape itself is the contract there.
 */
class RepackBroadcastSrcScratchContractTest {

    @Test
    void prepareReturnsMinusOneFilledScratch() {
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(new DirectGlRuntime());

        long[] scratch = assembler.prepareRepackBroadcastSrc(3);

        assertEquals(3, scratch.length);
        for (long value : scratch) {
            assertEquals(-1L, value, "every slot starts as the no-broadcast marker");
        }
    }

    @Test
    void reprepareReusesTheInstanceAndRefills() {
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(new DirectGlRuntime());
        long[] first = assembler.prepareRepackBroadcastSrc(2);
        first[0] = 42L;
        first[1] = 7L;

        long[] second = assembler.prepareRepackBroadcastSrc(2);

        assertSame(first, second, "steady state reuses the one scratch instance");
        assertEquals(-1L, second[0], "a previous call's broadcast source never leaks into the next repack");
        assertEquals(-1L, second[1]);
    }

    @Test
    void prepareGrowsForAWiderAttributeSet() {
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(new DirectGlRuntime());
        long[] small = assembler.prepareRepackBroadcastSrc(2);

        long[] grown = assembler.prepareRepackBroadcastSrc(5);

        assertNotSame(small, grown);
        assertEquals(5, grown.length);
        assertEquals(-1L, grown[4]);
    }

    @Test
    void repackWiringPreparesTheScratch() throws IOException {
        Path source = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/"
                + "DirectGlDrawAssembler.java");
        if (!Files.exists(source)) {
            source = Path.of("src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java");
        }
        String text = Files.readString(source);
        int repack = text.indexOf("private VertexBindingSpan repack(");
        int end = text.indexOf("private record StreamSlice", repack);
        String body = text.substring(repack, end);
        assertTrue(body.contains("broadcastSrc = prepareRepackBroadcastSrc(attribs.size());"),
                "the broadcast scan prepares the shared scratch on first divisor attribute");
        assertTrue(!body.contains("new long[attribs.size()]"),
                "repack no longer allocates the broadcast array per call");
    }
}
