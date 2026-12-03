package org.soutalab.facet.glcompat.hooks;

/** Operation identifiers stored in Facet GPU flight recordings. */
public enum GpuCommandType {
    PROGRAM_USE(1),
    FRAMEBUFFER_BIND(2),
    TEXTURE_BIND(3),
    DRAW_ARRAYS(4),
    DRAW_ELEMENTS(5),
    CLEAR(6),
    COPY_TEX_IMAGE_2D(7),
    COPY_TEX_SUB_IMAGE_2D(8),
    TEX_IMAGE_2D(9),
    TEX_SUB_IMAGE_2D(10),
    BLIT_FRAMEBUFFER(11),
    DISPATCH_COMPUTE(12),
    GENERATE_MIPMAP(13),
    PASS_END(14),
    CLEAR_TEX_IMAGE(15),
    TEX_STORAGE_2D(16),
    COPY_IMAGE_SUB_DATA(17),
    DISPATCH_COMPUTE_INDIRECT(18),
    TEX_IMAGE_3D(19),
    TEX_SUB_IMAGE_3D(20),
    TEX_STORAGE_3D(21);

    private static final GpuCommandType[] BY_CODE = new GpuCommandType[22];

    static {
        for (GpuCommandType value : values()) {
            BY_CODE[value.code] = value;
        }
    }

    private final int code;

    GpuCommandType(int code) {
        this.code = code;
    }

    /** Supplies the wire ID assigned to this event. */
    public int code() {
        return code;
    }

    /** Decodes the wire ID or rejects it with an {@link IllegalArgumentException}. */
    public static GpuCommandType fromCode(long code) {
        if (code > 0 && code < BY_CODE.length) {
            GpuCommandType value = BY_CODE[(int) code];
            if (value != null) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown GPU command code: " + code);
    }
}
