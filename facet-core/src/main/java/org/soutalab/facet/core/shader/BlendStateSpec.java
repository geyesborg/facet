package org.soutalab.facet.core.shader;

import java.util.List;
import java.util.Objects;

/**
 * A program's full blend state: one {@link AttachmentBlendSpec} per colour attachment of its
 * {@link AttachmentFormatKey}, in attachment order (design section 2.3: "overall + per-attachment
 * blend spec" - the MRT passes of a pack genuinely differ per attachment, so a single shared spec
 * is not expressible here on purpose).
 */
public record BlendStateSpec(List<AttachmentBlendSpec> attachments) {

    public BlendStateSpec {
        attachments = List.copyOf(Objects.requireNonNull(attachments, "attachments"));
        if (attachments.isEmpty()) {
            throw new IllegalArgumentException("a blend state covers at least one attachment");
        }
    }

    /** The same spec for every one of {@code attachmentCount} attachments. */
    public static BlendStateSpec uniform(AttachmentBlendSpec spec, int attachmentCount) {
        Objects.requireNonNull(spec, "spec");
        if (attachmentCount <= 0) {
            throw new IllegalArgumentException("attachmentCount must be positive");
        }
        AttachmentBlendSpec[] all = new AttachmentBlendSpec[attachmentCount];
        java.util.Arrays.fill(all, spec);
        return new BlendStateSpec(List.of(all));
    }

    public static BlendStateSpec opaque(int attachmentCount) {
        return uniform(AttachmentBlendSpec.opaque(), attachmentCount);
    }

    public AttachmentBlendSpec forAttachment(int index) {
        return attachments.get(index);
    }

    /**
     * This spec under one draw's own blend state. The attachments named by the
     * {@code inheritingSlots} bit set - the ones neither the pack nor the program declares a rule
     * for - take the game's state; the others keep their function. The game's colour mask applies
     * to all of them, as {@code glColorMask} does. Attachments the program does not write stay
     * unwritten. A spec the state does not change is returned unchanged.
     */
    public BlendStateSpec underGameState(int gameBlend, int inheritingSlots) {
        if (gameBlend == GameBlendState.UNKNOWN) {
            return this;
        }
        AttachmentBlendSpec game = GameBlendState.toAttachmentBlendSpec(gameBlend);
        AttachmentBlendSpec[] out = new AttachmentBlendSpec[attachments.size()];
        boolean changed = false;
        for (int i = 0; i < out.length; i++) {
            AttachmentBlendSpec declared = attachments.get(i);
            if (declared.colorWriteMask() == 0) {
                out[i] = declared;
                continue;
            }
            AttachmentBlendSpec source = (inheritingSlots >>> i & 1) != 0 ? game : declared;
            out[i] = new AttachmentBlendSpec(source.blendEnabled(),
                    source.srcColorFactor(), source.dstColorFactor(), source.colorOp(),
                    source.srcAlphaFactor(), source.dstAlphaFactor(), source.alphaOp(),
                    declared.colorWriteMask() & game.colorWriteMask());
            changed |= !out[i].equals(declared);
        }
        return changed ? new BlendStateSpec(List.of(out)) : this;
    }

    /** {@return how many attachments this spec covers} */
    public int attachmentCount() {
        return attachments.size();
    }

    /**
     * This spec widened to cover {@code attachmentCount} attachments, in the sense of
     * GL's draw-buffer selection: the declared entries keep their order and meaning,
     * and every slot past them is {@link AttachmentBlendSpec#noWrite()} - attached by
     * the rendering scope but never written by this program. A spec already covering
     * at least {@code attachmentCount} attachments is returned unchanged.
     */
    /** {@return whether every attachment carries the same blend state as attachment 0} */
    public boolean uniformAcrossAttachments() {
        AttachmentBlendSpec first = attachments.get(0);
        for (int i = 1; i < attachments.size(); i++) {
            if (!attachments.get(i).equals(first)) {
                return false;
            }
        }
        return true;
    }

    /**
     * This spec with every attachment replaced by attachment 0's state, keeping the
     * attachment count. This is the only shape a device created without the
     * {@code independentBlend} feature may serve: the Vulkan rule
     * (VUID-VkPipelineColorBlendStateCreateInfo-pAttachments-00605) requires
     * identical blend state on every attachment unless the feature is enabled,
     * and one shared state for all draw buffers is exactly what GL programs saw
     * before per-buffer blending existed. A spec already uniform across its
     * attachments is returned unchanged.
     */
    public BlendStateSpec flattenedToFirst() {
        if (uniformAcrossAttachments()) {
            return this;
        }
        return uniform(attachments.get(0), attachments.size());
    }

