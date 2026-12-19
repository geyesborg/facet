package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next88 scratch contract for the owned-buffer publication
 * peek (fresh census on main 9297f3f97, after the next76-next87 seats
 * landed). {@link ClientArrayRange#peekPublished()} allocated a fresh
 * {@code long[2]} copy on every call, and its sole production caller,
 * {@code DirectGlCaptureEntry.resolveClientArrayPointer}, runs once per
 * client pointer call (vertex / normal / colour / texcoord ...) of every
 * no-VBO draw, reads slots 0 and 1 synchronously through
 * {@link ClientArrayRange#covers}, and never retains the array. That
 * caller now reads the thread's publication slot itself through
 * {@code facet$peekPublishedSlot()}; the copying peek keeps its copy
 * semantics for every other caller.
 * <p>
 * The execution tests drive the production publication state. One
 * assertion is a source pin, and says so per AGENTS.md: which peek form
 * the pointer resolver calls is a wiring shape no device-free execution
 * can observe (the resolver needs a live capture dispatch), so the
 * shape itself is the contract there.
 */
class ClientArrayPeekScratchContractTest {

    private static final String ENTRY =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java";

    @AfterEach
    void clearPublication() {
        ClientArrayRange.consumePublished();
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }

    @Test
    void theSlotViewIsOneSharedInstancePerThread() {
        assertNull(ClientArrayRange.facet$peekPublishedSlot(), "no publication is pending at start");
        ClientArrayRange.publish(0x1000L, 0x400L);
        long[] first = ClientArrayRange.facet$peekPublishedSlot();
        long[] second = ClientArrayRange.facet$peekPublishedSlot();
        assertSame(first, second, "the slot view must be one shared instance per thread");
        assertEquals(0x1000L, first[0]);
        assertEquals(0x400L, first[1]);
    }

    @Test
    void theSlotViewTracksRepublicationAndConsumption() {
        ClientArrayRange.publish(0x1000L, 0x400L);
        long[] slot = ClientArrayRange.facet$peekPublishedSlot();
        ClientArrayRange.publish(0x2000L, 0x80L);
        assertSame(slot, ClientArrayRange.facet$peekPublishedSlot());
        assertEquals(0x2000L, slot[0], "the slot view reads the live publication");
        assertEquals(0x80L, slot[1]);
        ClientArrayRange.consumePublished();
        assertNull(ClientArrayRange.facet$peekPublishedSlot(), "a consumed publication peeks as none");
    }

    @Test
    void theCopyingPeekKeepsItsCopySemantics() {
        ClientArrayRange.publish(0x3000L, 0x100L);
        long[] copy = ClientArrayRange.peekPublished();
        assertNotSame(copy, ClientArrayRange.facet$peekPublishedSlot(),
                "peekPublished must stay a copy, not the live slot");
        assertEquals(0x3000L, copy[0]);
        assertEquals(0x100L, copy[1]);
        copy[0] = -1L;
        assertEquals(0x3000L, ClientArrayRange.peekPublished()[0],
                "mutating a copy must not touch the publication");
    }

    @Test
    void ignoredPublicationsStayUnpublished() {
        ClientArrayRange.publish(0L, 0x100L);
        ClientArrayRange.publish(0x1000L, 0L);
        assertNull(ClientArrayRange.facet$peekPublishedSlot());
        assertNull(ClientArrayRange.peekPublished());
    }

    @Test
    void thePointerResolverReadsThroughTheSlotView() throws IOException {
        String entry = read(ENTRY);
        assertTrue(entry.contains("ClientArrayRange.facet$peekPublishedSlot()"),
                "resolveClientArrayPointer must read the range through the allocation-free slot view");
    }
}
