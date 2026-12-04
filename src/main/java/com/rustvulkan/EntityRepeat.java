/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.Arrays;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/**
 * Whole-render repeat cache for entities. A render's emitted feed bytes are
 * cached against a fingerprint of the entity's render inputs; a later call
 * with an identical fingerprint replays the bytes instead of running the
 * Java renderer at all.
 *
 * <p>The fingerprint covers the fields vanilla renderers read — position and
 * rotation (+prevs for interpolation), limb-swing/head/equipment state for
 * living entities, light, hurt/death timers and a data-watcher dirty flag —
 * but it cannot see hidden or modded animation state. Safety therefore comes
 * from proof, not from the field list: a real render re-runs at least every
 * {@link #VERIFY_NANOS} (and whenever the watcher is written) and its bytes
 * are compared against the cache. Identical inputs producing different bytes
 * marks the entity {@code continuous} — it renders fully every frame from
 * then on, exactly as it did before this cache existed. A freshly collected
 * window is not replayable until a second real render with the same fingerprint
 * emits the same bytes: renderers that animate from {@code partialTicks} or
 * hidden frame state fail that proof before they can freeze.
 *
 * <p>Collect renders force full pose bodies (no SAME records), so a cached
 * window is self-contained: every record it holds resolves inside it or
 * names immutable data (body ids, texture handles). Windows containing
 * records whose referent lives outside the render — list-call SAME/MV
 * replays, GUI-family references — are never cached, and windows that splice
 * full list calls drop the matching Java-side replay bases so later SAME
 * emission can't bind to a stale wire state.
 */
public final class EntityRepeat {

    /** Dev-property opt-in ({@code entityRepeat=true}). Semantic poses are the
     * default: they proved neutral-to-faster live without this cache's hidden-input
     * proof burden. Mutable, not static-final — {@code DevAuto} may set it after
     * this class has already loaded. */
    static volatile boolean enabled = false;

    /** {@link #begin} results for {@link JavaModelCapture#enterEntity}. */
    static final int NONE = 0;
    static final int COLLECT = 1;
    static final int REPLAY = 2;

    private static final Reference2ObjectOpenHashMap<Entity, Slot> SLOTS =
            new Reference2ObjectOpenHashMap<>(256);
    /** A tracked entity re-renders for real at least this often: hidden
     * animation state the fingerprint can't see drifts visibly and is caught
     * by the byte compare, which then retires the entity. */
    private static final long VERIFY_NANOS = 250_000_000L;
    /** Frame bound between real renders: inside half of EntityModels' body
     * resend margin (512), so no referent a record could resolve against is
     * ever evicted underneath a replay. */
    private static final int MAX_AGE_FRAMES = 256;
    private static final int MAX_WINDOW = 64 << 10;
    /** renderEntity runs once per render pass per frame; two windows cover it. */
    private static final int MAX_OCCURRENCES = 2;
    private static final long[] NO_BASES = new long[0];

    private static final class Slot {
        /** Input fingerprint per pass. Camera-dependent windows mix the frame
         * camera in; semantic pose-only windows don't have to recollect when it moves. */
        final long[] fingerprints = new long[MAX_OCCURRENCES];
        /** Emitted bytes per render call this frame (one per pass). */
        final byte[][] windows = new byte[MAX_OCCURRENCES][];
        /** {@code (owner<<32)|wireHandle} of each full list call a window
         * splices — replaying one rebases Rust's replay base, so the matching
         * Java probe is dropped (next real write emits a full record). */
        long[][] callBases = new long[MAX_OCCURRENCES][];
        /** Wire owner before the window's first list call and the owner the
         * last TAG_CALL_OWNER inside it set — replay re-establishes both so
         * {@code sentOwner} keeps mirroring the stream. */
        int[] ownerIn = new int[MAX_OCCURRENCES];
        int[] ownerOut = new int[MAX_OCCURRENCES];
        /** A window becomes replayable only after an identical second real render. */
        final boolean[] validated = new boolean[MAX_OCCURRENCES];
        /** Full list-call records are captured in eye space, unlike semantic poses. */
        final boolean[] cameraDependent = new boolean[MAX_OCCURRENCES];
        int occurrences;
        int frame = -1;
        /** Freshness/verification state is per pass: pass 0 proving or refreshing
         * its window says nothing about the pass-1 window. */
        final int[] lastFull = new int[MAX_OCCURRENCES];
        final long[] nextVerify = new long[MAX_OCCURRENCES];
        boolean continuous;
        final boolean[] watcherDirty = new boolean[MAX_OCCURRENCES];
        boolean replayed;
    }

