#version 450
// Masked clear fragment variant for exactly 6 colour attachment(s): declares only
// locations 0..5, so a dynamic-rendering pass with 6 attachment(s) consumes every
// output and no ShaderOutputNotConsumed validation warning is produced (q-facet-v040-2387).
// Generated form of clear_mask.frag; the push-constant clear colour is written to every output.
layout(push_constant) uniform Push {
    vec4 color;
} clearPush;

layout(location = 0) out vec4 o_Color0;
layout(location = 1) out vec4 o_Color1;
layout(location = 2) out vec4 o_Color2;
layout(location = 3) out vec4 o_Color3;
layout(location = 4) out vec4 o_Color4;
layout(location = 5) out vec4 o_Color5;

void main() {
    o_Color0 = clearPush.color;
    o_Color1 = clearPush.color;
    o_Color2 = clearPush.color;
    o_Color3 = clearPush.color;
    o_Color4 = clearPush.color;
    o_Color5 = clearPush.color;
}
