#version 450
// The masked clear form's fragment stage: the clear colour arrives as a push constant and is
// written to every colour output; the pipeline's per-attachment colour write mask - the GL
// channel mask the clear was issued under - decides which channels actually land. Eight
// outputs cover the widest attachment set a clear can name; outputs past a pipeline's
// attachment count are discarded, and an attachment whose write mask is 0 keeps its texels.
layout(push_constant) uniform Push {
    vec4 color;
} clearPush;

layout(location = 0) out vec4 o_Color0;
layout(location = 1) out vec4 o_Color1;
layout(location = 2) out vec4 o_Color2;
layout(location = 3) out vec4 o_Color3;
layout(location = 4) out vec4 o_Color4;
layout(location = 5) out vec4 o_Color5;
layout(location = 6) out vec4 o_Color6;
layout(location = 7) out vec4 o_Color7;

void main() {
    o_Color0 = clearPush.color;
    o_Color1 = clearPush.color;
    o_Color2 = clearPush.color;
    o_Color3 = clearPush.color;
    o_Color4 = clearPush.color;
    o_Color5 = clearPush.color;
    o_Color6 = clearPush.color;
    o_Color7 = clearPush.color;
}