    private EntityRepeat() {
    }

    /** {@code renderEntity} head — decides whether this call renders, replays
     * its cached bytes, or renders so its bytes can be collected. */
    static int begin(Entity e) {
        if (!enabled) {
            return NONE;
        }
        FeedBuffer feed = EntityCapture.feed();
        if (feed == null) {
            return NONE;
        }
        int frame = EntityCapture.frameIndex();
        Slot slot = SLOTS.get(e);
        if (slot == null) {
            if (SLOTS.size() >= 8192) {
                SLOTS.clear();
            }
            slot = new Slot();
            SLOTS.put(e, slot);
            slot.frame = frame;
            slot.occurrences = 1;
            return COLLECT;
        }
        if (slot.frame != frame) {
            slot.frame = frame;
            slot.occurrences = 0;
            slot.replayed = false;
        }
        int occ = slot.occurrences++;
        slot.replayed = false;
        if (occ >= MAX_OCCURRENCES || slot.continuous) {
            return NONE;
        }
        if (slot.windows[occ] == null || !slot.validated[occ] || slot.watcherDirty[occ]
                || frame - slot.lastFull[occ] > MAX_AGE_FRAMES || System.nanoTime() >= slot.nextVerify[occ]) {
            collects++;
            return COLLECT;
        }
        // Interpolated fields make every moved or turned entity's bytes differ —
        // the common reject, before paying for the full fingerprint. Moving
        // entities keep their cached pair: a return to the collected state still
        // matches it, and the frame bound refreshes it either way.
        if (e.posX != e.prevPosX || e.posY != e.prevPosY || e.posZ != e.prevPosZ
                || e.rotationYaw != e.prevRotationYaw || e.rotationPitch != e.prevRotationPitch) {
            return NONE;
        }
        if (inputFingerprint(e, slot.cameraDependent[occ]) != slot.fingerprints[occ]) {
            // State changed without moving — collect the new pair so a stable
            // new state starts replaying next frame. Raw list calls also key
            // on the frame camera: their matrices are eye-space.
            collects++;
            return COLLECT;
        }
        // The window's first list calls resolve under the wire owner the
        // collect saw; restore it if intervening records moved it.
        if (EntityCapture.sentOwnerNow() != slot.ownerIn[occ]) {
            feed.begin(FeedBuffer.TAG_CALL_OWNER, 8).putInt(slot.ownerIn[occ]);
        }
        feed.splice(slot.windows[occ]);
        EntityCapture.syncSentOwner(slot.ownerOut[occ]);
        for (long key : slot.callBases[occ]) {
            EntityCapture.dropCallBase(key);
        }
        slot.replayed = true;
        replays++;
        // Dev stats only (stats=true in rustvulkan-dev.properties): never
        // printed in normal play.
        if (System.nanoTime() >= nextReport) {
            nextReport = System.nanoTime() + 10_000_000_000L;
            if (Boolean.getBoolean("rustvulkan.stats")) {
                RustVulkanMod.LOGGER.info("Entity repeat last 10 s: {} replays, {} collects, {} retired",
                        replays, collects, retired);
            }
            replays = 0;
            collects = 0;
            retired = 0;
        }
        return REPLAY;
    }

    private static long nextReport;
    private static long replays, collects, retired;

