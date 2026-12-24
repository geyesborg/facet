package org.soutalab.facet.vulkan.bindless;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BindlessTextureBindingTest {

    /** One recorded slot write: (slot, imageView, sampler). */
    private static final class Writes implements BindlessTextureBinding.SlotWriter {
        final List<long[]> calls = new ArrayList<long[]>();

        @Override
        public void writeSlot(int slot, long imageView, long sampler) {
            this.calls.add(new long[]{slot, imageView, sampler});
        }
    }

    private static BindlessTextureBinding binding(Writes writes, AtomicLong retireValue) {
        return new BindlessTextureBinding(null, writes, retireValue::get);
    }

    @Test
    void registrationWritesTheSlotAndReturnsTheHandle() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        int handle = binding.onTextureRegistered(7, 111L, 222L);
        assertEquals(0, binding.slotOf(handle));
        assertEquals(handle, binding.handleOf(7));
        assertEquals(1, binding.registeredCount());
        assertEquals(1, writes.calls.size());
        assertEquals(0L, writes.calls.get(0)[0]);
        assertEquals(111L, writes.calls.get(0)[1]);
        assertEquals(222L, writes.calls.get(0)[2]);
    }

    @Test
    void aReplacedImageTakesANewSlotAndLeavesTheOldOneToTheFramesThatUseIt() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        int first = binding.onTextureRegistered(7, 111L, 222L);
        // The mirror's image was replaced (a resize recreates the view). Draws already recorded
        // still name slot 0, so the new handles go to another slot.
        int second = binding.onTextureRegistered(7, 333L, 444L);
        assertEquals(-1, binding.slotOf(first), "the old slot no longer resolves");
        assertEquals(1, binding.slotOf(second));
        assertEquals(second, binding.handleOf(7));
        assertEquals(1, binding.registeredCount());
        assertEquals(1, binding.pendingReleases());
        assertEquals(2, writes.calls.size());
        assertEquals(1L, writes.calls.get(1)[0]);
        assertEquals(333L, writes.calls.get(1)[1]);
        assertEquals(444L, writes.calls.get(1)[2]);
    }

    @Test
    void releaseIsDeferredUntilTheRetireValueCompletes() {
        Writes writes = new Writes();
        AtomicLong retireValue = new AtomicLong(5L);
        BindlessTextureBinding binding = binding(writes, retireValue);
        binding.onTextureRegistered(7, 111L, 222L);
        binding.onTextureReleased(7);
        assertEquals(0, binding.registeredCount());
        assertEquals(1, binding.pendingReleases());
        // The retired slot is not handed out while its frame may still be in flight.
        int other = binding.onTextureRegistered(8, 555L, 666L);
        assertEquals(1, binding.slotOf(other));
        assertEquals(0, binding.advance(4L));
        assertEquals(1, binding.pendingReleases());
        assertEquals(1, binding.advance(5L));
        assertEquals(0, binding.pendingReleases());
        // Only now may a registration reuse slot 0.
        int third = binding.onTextureRegistered(9, 777L, 888L);
        assertEquals(0, binding.slotOf(third));
    }

    @Test
    void registrationWithTheImageNamedWritesTheSameSlotAsWithout() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        // The four-argument form the registry uses (it names the image behind the view for
        // the slot dump instrument) must behave exactly like the three-argument form:
        // same handle, same slot, same descriptor write.
        int handle = binding.onTextureRegistered(7, 111L, 222L, 999L);
        assertEquals(0, binding.slotOf(handle));
        assertEquals(handle, binding.handleOf(7));
        assertEquals(1, writes.calls.size());
        assertEquals(0L, writes.calls.get(0)[0]);
        assertEquals(111L, writes.calls.get(0)[1]);
        assertEquals(222L, writes.calls.get(0)[2]);
        int again = binding.onTextureRegistered(7, 333L, 444L, 1000L);
        assertEquals(1, binding.slotOf(again));
        assertEquals(2, writes.calls.size());
        assertEquals(333L, writes.calls.get(1)[1]);
        assertEquals(444L, writes.calls.get(1)[2]);
    }

    @Test
    void slotDumpBookkeepingStaysEmptyWhileTheInstrumentIsDisabled() {
        // The test JVM never sets -Dfacet.debug.bindlessSlotDump, so the instrument is
        // disabled here: registrations must leave no bookkeeping behind, which is what
        // keeps the production path exactly as it was before the instrument existed.
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        int handle = binding.onTextureRegistered(7, 111L, 222L, 999L);
        int slot = binding.slotOf(handle);
        assertEquals(0L, binding.writtenImageAt(slot));
        assertEquals(0L, binding.writtenViewAt(slot));
        assertEquals(0L, binding.writtenSamplerAt(slot));
        assertEquals(-1, binding.writtenGlIdAt(slot));
        assertEquals(0, binding.slotJournal().size());
        binding.onTextureReleased(7);
        assertEquals(0, binding.slotJournal().size());
    }

    @Test
    void registrationWithAReleasedViewIsRefusedAndCounted() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        // Row X8: a mirror whose view was already released must not be written into the
        // descriptor array - the slot would name a destroyed handle and a draw sampling it
        // faults the device. The name stays unregistered, so its draws take the per-texture
        // fallback exactly as for a full table.
        int refused = binding.onTextureRegistered(7, 0L, 222L);
        assertEquals(BindlessTextureTable.INVALID_HANDLE, refused);
        assertEquals(BindlessTextureTable.INVALID_HANDLE, binding.handleOf(7));
        assertEquals(0, binding.registeredCount());
        assertEquals(0, writes.calls.size());
        assertEquals(1, binding.deadRegistrations());
    }

    @Test
    void registrationWithAReleasedSamplerIsRefusedAndCounted() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        int refused = binding.onTextureRegistered(7, 111L, 0L, 999L);
        assertEquals(BindlessTextureTable.INVALID_HANDLE, refused);
        assertEquals(0, binding.registeredCount());
        assertEquals(0, writes.calls.size());
        assertEquals(1, binding.deadRegistrations());
    }

    @Test
    void aRefusedRewriteLeavesTheStandingSlotUntouched() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        int handle = binding.onTextureRegistered(7, 111L, 222L);
        // The mirror's replacement image was released before the rewrite arrived: the slot
        // keeps the standing handles and the standing handle is the answer.
        int again = binding.onTextureRegistered(7, 0L, 0L);
        assertEquals(handle, again);
        assertEquals(1, binding.registeredCount());
        assertEquals(1, writes.calls.size());
        assertEquals(111L, writes.calls.get(0)[1]);
        assertEquals(222L, writes.calls.get(0)[2]);
        assertEquals(1, binding.deadRegistrations());
        // A later live replacement is accepted.
        int third = binding.onTextureRegistered(7, 333L, 444L);
        assertEquals(third, binding.handleOf(7));
        assertEquals(2, writes.calls.size());
        assertEquals(333L, writes.calls.get(1)[1]);
    }

    @Test
    void registrationWithANegativeNameIsRefusedAndCounted() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        // A negative name's slot could never resolve (the table's free-slot sentinel is
        // -1), so registering it used to reach the descriptor array as writeSlot(-1, ...)
        // and throw, with the slot left consumed. It is refused like the dead/overflow
        // registrations instead: nothing written, no slot consumed, counted separately.
        assertEquals(BindlessTextureTable.INVALID_HANDLE,
                binding.onTextureRegistered(-1, 111L, 222L));
        assertEquals(BindlessTextureTable.INVALID_HANDLE,
                binding.onTextureRegistered(-5, 111L, 222L, 999L));
        assertEquals(BindlessTextureTable.INVALID_HANDLE, binding.handleOf(-1));
        assertEquals(0, binding.registeredCount());
        assertEquals(0, writes.calls.size());
        assertEquals(2, binding.invalidRegistrations());
        assertEquals(0, binding.deadRegistrations());
        assertEquals(0, binding.overflowRegistrations());
        // A later valid registration still takes slot 0.
        int handle = binding.onTextureRegistered(7, 111L, 222L);
        assertEquals(0, binding.slotOf(handle));
        assertEquals(1, writes.calls.size());
        assertEquals(0L, writes.calls.get(0)[0]);
    }

    @Test
    void aFullTableRefusesAndCountsTheOverflow() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        for (int glId = 1; glId <= BindlessTextureTable.CAPACITY; glId++) {
            binding.onTextureRegistered(glId, glId, glId);
        }
        assertEquals(BindlessTextureTable.CAPACITY, binding.registeredCount());
        int refused = binding.onTextureRegistered(99999, 1L, 1L);
        assertEquals(BindlessTextureTable.INVALID_HANDLE, refused);
        assertEquals(1, binding.overflowRegistrations());
        // A replaced image has no slot to move to either: its name stops resolving, so its draws take
        // the per-texture path, and the slot recorded draws may still sample is not touched.
        assertEquals(BindlessTextureTable.INVALID_HANDLE, binding.onTextureRegistered(1, 42L, 43L));
        assertEquals(BindlessTextureTable.INVALID_HANDLE, binding.handleOf(1));
        assertEquals(2, binding.overflowRegistrations());
        assertEquals(BindlessTextureTable.CAPACITY, writes.calls.size());
        // Once that slot's frame has completed the next registration gets it.
        assertEquals(1, binding.advance(0L));
        assertEquals(0, binding.slotOf(binding.onTextureRegistered(1, 42L, 43L)));
    }

    /**
     * The block atlas: items ask for NEAREST, everything else for the mip chain, many times a frame. A
     * write to a slot a recorded draw names changes that draw, so a flip may write nothing.
     */
    @Test
    void flippingBetweenTwoSamplersNeverWritesASlotAgain() {
        Writes writes = new Writes();
        AtomicLong retireValue = new AtomicLong(5L);
        BindlessTextureBinding binding = binding(writes, retireValue);
        long mipmapped = 1L;
        long nearest = 2L;
        binding.onTextureRegistered(7, 111L, 222L, 999L, mipmapped);
        int itemSlot = binding.slotOf(binding.onTextureRegistered(7, 111L, 333L, 999L, nearest));
        for (int flip = 0; flip < 50; flip++) {
            assertEquals(0, binding.slotOf(binding.onTextureRegistered(7, 111L, 222L, 999L, mipmapped)));
            // The item queued before the flip still finds the filter it was offered under.
            assertEquals(itemSlot, binding.slotForKey(7, nearest));
            assertEquals(0, binding.slotForKey(7, mipmapped));
            assertEquals(itemSlot, binding.slotOf(binding.onTextureRegistered(7, 111L, 333L, 999L, nearest)));
        }
        assertEquals(1, itemSlot);
        assertEquals(2, writes.calls.size(), "one write per filter, none per flip");
        assertEquals(1, binding.registeredCount());
        assertEquals(0, binding.pendingReleases());

        // A third sampler retires the one flipped away from longest ago, and release ends both slots.
        binding.onTextureRegistered(7, 111L, 444L, 999L, 3L);
        assertEquals(-1, binding.slotForKey(7, mipmapped));
        assertEquals(itemSlot, binding.slotForKey(7, nearest));
        assertEquals(1, binding.pendingReleases());
        binding.onTextureReleased(7);
        assertEquals(-1, binding.slotForKey(7, nearest));
        assertEquals(3, binding.pendingReleases());
        assertEquals(0, binding.registeredCount());
        assertEquals(0, binding.advance(4L));
        assertEquals(3, binding.advance(5L));
    }

    @Test
    void aReusedHandlePairWithAnotherIdentityIsWrittenAgain() {
        Writes writes = new Writes();
        BindlessTextureBinding binding = binding(writes, new AtomicLong(0L));
        binding.onTextureRegistered(7, 111L, 222L, 999L, 1L);
        int slot = binding.slotOf(binding.onTextureRegistered(7, 111L, 222L, 999L, 2L));
        assertEquals(1, slot);
        assertEquals(2, writes.calls.size());
    }
}