    /**
     * This spec re-indexed into a wider attachment space: entry {@code k} of this
     * spec lands at {@code slots[k]} of the result, and every slot no entry lands
     * on is {@link AttachmentBlendSpec#noWrite()}. This is the composition a
     * program drawn into a shared stage scope needs (diagnosis T0-6): the scope
     * attaches the union of every program's draw buffers, so a program's
     * per-buffer states must sit at the union positions of its own buffers, not
     * at its program-local indices - the same remap the fragment outputs take.
     */
    public BlendStateSpec scattered(int[] slots, int attachmentCount) {
        Objects.requireNonNull(slots, "slots");
        if (slots.length != attachments.size()) {
            throw new IllegalArgumentException("slot map covers " + slots.length
                    + " entries but the spec covers " + attachments.size());
        }
        if (attachmentCount < attachments.size()) {
            throw new IllegalArgumentException("attachmentCount " + attachmentCount
                    + " is smaller than the spec's " + attachments.size() + " entries");
        }
        AttachmentBlendSpec[] out = new AttachmentBlendSpec[attachmentCount];
        java.util.Arrays.fill(out, AttachmentBlendSpec.noWrite());
        boolean[] filled = new boolean[attachmentCount];
        for (int k = 0; k < slots.length; k++) {
            int slot = slots[k];
            if (slot < 0 || slot >= attachmentCount) {
                throw new IllegalArgumentException("slot " + slot + " is outside 0.."
                        + (attachmentCount - 1));
            }
            if (filled[slot]) {
                throw new IllegalArgumentException("two entries land on slot " + slot);
            }
            filled[slot] = true;
            out[slot] = attachments.get(k);
        }
        return new BlendStateSpec(List.of(out));
    }

    /**
     * This spec flattened to one shared state, taken from the first DECLARED
     * entry: the first attachment whose write mask is non-empty, in attachment
     * order. Scope padding ({@link AttachmentBlendSpec#noWrite()}) is not a state
     * the program declared - it only marks attachments the program does not draw
     * into - so a shared-state fallback built from it would silence the program
     * on exactly the scopes the padding exists for. A spec with no declared
     * entry at all - every attachment's write mask is empty, but the entries
     * still differ in blend function, as {@link #underGameState} leaves them
     * when the game's colour mask is empty - flattens to attachment 0's
     * entry: nothing is written either way, and the result is the one shared
     * state a device without {@code independentBlend} requires, where
     * returning this spec unchanged would keep the differing entries the
     * flattening exists to remove.
     */
    public BlendStateSpec flattenedToFirstDeclared() {
        if (uniformAcrossAttachments()) {
            return this;
        }
        for (AttachmentBlendSpec spec : attachments) {
            if (spec.colorWriteMask() != 0) {
                return uniform(spec, attachments.size());
            }
        }
        return uniform(attachments.get(0), attachments.size());
    }

    // Single-entry widening memo (#1822 next25): the per-frame target
    // optimizers in PackFrameExecutor call covering(scopeColourCount) for
    // every fullscreen / final pass, and a program whose declared spec is
    // narrower than the scope re-paid the widening - an ArrayList copy, the
    // record constructor's List.copyOf, and the new record - on every call.
    // The widened value is a pure function of (this, attachmentCount) and
    // this record is immutable, so the last widening is safe to share. The
    // cell is keyed by identity: a race can only lose the memo (one extra
    // widening), never hand back a wrong spec, because a hit requires the
    // exact same source instance and count. Volatile fields publish the
    // result; the source is written last as the commit field and read first.
    private static volatile BlendStateSpec widenMemoSource;
    private static volatile int widenMemoCount = -1;
    private static volatile BlendStateSpec widenMemoResult;

    public BlendStateSpec covering(int attachmentCount) {
        if (attachmentCount < 0) {
            throw new IllegalArgumentException("attachmentCount must not be negative");
        }
        if (attachments.size() >= attachmentCount) {
            return this;
        }
        if (widenMemoSource == this && widenMemoCount == attachmentCount) {
            BlendStateSpec memo = widenMemoResult;
            if (memo != null) {
                return memo;
            }
        }
        // Plain-array widening: the trusted array is the only backing store.
        // List.of(array) is already immutable, so the compact constructor's
        // List.copyOf keeps it as-is instead of copying a second time.
        AttachmentBlendSpec[] widened = attachments.toArray(
                new AttachmentBlendSpec[attachmentCount]);
        java.util.Arrays.fill(widened, attachments.size(), attachmentCount,
                AttachmentBlendSpec.noWrite());
        BlendStateSpec result = new BlendStateSpec(List.of(widened));
        widenMemoResult = result;
        widenMemoCount = attachmentCount;
        widenMemoSource = this;
        return result;
    }
}