    /** Scope end for a {@link #COLLECT} call: the bytes in {@code [from, to)}
     * are this render's complete emission — pose records included, since
     * {@code JavaModelCapture.flush} ran first. Validates the window, compares
     * it against the cache when the fingerprint held, and stores it. */
    static void collect(Entity e, long from, long to, int ownerIn, long feedEpoch) {
        Slot slot = SLOTS.get(e);
        FeedBuffer feed = EntityCapture.feed();
        if (slot == null || feed == null) {
            return;
        }
        int occ = slot.occurrences - 1;
        if (occ < 0 || occ >= MAX_OCCURRENCES) {
            return;
        }
        // A mid-window flush restarted the staging buffer: the early bytes were
        // submitted already and [from, to) no longer names one contiguous render.
        // That is transport pressure, not a property of the entity — skip this
        // collect but keep it eligible for the next frame.
        if (feed.writeEpoch() != feedEpoch) {
            slot.windows[occ] = null;
            slot.validated[occ] = false;
            return;
        }
        // Oversized windows aren't worth caching.
        if (to < from || to - from > MAX_WINDOW) {
            slot.continuous = true;
            slot.windows[occ] = null;
            retired++;
            return;
        }
        int len = (int) (to - from);
        byte[] window = new byte[len];
        if (len > 0) {
            feed.copyOut(from, window);
        }
        int owner = ownerIn;
        int ownerOut = ownerIn;
        int fboDepth = 0;
        long[] bases = null;
        int baseCount = 0;
        boolean hard = false, transientRecords = false, cameraDependent = false;
        int at = 0;
        for (; at + 8 <= len;) {
            int tag = le(window, at);
            long end = at + 8L + (le(window, at + 4) & 0xFFFFFFFFL);
            if (end > len) {
                hard = true;   // a record that doesn't fit can't have been complete
                break;
            }
            switch (tag) {
                case FeedBuffer.TAG_GUI_DRAW_SAME, FeedBuffer.TAG_LIST_CALL_SAME,
                        FeedBuffer.TAG_GUI_REF, FeedBuffer.TAG_LIST_CALL_MV,
                        FeedBuffer.TAG_MATRIX_MODEL_POSE_SAME, FeedBuffer.TAG_GUI_SEGMENT ->
                    // Resolves against a referent outside this render's window:
                    // replay could bind it to different state — never cache.
                    hard = true;
                case FeedBuffer.TAG_GL_LIST, FeedBuffer.TAG_GL_LIST_RESET,
                        FeedBuffer.TAG_FRAME, FeedBuffer.TAG_FRAME_END,
                        FeedBuffer.TAG_ENTITY_TEXTURE, FeedBuffer.TAG_ENTITY_TEXTURE_DATA,
                        FeedBuffer.TAG_ENTITY_TEXTURE_DELETE, FeedBuffer.TAG_RESOURCE_TEXTURE,
                        FeedBuffer.TAG_ASSET_FILE, FeedBuffer.TAG_ASSET_FILE_DATA,
                        FeedBuffer.TAG_ATLAS_LAYOUT, FeedBuffer.TAG_ATLAS_SPRITE,
                        FeedBuffer.TAG_MODEL_FILE, FeedBuffer.TAG_ENTITY_MODEL,
                        FeedBuffer.TAG_FONT_METRICS, FeedBuffer.TAG_FBO_TEXTURE ->
                    // Definition/frame/transport lifecycle, not this render's output —
                    // skip this collect but stay eligible. Texture and file uploads are
                    // one-shot in the live stream; caching them would both make the
                    // second proof render differ and let a replay roll back newer pixels.
                    transientRecords = true;
                case FeedBuffer.TAG_FBO_BEGIN -> fboDepth++;
                case FeedBuffer.TAG_FBO_END -> fboDepth--;
                case FeedBuffer.TAG_CALL_OWNER -> {
                    int nextOwner = le(window, at + 8);
                    if (nextOwner == -1) {
                        // u32::MAX clears Rust's whole SAME/MV replay table; it is a
                        // transport-cache side effect, not this render's output, and
                        // it does not change the current owner. Replaying it would
                        // clear unrelated bases every frame and mis-key this window's
                        // full-call probes.
                        transientRecords = true;
                    } else {
                        owner = nextOwner;
                        ownerOut = nextOwner;
                    }
                }
                case FeedBuffer.TAG_ENTITY_TEXTURE_REGION ->
                    // A CPU pixel patch mutates an already-live texture. Replaying an
                    // old patch can roll back newer uploads ordered outside this render.
                    transientRecords = true;
                case FeedBuffer.TAG_ENTITY_FIRE, FeedBuffer.TAG_GUI_DRAW, FeedBuffer.TAG_GUI_TEXT,
                        FeedBuffer.TAG_PARTICLES, FeedBuffer.TAG_GUI_PANORAMA, FeedBuffer.TAG_GUI_RECTS,
                        FeedBuffer.TAG_NAMEPLATE, FeedBuffer.TAG_FIRST_PERSON,
                        FeedBuffer.TAG_SELECTION_BOX, FeedBuffer.TAG_WEATHER ->
                    // These carry eye-space matrices or billboard/particle camera
                    // inputs. They may be cached, but only keyed to the camera too.
                    cameraDependent = true;
                case FeedBuffer.TAG_LIST_CALL, FeedBuffer.TAG_LIST_CALL_TEX -> {
                    cameraDependent = true;
                    if (bases == null) {
                        bases = new long[8];
                    } else if (baseCount == bases.length) {
                        bases = Arrays.copyOf(bases, baseCount * 2);
                    }
                    bases[baseCount++] = (long) owner << 32 | (le(window, at + 8) & 0xFFFFFFFFL);
                }
                default -> { }
            }
            at = (int) end;
        }
        if (at != len) {
            hard = true;   // trailing partial framing can never replay as a complete record
        }
        if (fboDepth != 0) {
            transientRecords = true;   // an FBO lane crossing the window edge isn't replayable
        }
        if (hard) {
            slot.continuous = true;
            slot.windows[occ] = null;
            slot.validated[occ] = false;
            retired++;
            return;
        }
        if (transientRecords) {
            slot.windows[occ] = null;
            slot.validated[occ] = false;
            slot.callBases[occ] = NO_BASES;
            slot.lastFull[occ] = EntityCapture.frameIndex();
            slot.watcherDirty[occ] = false;
            return;
        }
        long input = inputFingerprint(e, cameraDependent);
        boolean repeated = slot.windows[occ] != null && input == slot.fingerprints[occ]
                && cameraDependent == slot.cameraDependent[occ];
        if (repeated && !Arrays.equals(slot.windows[occ], window)) {
            // Identical inputs, different bytes: the render depends on state the
            // fingerprint can't see (hidden animation, renderer-internal time).
            // It can never be proven stable — full renders from here on.
            slot.continuous = true;
            slot.windows[occ] = null;
            slot.validated[occ] = false;
            retired++;
            return;
        }
        slot.windows[occ] = window;
        slot.validated[occ] = repeated;
        slot.callBases[occ] = bases == null ? NO_BASES : Arrays.copyOf(bases, baseCount);
        slot.ownerIn[occ] = ownerIn;
        slot.ownerOut[occ] = ownerOut;
        slot.fingerprints[occ] = input;
        slot.cameraDependent[occ] = cameraDependent;
        slot.lastFull[occ] = EntityCapture.frameIndex();
        slot.nextVerify[occ] = System.nanoTime() + VERIFY_NANOS;
        slot.watcherDirty[occ] = false;
    }

