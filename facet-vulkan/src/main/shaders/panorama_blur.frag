#version 450
// Native panorama blur pass (#1609 step 3): one iteration of vanilla's
// rotateAndBlurSkybox. Vanilla draws the copied image three times, shifted by
// -1, 0 and +1 texel along u with alpha 1, 1/2 and 1/3, which is an even average
// of the three. It also swaps the axes on every draw, so successive iterations
// blur across the other axis; here the image stays put and the axis alternates.
// push.x = iteration (0-based), push.y = texel size of the working image.
layout(set = 0, binding = 0) uniform sampler2D u_Src;
layout(push_constant) uniform Push { vec4 data; } push;
layout(location = 0) in vec2 v_Uv;
layout(location = 0) out vec4 o_Color;
void main() {
    vec2 axis = (int(push.data.x + 0.5) & 1) == 0 ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
    vec2 offset = axis * push.data.y;
    o_Color = (texture(u_Src, v_Uv - offset) + texture(u_Src, v_Uv)
            + texture(u_Src, v_Uv + offset)) / 3.0;
}
