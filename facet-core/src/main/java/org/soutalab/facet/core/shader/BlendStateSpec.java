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
     * on exactly the scopes the padding exists for. A spec whose every entry is
     * padding is already uniform and is returned unchanged.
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
        return this;
    }

    public BlendStateSpec covering(int attachmentCount) {
        if (attachmentCount < 0) {
            throw new IllegalArgumentException("attachmentCount must not be negative");
        }
        if (attachments.size() >= attachmentCount) {
            return this;
        }
        List<AttachmentBlendSpec> widened = new java.util.ArrayList<>(attachments);
        while (widened.size() < attachmentCount) {
            widened.add(AttachmentBlendSpec.noWrite());
        }
        return new BlendStateSpec(widened);
    }
}
