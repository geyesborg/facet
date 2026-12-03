package org.soutalab.facet.glcompat.hooks;

/** Fence lifecycle identifiers stored in Facet GPU flight recordings. */
public enum GpuCheckpointType {
    ISSUED(1),
    COMPLETED(2),
    OVERFLOW(3),
    FAILED(4),
    FENCE_CALL_BEGIN(5),
    FENCE_CALL_RETURNED(6),
    WAIT_CALL_BEGIN(7),
    WAIT_CALL_PENDING(8),
    WAIT_CALL_COMPLETED(9),
    WAIT_CALL_FAILED(10),
    DELETE_CALL_BEGIN(11),
    DELETE_CALL_RETURNED(12);

    private static final GpuCheckpointType[] BY_CODE = new GpuCheckpointType[13];

    static {
        for (GpuCheckpointType value : values()) {
            BY_CODE[value.code] = value;
        }
    }

    private final int code;

    GpuCheckpointType(int code) {
        this.code = code;
    }

    /** Supplies the wire ID assigned to this event. */
    public int code() {
        return code;
    }

    /** Decodes the wire ID or rejects it with an {@link IllegalArgumentException}. */
    public static GpuCheckpointType fromCode(long code) {
        if (code > 0 && code < BY_CODE.length) {
            GpuCheckpointType value = BY_CODE[(int) code];
            if (value != null) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown GPU checkpoint code: " + code);
    }
}
