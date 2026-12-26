package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.ImageSlot;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    private static final int TEXTURE = 32;
    /** The identity of a pair made for the texture before its framebuffer was bound. */
    private static final long EARLY = RenderTargetRegistry.rawColorTextureIdentity(TEXTURE);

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

        set(pair, "colorView", 1L);
        set(pair, "depthView", 2L);
        set(target, "defaultPair", TestInstances.allocate(pair.getClass()));
        PresentSwapchain swapchain = TestInstances.allocate(PresentSwapchain.class);
        set(swapchain, "publishedFrameImageIdentities", new Int2LongOpenHashMap());
        this.recorder.presentSwapchain = swapchain;
        set(this.recorder, "publishedTextures", new PublishedFrameTextures());
        set(this.recorder, "framebufferIdentityIsMain", new Long2BooleanOpenHashMap());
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

    @Test
    void aFramebufferTakesOverThePairMadeForItsTexture() throws ReflectiveOperationException {
        GllessFrameTarget target = (GllessFrameTarget) this.recorder.frameTarget;
        assertTrue(target.handOverChainPair(PAIR, EARLY));
        this.recorder.presentSwapchain.publishedFrameImageIdentities.put(TEXTURE, EARLY);
        GllessFrameTarget.RecordingSnapshot beforeTheDraw = target.snapshotRecording(null);

        this.recorder.publishedTextures.bindColorTexture(PAIR, TEXTURE, 64, 64);
        this.recorder.facet$settleChainPairForDirectGl(PAIR_IMAGE);

        assertEquals(PAIR_IMAGE, target.chainPairColorImage(PAIR), "the framebuffer has the image the mod draws into");
        assertEquals(PAIR, target.chainPairIdentityForImage(PAIR_IMAGE));
        assertFalse(target.chainPairExists(EARLY));
        assertEquals(PAIR, this.recorder.presentSwapchain.publishedFrameImageIdentities.get(TEXTURE));
        assertFalse(windowClears(), "the framebuffer's first window keeps the mod's picture");

        set(pairOf(target), "acquired", false);
        target.rollbackRecording(beforeTheDraw);
        assertTrue(target.chainPairAcquired(PAIR), "a rollback finds the pair under its new identity");
    }

    @Test
    void thePairStaysWhileNoFramebufferOwnsTheTexture() {
        GllessFrameTarget target = (GllessFrameTarget) this.recorder.frameTarget;
        assertTrue(target.handOverChainPair(PAIR, EARLY));
        this.recorder.facet$settleChainPairForDirectGl(PAIR_IMAGE);
        assertTrue(target.chainPairExists(EARLY));
        assertFalse(target.handOverChainPair(PAIR, EARLY), "there is nothing to hand over");
    }

    @Test
    void onlyATextureIdentityNamesATexture() {
        assertEquals(TEXTURE, RenderTargetRegistry.colorTextureOfRawIdentity(EARLY));
        assertEquals(0, RenderTargetRegistry.colorTextureOfRawIdentity(0x50589385L));
        assertEquals(0, RenderTargetRegistry.colorTextureOfRawIdentity(RenderTargetRegistry.rawFramebufferIdentity(31)));
        assertEquals(0, RenderTargetRegistry.colorTextureOfRawIdentity(
                RenderTargetRegistry.rawColorDepthIdentity(TEXTURE, 33)));
        assertEquals(0, RenderTargetRegistry.colorTextureOfRawIdentity(Long.MIN_VALUE));
    }

    private static Object pairOf(GllessFrameTarget target) throws ReflectiveOperationException {
        Field field = GllessFrameTarget.class.getDeclaredField("chainPairs");
        field.setAccessible(true);
        return ((Long2ObjectLinkedOpenHashMap<?>) field.get(target)).get(PAIR);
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
