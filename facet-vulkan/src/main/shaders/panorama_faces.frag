#version 450
// Native panorama faces pass (#1609 step 3, redesigned for #1178 by the
// q-facet-v040-1682 plan): the analytic form of vanilla GuiMainMenu.drawPanorama.
//
// Vanilla draws the six 256x256 faces as a cube around the camera: projection
// gluPerspective(120 deg, aspect 1), modelview per pass =
// Rx(180 deg) * Rz(90 deg) * translate(jitter) * Rx(pitch) * Ry(yaw)
// * Rface(face), where
// pitch = sin(timer/400)*25+20 deg, yaw = -timer*0.1 deg, and Rface rotates the
// base quad (plane z=+1, tex u=(x+1)/2, v=(y+1)/2) by Ry(90/180/-90 deg) for
// faces 1-3 and Rx(+90/-90 deg) for faces 4-5. The 64 passes differ only by a
// sub-texel jitter translation and accumulate with alpha 1/(k+1), i.e. they are
// a jittered average of one and the same projection; the seven rotate-and-blur
// iterations that follow operate on a kernel far wider than that jitter, so
// this pass evaluates the projection once, jitter-free, per output texel:
//
//   eye ray through the pixel -> undo the rotation chain above ->
//   per face, undo Rface and perspective-divide onto the z=+1 quad.
// (Chain and the quad's tex assignment verified against the decompiled
// GuiMainMenu.drawPanorama: base rotations at GuiMainMenu.java:400-401,
// face rotations :425-447, tex (0,0)/(1,0)/(1,1)/(0,1) at :452-455.)
//
// push.data.xy = (pitch, yaw) in radians. push.data.zw is the #1178 faces-stage
// diagnostic knob (q-facet-v040-1686, opt-in via the facet.debug.panoramaFacesDiagFace
// probes token): when push.data.z > 0.5 the pass ignores the projection and
// outputs array layer int(push.data.w) with identity UVs, so the faces-stage
// readback mean must equal that face's raw decoded mean if the
// decode -> upload -> sampling -> readback chain is lossless.
layout(set = 0, binding = 0) uniform sampler2DArray u_Faces;
layout(push_constant) uniform Push { vec4 data; } push;
layout(location = 0) in vec2 v_Uv;
layout(location = 0) out vec4 o_Color;

vec3 rotX(vec3 v, float a) {
    float c = cos(a), s = sin(a);
    return vec3(v.x, c * v.y - s * v.z, s * v.y + c * v.z);
}

vec3 rotY(vec3 v, float a) {
    float c = cos(a), s = sin(a);
    return vec3(c * v.x + s * v.z, v.y, -s * v.x + c * v.z);
}

// Direction in face `face`'s local frame (inverse of vanilla's Rface).
vec3 faceLocal(int face, vec3 d) {
    if (face == 1) return rotY(d, -1.57079632679);
    if (face == 2) return rotY(d, 3.14159265359);
    if (face == 3) return rotY(d, 1.57079632679);
    if (face == 4) return rotX(d, -1.57079632679);
    if (face == 5) return rotX(d, 1.57079632679);
    return d;
}

void main() {
    if (push.data.z > 1.5) {
        // K3 texelFetch arm: identity texel coordinates, no sampler/filter.
        ivec2 texel = min(ivec2(v_Uv * vec2(256.0)), ivec2(255));
        o_Color = vec4(texelFetch(u_Faces, ivec3(texel, int(push.data.w + 0.5)), 0).rgb, 1.0);
        return;
    }
    if (push.data.z > 0.5) {
        o_Color = vec4(texture(u_Faces, vec3(v_Uv, float(int(push.data.w + 0.5)))).rgb, 1.0);
        return;
    }
    // Work-image texel -> GL NDC of the vanilla 256x256 viewport (the work
    // image's row 0 is the framebuffer's top row).
    vec2 ndc = vec2(v_Uv.x * 2.0 - 1.0, 1.0 - v_Uv.y * 2.0);
    // Eye-space ray: ndc = f * (x, y) / -z with f = 1/tan(120 deg / 2).
    vec3 dir = vec3(ndc * 1.73205080757, -1.0);
    // Undo the modelview rotation chain:
    // inverse(Rx(180) * Rz(90) * Rx(pitch) * Ry(yaw))
    //   = Ry(-yaw) * Rx(-pitch) * Rz(-90) * Rx(-180), applied rightmost first.
    dir = vec3(dir.x, -dir.y, -dir.z); // Rx(-180 deg) == Rx(180 deg)
    dir = vec3(dir.y, -dir.x, dir.z);  // Rz(-90 deg)
    dir = rotX(dir, -push.data.x);
    dir = rotY(dir, -push.data.y);

    vec3 color = vec3(0.0);
    for (int face = 0; face < 6; face++) {
        vec3 local = faceLocal(face, dir);
        if (local.z > 0.0 && abs(local.x) <= local.z && abs(local.y) <= local.z) {
            vec2 uv = vec2(0.5 + 0.5 * local.x / local.z,
                           0.5 + 0.5 * local.y / local.z);
            color = texture(u_Faces, vec3(uv, float(face))).rgb;
            break;
        }
    }
    o_Color = vec4(color, 1.0);
}