    /** {@code JavaModelCapture.end}: the owner was replayed, so no scope sits
     * on the stack for it — distinguishes that from a scope leak. */
    static boolean wasReplayed(Object owner) {
        Slot slot = owner instanceof Entity e ? SLOTS.get(e) : null;
        return slot != null && slot.replayed;
    }

    /** {@code EntityDataManager} wrote a value: watcher state carries most
     * modded render inputs the field fingerprint can't enumerate. */
    public static void dataDirty(Entity e) {
        if (e == null) {
            return;
        }
        Slot slot = SLOTS.get(e);
        if (slot != null) {
            java.util.Arrays.fill(slot.watcherDirty, true);
        }
    }

    /** {@code RenderGlobal.onEntityRemoved}: drop the entity's cache. */
    public static void remove(Entity e) {
        SLOTS.remove(e);
    }

    /** World change: nothing cached belongs to the new world. */
    public static void clear() {
        SLOTS.clear();
    }

    /** Entity inputs, plus the frame camera when the cached bytes contain raw
     * eye-space list calls. Semantic pose records carry world positions and are
     * correctly rebased as the camera moves; raw list-call matrices are not. */
    private static long inputFingerprint(Entity e, boolean cameraDependent) {
        long h = fingerprint(e);
        return cameraDependent ? mix(h, cameraFingerprint()) : h;
    }

    private static long cameraFingerprint() {
        CameraCapture.Pose pose = CameraCapture.current();
        if (pose == null) {
            return 0;
        }
        long h = 0x3C79AC492BA7B653L;
        h = mix(h, Double.doubleToRawLongBits(pose.x()));
        h = mix(h, Double.doubleToRawLongBits(pose.y()));
        h = mix(h, Double.doubleToRawLongBits(pose.z()));
        for (float value : pose.transform().view()) {
            h = mix(h, Float.floatToRawIntBits(value));
        }
        return h;
    }

