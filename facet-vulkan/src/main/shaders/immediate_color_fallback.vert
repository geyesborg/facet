#version 450

// Facet - the narrow-device form of immediate_color_records.vert: the POSITION_COLOR family as drawn on a
// device whose maxPushConstantsSize is below the 256 the full form's layouts declare (the Vulkan guaranteed
// minimum is 128; a Radeon RX 580 reports exactly that). The record reading is identical - the whole block
// already arrives from the draw-record storage buffer - but the fragment twin declares no push block at all,
// so the values it used to read out of the push range (the alpha reference and the fog block) travel as flat
// varyings instead, the same route the textured records pair and the lit ITEM pair already use for them.
// The pipeline built on this pair declares no push range and pushes nothing.

struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0
    vec4 u_MvColumn0;          // 64: dead model-view column
    vec4 u_MvColumn1;          // 80
    vec4 u_MvColumn2;          // 96
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_FogColor;           // 128
    vec4 u_FogParams;          // 144
    vec4 u_FogRow0;            // 160
    vec4 u_FogRow1;            // 176
    vec4 u_FogRow2;            // 192
    vec4 u_RecordPad;          // 208: x the point size this group's point batches were offered under (clamped to the device's effective range where the record was written); yzw pad to the store's 256-byte stride
    vec4 u_RecordPad2;         // 224
    vec4 u_RecordPad3;         // 240
};

layout(std430, set = 0, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec4 a_Color;

layout(location = 0) out vec4 v_Color;
layout(location = 1) out float v_FogDistance;
// Per record, not per run: the alpha reference and the fog block vary between the groups a run merges, so
// they travel with the record instead of the run's push constants.
layout(location = 2) flat out vec4 v_AlphaColour;
layout(location = 3) flat out vec4 v_FogColour;
layout(location = 4) flat out vec4 v_FogParams;
// The alpha-test selector (raw GL enum, 0 = disabled), the value the push form's fragment reads at offset 100.
layout(location = 5) flat out float v_AlphaFunc;

/**
 * The fog coordinate, in eye space: {@code M * position} for this batch's own model view.
 * <p>
 * The three rows above are the affine model view the batch was offered under, so this is exact both for camera-space
 * geometry and for object-space geometry drawn at its own translation. The fixed pipeline computes its fog from the
 * same transformed position. Planar fog (the eye-space depth) is the OpenGL default; radial is what
 * {@code EntityRenderer.setupFog} asks for with {@code GL_NV_fog_distance}.
 */
float facetFogDistance(in DrawRecord record, vec3 position) {
    vec3 eye = vec3(dot(position, record.u_FogRow0.xyz) + record.u_FogRow0.w,
                    dot(position, record.u_FogRow1.xyz) + record.u_FogRow1.w,
                    dot(position, record.u_FogRow2.xyz) + record.u_FogRow2.w);
    int selector = int(record.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    DrawRecord record = records[gl_InstanceIndex];
    v_Color = a_Color;
    v_AlphaColour = record.u_AlphaColour;
    v_FogColour = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    v_AlphaFunc = record.u_MvColumn2.y;
    gl_Position = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
    // The point-list variant of this family's pipeline rasterizes points at this size; every
    // other topology ignores the value. The size is the one the batch asked OpenGL for, supplied
    // per record in the pad's x and clamped to the device's effective range where the record was
    // written - a batch the clamp still moves is counted at the accept path (pointBatchesNarrowed).
    gl_PointSize = record.u_RecordPad.x;
    // Mode 0 means "no fog for this batch", and the rows above are then whatever the previous group left in the shared
    // push block, so the coordinate is not computed at all in that case.
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
}
