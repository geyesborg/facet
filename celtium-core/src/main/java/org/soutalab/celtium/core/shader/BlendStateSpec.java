package org.soutalab.celtium.core.shader;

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
