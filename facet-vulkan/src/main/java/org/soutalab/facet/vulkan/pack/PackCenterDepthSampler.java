/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.vulkan.VulkanContext;

import java.lang.foreign.ValueLayout;

/**
 * The centre-depth value computation (ledger R-171): the seat that turns
 * {@code depthtex0}'s centre texel into the frame state's
 * {@code centerDepthSmooth}.
 *
 * <p>Iris computes this value with a dedicated fullscreen pass that blends
 * the centre texel against the previous frame's smoothed texture. Facet has
 * no use for a pass, a pipeline or a ping-pong texture for one float: the
 * executor already runs an asynchronous per-slot readback discipline for its
 * stage timings, so the value rides it. Once per frame, at the head of the
 * composite phase - the point where {@code depthtex0}'s content is final for
 * the frame and equal to what the composite programs are about to read - a
 * single-texel {@code vkCmdCopyImageToBuffer} lands the centre depth in the
 * current slot's 4-byte readback cell. When that slot comes around again
 * (the frame owner has waited on it, the same guarantee
 * {@code readBackTimings} relies on), the value is folded into the smoothing
 * series on the CPU and written into the frame state <em>before</em> the
 * T0-5 supply reads it, so both supply paths (the std140 uniform and the
 * 1x1 {@code iris_centerDepthSmooth} texture) carry the freshest value in
 * the same frame. No per-frame full-image readback, no pipeline stall: the
 * only cost is one extra layout transition pair on the depth image and a
 * 4-byte transfer per frame.
 *
 * <p>The smoothing half-life is the one design constant of this seat. Its
 * value is {@link #HALF_LIFE_SECONDS}; the decay form
 * ({@code 1 - exp(-ln2 * dt / halfLife)}) is the Iris meaning, verified from
 * the Iris-side documentation of {@code CenterDepthSampler}.
 */
final class PackCenterDepthSampler implements AutoCloseable {

    /**
     * The smoothing half-life in seconds. Ruling requested in lanechat
     * (pack-wave3-depthsmooth, 2026-11-30): the Iris original's numeric decay
     * could not be verified from this environment, so this seat carries the
     * value in exactly one place for the ruling to set.
     */
    static final float HALF_LIFE_SECONDS = 0.1f;

    private static final long SLOT_BYTES = 4L;
    private static final String DEPTH_TARGET = "depthtex0";

    private final PackGpuBuffer readback;
    private final boolean[] pending;
    private final CenterDepthSmoothing smoothing = new CenterDepthSmoothing();
    private float halfLifeSeconds = HALF_LIFE_SECONDS;

    PackCenterDepthSampler(VulkanContext context, int framesInFlight) {
        this.readback = new PackGpuBuffer(context.physicalDevice(), context.device(),
                SLOT_BYTES * framesInFlight, PackGpuBuffer.USAGE_TRANSFER_DST);
        this.pending = new boolean[Math.max(1, framesInFlight)];
    }

    void setHalfLifeSeconds(float seconds) {
        if (Float.isFinite(seconds) && seconds > 0.0f) {
            this.halfLifeSeconds = seconds;
        }
    }

    float halfLifeSeconds() {
        return halfLifeSeconds;
    }

    /**
     * Records this frame's centre-depth sample into {@code slot}'s readback
     * cell. Called once per frame, when {@code depthtex0}'s content is final.
     */
    void recordSample(VkCommandBuffer cmd, PackAttachments attachments, int slot) {
        if (attachments.copyReadCenterTexelToBuffer(cmd, DEPTH_TARGET,
                readback.bufferHandle(), slot * SLOT_BYTES)) {
            pending[slot] = true;
        }
    }

    /**
     * Folds the sample {@code slot} recorded on its previous frame into the
     * frame state. Called at the head of {@code executeFrame} for the current
     * slot, before the centre-depth supply reads the state.
     */
    void pollSample(int slot, ShaderFrameState state) {
        if (!pending[slot]) {
            // Issue #4290: a non-pending slot (resize, aborted frame,
            // skipped hiz stage, sync fallback) must not leave the state
            // at the value it was reset to. On the pack worker path the
            // frozen state is copied from the live state every frame and
            // the live state's centerDepthSmooth is never updated, so
            // without this publish the frozen value snaps back to the
            // 0.5f placeholder for one frame - a depth-of-field focus
            // jump. The legacy sync path kept the previous value in the
            // live state itself; publishing the series' current value
            // here preserves exactly that behaviour.
            publishSmoothed(smoothing, state);
            return;
        }
        pending[slot] = false;
        float sample = readback.mapped().get(ValueLayout.JAVA_FLOAT, slot * SLOT_BYTES);
        applySample(smoothing, sample, state, halfLifeSeconds);
    }

    /**
     * The value path of {@link #pollSample} for a non-pending slot,
     * separated from the buffer read so it is testable without a device:
     * publish the smoothing series' current value into the state, if the
     * series has one. An uninitialized series publishes nothing, so a
     * state that has never seen a sample keeps its placeholder.
     */
    static void publishSmoothed(CenterDepthSmoothing smoothing, ShaderFrameState state) {
        if (smoothing.initialized()) {
            state.centerDepthSmooth = smoothing.value();
        }
    }

    /**
     * The value path of {@link #pollSample}, separated from the buffer read
     * so the frame-state connection is testable without a device: fold
     * {@code sample} into the series and publish the smoothed value.
     */
    static void applySample(CenterDepthSmoothing smoothing, float sample, ShaderFrameState state) {
        applySample(smoothing, sample, state, HALF_LIFE_SECONDS);
    }

    static void applySample(CenterDepthSmoothing smoothing, float sample,
                            ShaderFrameState state, float halfLifeSeconds) {
        smoothing.update(sample, state.frameTime, halfLifeSeconds);
        if (smoothing.initialized()) {
            state.centerDepthSmooth = smoothing.value();
        }
    }

    @Override
    public void close() {
        readback.close();
    }
}
