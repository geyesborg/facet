package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_LOGIC_OP_COPY;

/**
 * GL's colour logic op - the {@code GL_COLOR_LOGIC_OP} enable and the {@code glLogicOp} opcode - encoded in
 * the one int the immediate state array carries as its logic-op slot.
 * <p>
 * The slot did not exist: every immediate family and the model pipeline hardcoded
 * {@code logicOpEnable(false)}, and neither the enable nor the opcode reached Lane 2's group capture, so a
 * {@code GL_COLOR_LOGIC_OP} + {@code glLogicOp(GL_XOR)} batch (a selection or cursor overlay) drew as a
 * plain colour write while every state readback agreed with it.
 * <p>
 * The opcode is inert while the enable is off (GL ignores it, and Vulkan ignores {@code logicOp} when
 * {@code logicOpEnable} is false), so a disabled state encodes to {@link #DISABLED} whatever the opcode: a mod
 * that sets an opcode once and toggles the enable around a few batches neither splits the groups between
 * them nor builds a pipeline per opcode it never draws with. {@link #DISABLED} is 0, so a scene that never
 * enables the logic op captures the same state - and selects the same pipeline - it always did.
 * <p>
 * The GL-to-Vulkan opcode table is Lane 3's ({@code DirectGlStateTracker.logicOpVk}), shared rather than
 * copied so the two lanes cannot diverge; an unknown opcode is {@code VK_LOGIC_OP_COPY} there, the opcode
 * GL starts with. Baking requires the {@code logicOp} device feature; where the device was not created with
 * it the batch draws without the logic op rather than naming a state the device cannot execute
 * (VUID-VkPipelineColorBlendStateCreateInfo-logicOpEnable-00607), the gate
 * {@code VulkanDirectGlSink} applies on Lane 3.
 */
public final class VulkanLogicOpState {
    /** The logic op off: GL's initial state, and the old hardcoded answer. */
    public static final int DISABLED = 0;
    /** Set in an enabled encoding; the low four bits carry the {@code VkLogicOp} (0..15). */
    static final int ENABLED_BIT = 0x10;

    /** GL enums, spelled out because this class must encode them without a GL context. */
    public static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    public static final int GL_COPY = 0x1503;

    private VulkanLogicOpState() {
    }

    /** {@return the {@code VkLogicOp} one GL opcode maps to}, {@code VK_LOGIC_OP_COPY} for an unknown one. */
    public static int vkLogicOpOf(int glOpcode) {
        return org.soutalab.facet.glcompat.backend.DirectGlStateTracker.logicOpVk(glOpcode);
    }

    /** {@return the encoded state for one captured enable and GL opcode}; see the class comment. */
    public static int encode(boolean enabled, int glOpcode) {
        return enabled ? ENABLED_BIT | (vkLogicOpOf(glOpcode) & 0xF) : DISABLED;
    }

    /** {@return whether one encoded state has the logic op on}. */
    public static boolean enabled(int state) {
        return (state & ENABLED_BIT) != 0;
    }

    /** {@return the {@code logicOpEnable} a pipeline bakes for one encoded state}, gated on the device feature. */
    public static boolean vkLogicOpEnable(int state, boolean logicOpFeatureEnabled) {
        return logicOpFeatureEnabled && enabled(state);
    }

    /** {@return the {@code VkLogicOp} a pipeline bakes for one encoded state}, COPY while disabled. */
    public static int vkLogicOp(int state) {
        return enabled(state) ? state & 0xF : VK_LOGIC_OP_COPY;
    }
}
