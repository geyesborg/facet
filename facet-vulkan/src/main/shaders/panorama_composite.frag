#version 450
// Native panorama composite (#1609 step 3): vanilla's final quad, drawn into the
// composite target with alpha forced opaque - the menu background texture is
// opaque by construction (the #1178 dark-panorama seat was a presentation-side
// alpha defect, so the native path pins alpha to 1).
//
// The quad shows only the middle of the working image and turns it a quarter:
// its corners in renderSkybox are u = 0.5 -/+ f1 at the bottom/top of the screen
// and v = 0.5 +/- f2 at the left/right. Those v run bottom-up, the working image
// is stored top-down, so left is 0.5 - f2 here. push.data.xy = (f1, f2),
// NativePanoramaPlan.screenCrop. The target holds the picture bottom row first,
// the order HudCacheCompositePass expects of its source.
layout(set = 0, binding = 0) uniform sampler2D u_Src;
layout(push_constant) uniform Push { vec4 data; } push;
layout(location = 0) in vec2 v_Uv;
layout(location = 0) out vec4 o_Color;
void main() {
    vec2 uv = vec2(0.5 + push.data.x * (v_Uv.y * 2.0 - 1.0),
                   0.5 + push.data.y * (v_Uv.x * 2.0 - 1.0));
    o_Color = vec4(texture(u_Src, uv).rgb, 1.0);
}
