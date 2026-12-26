package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.ImageSlot;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A mod's own program can draw into a side framebuffer before the frame's first Lane 2 window there. That window
 * clears the pair once per frame, and it wiped the mod's picture: a mod's loading screen under vanilla's text was
 * plain white. The production settle and the production clear decision run here on a pair with no device behind it;
 * the arm that records a waiting {@code glClear} needs one and is not covered.
 */
class ChainPairDirectDrawKeepsPictureContractTest {

    private static final long PAIR = 41L;
    private static final long PAIR_IMAGE = 0x68L;

    private Lane2ImmediateRecorder recorder;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        Object pair = TestInstances.allocate(Class.forName(GllessFrameTarget.class.getName() + "$Pair"));
        set(pair, "acquired", true);
        set(pair, "colorImage", PAIR_IMAGE);
        Long2ObjectLinkedOpenHashMap<Object> pairs = new Long2ObjectLinkedOpenHashMap<>();
        pairs.put(PAIR, pair);
        set(target, "chainPairs", pairs);
        Long2LongOpenHashMap owners = new Long2LongOpenHashMap();
        owners.put(PAIR_IMAGE, PAIR);
        set(target, "chainPairOwners", owners);

        this.recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        set(this.recorder, "targetRegistry", new RenderTargetRegistry());
        set(this.recorder, "glsmFrameState", new GlsmFrameState());
        this.recorder.frameTarget = target;
        this.recorder.facet$presentCount = 5;
    }

    @Test
    void theNextWindowKeepsWhatTheModDrew() throws ReflectiveOperationException {
        assertTrue(windowClears(), "the frame's first window clears an untouched pair");
        this.recorder.facet$settleChainPairForDirectGl(PAIR_IMAGE);
        assertFalse(windowClears(), "the pair holds the mod's picture");

        this.recorder.facet$presentCount++;
        assertTrue(windowClears(), "a frame the mod does not draw in clears as before");
    }

    @Test
    void aGameClearAfterTheDrawIsStillOwed() throws ReflectiveOperationException {
        this.recorder.facet$settleChainPairForDirectGl(PAIR_IMAGE);
        this.recorder.targetRegistry.reopenChainPairClearAfterDirectDraw(PAIR, this.recorder.facet$frameSerial());
        assertTrue(windowClears(), "the clear erases the mod's picture, as the game asked");
    }

    @Test
    void aWindowsOwnClearIsNotReopened() throws ReflectiveOperationException {
        this.recorder.targetRegistry.noteChainPairCleared(PAIR, this.recorder.facet$frameSerial(), PAIR);
        this.recorder.facet$settleChainPairForDirectGl(PAIR_IMAGE);
        this.recorder.targetRegistry.reopenChainPairClearAfterDirectDraw(PAIR, this.recorder.facet$frameSerial());
        assertFalse(windowClears(), "the window cleared first; that rule stays once per frame");
    }

    @Test
    void anImageThatIsNoPairsChangesNothing() throws ReflectiveOperationException {
        this.recorder.facet$settleChainPairForDirectGl(0x99L);
        assertTrue(windowClears());
    }

    private boolean windowClears() throws ReflectiveOperationException {
        GllessFrameTarget target = (GllessFrameTarget) this.recorder.frameTarget;
        // The identity the pair was cleared for is the one bound now, as in the window that asks.
        set(this.recorder.targetRegistry, "currentIdentity", PAIR);
        return this.recorder.facet$pairClearNeeded(ImageSlot.CHAIN_PAIR, target.chainPairAcquired(PAIR),
                this.recorder.targetRegistry.chainPairClearContentIdentity(PAIR), PAIR);
    }

    private static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }
}
