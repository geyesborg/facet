package org.soutalab.facet.glcompat.hooks;

/** Accepts command and fence events on the thread issuing GPU work. */
public interface GpuCommandRecorder {
    /** Discards events while allowing the producer to run its checkpoint sequence. */
    GpuCommandRecorder NO_OP = new GpuCommandRecorder() {
        @Override
        public void record(GpuCommandType type, GpuCommandPhase phase, int program,
                           int drawFramebuffer, int operand0, int operand1) {}

        @Override
        public void checkpoint(GpuCheckpointType type, long checkpointId, int commandCode) {}
    };

    /** Stores a command boundary, its cached bindings, and two operation-specific values. */
    void record(GpuCommandType type, GpuCommandPhase phase, int program,
                int drawFramebuffer, int operand0, int operand1);

    /** Associates a fence event and its tracker-assigned ID with the originating command. */
    void checkpoint(GpuCheckpointType type, long checkpointId, int commandCode);
}