    /** The render inputs vanilla read for an entity — the value a second call
     * with identical bytes must reproduce. Anything it misses is caught by the
     * verify render's byte compare, which retires the entity. */
    private static long fingerprint(Entity e) {
        long h = 0x9E3779B97F4A7C15L;
        h = mix(h, Double.doubleToRawLongBits(e.posX));
        h = mix(h, Double.doubleToRawLongBits(e.posY));
        h = mix(h, Double.doubleToRawLongBits(e.posZ));
        h = mix(h, Double.doubleToRawLongBits(e.prevPosX));
        h = mix(h, Double.doubleToRawLongBits(e.prevPosY));
        h = mix(h, Double.doubleToRawLongBits(e.prevPosZ));
        h = mix(h, Float.floatToRawIntBits(e.rotationYaw));
        h = mix(h, Float.floatToRawIntBits(e.rotationPitch));
        h = mix(h, Float.floatToRawIntBits(e.prevRotationYaw));
        h = mix(h, Float.floatToRawIntBits(e.prevRotationPitch));
        int flags = (e.isBurning() ? 1 : 0) | (e.isInvisible() ? 2 : 0)
                | (e.isGlowing() ? 4 : 0) | (e.isSneaking() ? 8 : 0)
                | (e.isDead ? 16 : 0) | (e.isRiding() ? 32 : 0);
        h = mix(h, flags);
        h = mix(h, e.getTeam() == null ? 0 : e.getTeam().getName().hashCode());
        h = mix(h, JavaModelCapture.lightFor(e));
        if (e instanceof EntityLivingBase living) {
            h = mix(h, Float.floatToRawIntBits(living.limbSwing));
            h = mix(h, Float.floatToRawIntBits(living.limbSwingAmount));
            h = mix(h, Float.floatToRawIntBits(living.prevLimbSwingAmount));
            h = mix(h, Float.floatToRawIntBits(living.rotationYawHead));
            h = mix(h, Float.floatToRawIntBits(living.prevRotationYawHead));
            h = mix(h, Float.floatToRawIntBits(living.renderYawOffset));
            h = mix(h, Float.floatToRawIntBits(living.prevRenderYawOffset));
            h = mix(h, Float.floatToRawIntBits(living.swingProgress));
            h = mix(h, Float.floatToRawIntBits(living.prevSwingProgress));
            h = mix(h, Float.floatToRawIntBits(living.getHealth()));
            h = mix(h, living.hurtTime);
            h = mix(h, living.deathTime);
            h = mix(h, living.getArrowCountInEntity());
            h = mix(h, living.getTicksElytraFlying());
            h = mix(h, living.getItemInUseCount());
            int livingFlags = (living.isElytraFlying() ? 1 : 0) | (living.isChild() ? 2 : 0)
                    | (living.isHandActive() ? 4 : 0)
                    | (living.swingingHand == net.minecraft.util.EnumHand.OFF_HAND ? 8 : 0);
            h = mix(h, livingFlags);
            for (EntityEquipmentSlot slot : EntityEquipmentSlot.values()) {
                h = mix(h, stackKey(living.getItemStackFromSlot(slot)));
            }
            if (living instanceof net.minecraft.entity.EntityLiving mob && mob.getLeashed()
                    && mob.getLeashHolder() != null) {
                Entity holder = mob.getLeashHolder();
                h = mix(h, Double.doubleToRawLongBits(holder.posX));
                h = mix(h, Double.doubleToRawLongBits(holder.posY));
                h = mix(h, Double.doubleToRawLongBits(holder.posZ));
            }
            if (living instanceof EntityPlayer player) {
                h = mix(h, player.isPlayerSleeping() ? 1 : 0);
            }
        }
        return h;
    }

    private static int stackKey(ItemStack stack) {
        return stack.isEmpty() ? 0 : Item.getIdFromItem(stack.getItem())
                + stack.getItemDamage() * 7919 + stack.getCount() * 31
                + (stack.hasEffect() ? 0x80000000 : 0)
                + (stack.hasTagCompound() ? stack.getTagCompound().hashCode() * 268582165 : 0);
    }

    private static long mix(long h, long v) {
        return Long.rotateLeft(h ^ v, 23) * 0xFF51AFD7ED558CCDL;
    }

    /** Little-endian u32 inside a cached window — record framing words. */
    private static int le(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | b[at + 3] << 24;
    }
}
