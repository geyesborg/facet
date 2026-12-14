package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A GL name is a lease, not an identity: the same integer is handed out again for a different
 * texture once it is deleted and generated again. The caches that can outlive a lease - the
 * registry's retained announced image, its lookup memo, and the pre-backend pending-upload
 * list - stamp their entries with the name's lease generation
 * ({@link GlsmNameLedger#leaseGeneration(int)}) and refuse an entry whose stamp no longer
 * matches, so a recycled name cannot be filled or answered from the previous owner's state.
 * <p>
 * The one sequence that must keep working is the game's delete-and-reallocate: TextureUtil
 * deletes the id inside the call that announced its image and reuses the same id for the same
 * logical texture without a gen call. That is not a new lease, and the generation must not
 * move for it, or the retained announcement the panorama/menu path depends on would be
 * dropped as stale.
 * <p>
 * Names are drawn from a high range no other test uses: the ledger is the process-wide
 * singleton production uses, and these tests must not move a generation another test reads.
 */
class NameLeaseGenerationTest {

    private static final int BASE = 910_000;

    @Test
    void generatingADeletedNameAgainStartsANewLease() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 1;
        assertEquals(0, ledger.leaseGeneration(name));

        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        int firstLease = ledger.leaseGeneration(name);
        assertTrue(firstLease > 0);

        // A second surface seeing the same live name is the same lease, not a new one.
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        ledger.markNullAllocated(name);
        assertEquals(firstLease, ledger.leaseGeneration(name));

        ledger.removeName(name);
        // Delete alone does not move the generation: delete-and-reallocate reuses the id for
        // the same logical texture with no gen call in between.
        assertEquals(firstLease, ledger.leaseGeneration(name));

        // Generated again, the integer is a different texture: a new lease.
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        assertEquals(firstLease + 1, ledger.leaseGeneration(name));
        ledger.removeName(name);
    }

    @Test
    void aRangeGenerationStampsEveryNameInTheRange() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int first = BASE + 100;
        ledger.addNames(first, 3, GlsmNameLedger.NameKind.TEXTURE);
        for (int name = first; name < first + 3; name++) {
            assertEquals(1, ledger.leaseGeneration(name));
            ledger.removeName(name);
        }
        ledger.addNames(first, 3);
        for (int name = first; name < first + 3; name++) {
            assertEquals(2, ledger.leaseGeneration(name));
            ledger.removeName(name);
        }
    }

    @Test
    void stampsFromAPreviousLeaseAreRefusedAndCurrentOnesKept() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 2;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        int stamped = ledger.leaseGeneration(name);

        // Same lease: the retained announcement and the memo entry still describe this name.
        assertTrue(VulkanTextureRegistry.facet$announcedLeaseCurrent(stamped, ledger.leaseGeneration(name)));
        assertTrue(VulkanTextureRegistry.facet$memoLeaseCurrent(stamped, ledger.leaseGeneration(name)));

        // The name is deleted and generated again for a different texture.
        ledger.removeName(name);
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);

        // Entries stamped under the previous owner must not answer for the recycled name.
        assertFalse(VulkanTextureRegistry.facet$announcedLeaseCurrent(stamped, ledger.leaseGeneration(name)));
        assertFalse(VulkanTextureRegistry.facet$memoLeaseCurrent(stamped, ledger.leaseGeneration(name)));
        ledger.removeName(name);
    }

    @Test
    void aPendingUploadForARecycledNameIsNotReplayedIntoTheNewTexture() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int recycled = BASE + 3;
        int kept = BASE + 4;
        ledger.addName(recycled, GlsmNameLedger.NameKind.TEXTURE);
        ledger.addName(kept, GlsmNameLedger.NameKind.TEXTURE);
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        FacetBackends.notePendingTextureUpload(recycled, image);
        FacetBackends.notePendingTextureUpload(kept, image);

        // Before any backend installs, the first name's lease ends and the integer is
        // generated again for a different texture. The second name is untouched.
        ledger.removeName(recycled);
        ledger.addName(recycled, GlsmNameLedger.NameKind.TEXTURE);

        List<Integer> replayed = new ArrayList<Integer>();
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(new FacetBackend() {
                @Override
                public String getName() {
                    return "lease-test";
                }

                @Override
                public void updateTimings() {
                }

                @Override
                public String getTransferQueueDebugString() {
                    return "";
                }

                @Override
                public void delete() {
                }

                @Override
                public void announceTextureUpload(int glTextureId, BufferedImage announced) {
                    replayed.add(Integer.valueOf(glTextureId));
                }
            });
        } finally {
            FacetBackends.install(previous);
            ledger.removeName(recycled);
            ledger.removeName(kept);
        }

        assertFalse(replayed.contains(Integer.valueOf(recycled)),
                "the previous owner's pixels must not replay into the recycled name");
        assertTrue(replayed.contains(Integer.valueOf(kept)),
                "a name still in its original lease keeps its pending announcement");
    }

    // --- The announced-image read door, executed on a real registry ---------------
    //
    // The first hardening review rejected PR #1531 because currentAnnouncedImage
    // called itself unconditionally and no test executed the door: every caller
    // would have hit StackOverflowError on first use while CI stayed green. The
    // tests below drive the door itself (and its public caller
    // hasAnnouncedImageOfExtent) on a registry holding a filed announced image,
    // so the recursion - or any return of the wrong owner's pixels - fails here.

    private static VulkanTextureRegistry doorRegistry() throws Exception {
        VulkanTextureRegistry registry = TestInstances.allocate(VulkanTextureRegistry.class);
        setDoorField(registry, "announcedImages",
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<BufferedImage>());
        setDoorField(registry, "announcedImageOrder",
                new it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet());
        setDoorField(registry, "announcedLeaseGenerations",
                new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap());
        setDoorField(registry, "announcedGenerationByTexture", new int[BASE + 1000]);
        setDoorField(registry, "consumedGenerationByTexture", new int[BASE + 1000]);
        return registry;
    }

    private static void setDoorField(Object target, String name, Object value) throws Exception {
        Field field = VulkanTextureRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void fileAnnounced(VulkanTextureRegistry registry, int name, BufferedImage image)
            throws Exception {
        Method put = VulkanTextureRegistry.class
                .getDeclaredMethod("putAnnouncedImage", int.class, BufferedImage.class);
        put.setAccessible(true);
        put.invoke(registry, Integer.valueOf(name), image);
    }

    private static BufferedImage readDoor(VulkanTextureRegistry registry, int name) throws Exception {
        Method door = VulkanTextureRegistry.class
                .getDeclaredMethod("currentAnnouncedImage", int.class);
        door.setAccessible(true);
        return (BufferedImage) door.invoke(registry, Integer.valueOf(name));
    }

    @Test
    void announcedImageDoorReturnsTheFiledImageForTheCurrentLease() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 10;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        try {
            VulkanTextureRegistry registry = doorRegistry();
            BufferedImage image = new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB);
            fileAnnounced(registry, name, image);

            assertSame(image, readDoor(registry, name),
                    "the door must answer the filed image, not recurse or miss it");
            assertTrue(registry.hasAnnouncedImageOfExtent(name, 4, 3),
                    "the public extent door must see the filed image at its own extent");
            assertFalse(registry.hasAnnouncedImageOfExtent(name, 8, 3),
                    "an extent the filed image does not have must not be answered");
            assertEquals(0, registry.leaseStaleAnnouncementsDropped());
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void announcedImageDoorDropsAnImageFiledUnderAPreviousLease() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 11;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        try {
            VulkanTextureRegistry registry = doorRegistry();
            BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
            fileAnnounced(registry, name, image);

            // The lease ends and the integer is generated again for a different texture.
            ledger.removeName(name);
            ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);

            assertNull(readDoor(registry, name),
                    "the previous owner's announced image must not answer for the recycled name");
            assertEquals(1, registry.leaseStaleAnnouncementsDropped(),
                    "the stale drop through the door must be counted");
            assertFalse(registry.hasAnnouncedImageOfExtent(name, 2, 2),
                    "once dropped, the image stays gone for the public door too");
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void announcedImageDoorDropsAnImageWithNoLeaseStamp() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 12;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        try {
            VulkanTextureRegistry registry = doorRegistry();
            // Filed directly into the image map with no stamp beside it: the stamp
            // map's default 0 must not let it pass as lease-current.
            Field images = VulkanTextureRegistry.class.getDeclaredField("announcedImages");
            images.setAccessible(true);
            @SuppressWarnings("unchecked")
            it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<BufferedImage> map =
                    (it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<BufferedImage>) images.get(registry);
            map.put(name, new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB));

            assertNull(readDoor(registry, name),
                    "an unstamped announced image cannot be attributed to this lease");
            assertEquals(1, registry.leaseStaleAnnouncementsDropped());
        } finally {
            ledger.removeName(name);
        }
    }

    // --- The owned-entry read door (#1646), executed on a real registry --------
    //
    // The bare-name sampling doors answered with whatever entry the bare integer
    // named: the memo, the announcements and the capture store were lease-stamped,
    // the entry itself was not, so a delete that never reached forgetTexture left
    // the previous owner's mirror answering for a recycled name - the seat behind
    // the title panorama presenting font-atlas glyphs. The tests below drive
    // facet$liveEntry itself, the door existing / get / imageFor / blitInto now
    // share, on an allocated registry holding a filed entry.

    private static VulkanTextureRegistry entryRegistry() throws Exception {
        VulkanTextureRegistry registry = TestInstances.allocate(VulkanTextureRegistry.class);
        setDoorField(registry, "entries",
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object>());
        setDoorField(registry, "memoTextureIds", filledMemoIds());
        setDoorField(registry, "memoTextures", new VulkanGlTexture[VulkanTextureRegistry.facet$memoSlots()]);
        setDoorField(registry, "memoAnnouncedGenerations",
                new int[VulkanTextureRegistry.facet$memoSlots()]);
        setDoorField(registry, "memoLeaseGenerations", new int[VulkanTextureRegistry.facet$memoSlots()]);
        setDoorField(registry, "staleIds", new it.unimi.dsi.fastutil.ints.IntOpenHashSet());
        setDoorField(registry, "mirrorSourceById",
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<String>());
        return registry;
    }

    private static int[] filledMemoIds() {
        int[] ids = new int[VulkanTextureRegistry.facet$memoSlots()];
        java.util.Arrays.fill(ids, Integer.MIN_VALUE);
        return ids;
    }

    private static Object fileEntry(VulkanTextureRegistry registry, int name, int stampedLease)
            throws Exception {
        Class<?> entryClass = Class.forName(
                "org.soutalab.facet.vulkan.VulkanTextureRegistry$Entry");
        java.lang.reflect.Constructor<?> ctor = entryClass.getDeclaredConstructor(
                int.class, int.class, int.class, VulkanGlTexture.class, int.class, int.class);
        ctor.setAccessible(true);
        Object entry = ctor.newInstance(Integer.valueOf(name), Integer.valueOf(4), Integer.valueOf(4),
                null, Integer.valueOf(1), Integer.valueOf(stampedLease));
        Field entriesField = VulkanTextureRegistry.class.getDeclaredField("entries");
        entriesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object> entries =
                (it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object>) entriesField.get(registry);
        entries.put(name, entry);
        return entry;
    }

    private static Object readEntryDoor(VulkanTextureRegistry registry, int name) throws Exception {
        Method door = VulkanTextureRegistry.class
                .getDeclaredMethod("facet$liveEntry", int.class);
        door.setAccessible(true);
        return door.invoke(registry, Integer.valueOf(name));
    }

    @Test
    void entryDoorReturnsTheFiledEntryForTheCurrentLease() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 20;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        try {
            VulkanTextureRegistry registry = entryRegistry();
            Object entry = fileEntry(registry, name, ledger.leaseGeneration(name));

            assertSame(entry, readEntryDoor(registry, name),
                    "an entry filed under the name's current lease still answers");
            assertEquals(0, registry.leaseStaleEntriesDropped());
            assertTrue(VulkanTextureRegistry.facet$entryLeaseCurrent(
                    ledger.leaseGeneration(name), ledger.leaseGeneration(name)));
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void entryDoorDropsAnEntryFiledUnderAPreviousLease() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int name = BASE + 21;
        ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);
        try {
            VulkanTextureRegistry registry = entryRegistry();
            fileEntry(registry, name, ledger.leaseGeneration(name));

            // The lease ends without the registry's forgetTexture running (the
            // missed-delete seat), and the integer is generated again for a
            // different texture.
            ledger.removeName(name);
            ledger.addName(name, GlsmNameLedger.NameKind.TEXTURE);

            assertNull(readEntryDoor(registry, name),
                    "the previous owner's mirror must not answer for the recycled name");
            assertEquals(1, registry.leaseStaleEntriesDropped(),
                    "the stale drop through the door must be counted");
            assertNull(readEntryDoor(registry, name),
                    "once dropped, the entry stays gone");
            assertEquals(1, registry.leaseStaleEntriesDropped(),
                    "a missing entry is not a second stale drop");
            assertFalse(VulkanTextureRegistry.facet$entryLeaseCurrent(
                    1, ledger.leaseGeneration(name)));
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void aMalformedPendingEntryDoesNotAbortTheRemainingReplay() throws Exception {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int malformed = BASE + 13;
        int kept = BASE + 14;
        ledger.addName(malformed, GlsmNameLedger.NameKind.TEXTURE);
        ledger.addName(kept, GlsmNameLedger.NameKind.TEXTURE);
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);

        Field pendingField = FacetBackends.class.getDeclaredField("PENDING_TEXTURE_UPLOADS");
        pendingField.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Object[]> pending = (List<Object[]>) pendingField.get(null);
        synchronized (pending) {
            // A stamp that is not an Integer: reading it used to throw outside the
            // install loop's guard, after the list was already cleared, losing
            // every entry queued behind it.
            pending.add(new Object[] { Integer.valueOf(malformed), image, "not-a-stamp" });
        }
        FacetBackends.notePendingTextureUpload(kept, image);

        List<Integer> replayed = new ArrayList<Integer>();
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(new FacetBackend() {
                @Override
                public String getName() {
                    return "lease-test-malformed";
                }

                @Override
                public void updateTimings() {
                }

                @Override
                public String getTransferQueueDebugString() {
                    return "";
                }

                @Override
                public void delete() {
                }

                @Override
                public void announceTextureUpload(int glTextureId, BufferedImage announced) {
                    replayed.add(Integer.valueOf(glTextureId));
                }
            });
        } finally {
            FacetBackends.install(previous);
            ledger.removeName(malformed);
            ledger.removeName(kept);
        }

        assertFalse(replayed.contains(Integer.valueOf(malformed)),
                "the malformed entry itself must not replay");
        assertTrue(replayed.contains(Integer.valueOf(kept)),
                "entries queued behind a malformed one must still replay");
    }
}
