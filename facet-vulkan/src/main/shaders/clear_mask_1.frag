#version 450
// Masked clear fragment variant for exactly 1 colour attachment(s): declares only
// locations 0..0, so a dynamic-rendering pass with 1 attachment(s) consumes every
// output and no ShaderOutputNotConsumed validation warning is produced (q-facet-v040-2387).
// Generated form of clear_mask.frag; the push-constant clear colour is written to every output.
layout(push_constant) uniform Push {
    vec4 color;
} clearPush;

layout(location = 0) out vec4 o_Color0;

void main() {
    o_Color0 = clearPush.color;
}
