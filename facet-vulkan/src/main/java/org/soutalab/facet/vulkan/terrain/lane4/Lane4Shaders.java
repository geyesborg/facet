package org.soutalab.facet.vulkan.terrain.lane4;

/**
 * Lane 4 GLSL 450 shaders (DESIGN-LANE4 §2.3, §3.1, §3.2, §3.3):
 * <ul>
 *   <li>{@link #LOD_VERTEX}: Vertex-pulling MDI decoder for 12-byte {@code LodQuad} and
 *       48-byte std430 {@code LodTileDesc}.</li>
 *   <li>{@link #LOD_FRAGMENT_VANILLA}: Pack-OFF fragment shader with {@code nearOverlapMask16}
 *       discard, Bayer 4&times;4 boundary fade, lightmap lookup, 3D &plusmn;3% micro-noise, and
 *       vanilla atmospheric fog.</li>
 *   <li>{@link #LOD_FRAGMENT_PACK}: Pack-ON Tier 1 post-deferred compose fragment shader with
 *       {@code depthtex1 < 0.999999} near-scene protection, pack sun-direction shading, 3D
 *       micro-noise, and sky-color alpha fog blend into {@code colortex0}. Coarse levels
 *       additionally discard sub-chunks covered by the inner LOD ring (inner-coverage mask,
 *       q-facet-v040-0598), which {@code depthtex1} cannot resolve because the inner LOD
 *       level is drawn in the same compose pass.</li>
 * </ul>
 */
public final class Lane4Shaders {

    private Lane4Shaders() {
    }

    private static final String SHARED_TYPES = """
            struct LodTileDesc {
                ivec3 tileOriginBlocks;
                uint lodAndFlags;
                uint64_t opaqueOffset;
                uint64_t translucentOffset;
                uint opaqueQuadCount;
                uint translucentQuadCount;
                uint packedYBounds;
                uint reserved;
            };
            """;

    public static final String LOD_VERTEX = "#version 450\n"
            + "#extension GL_EXT_shader_explicit_arithmetic_types_int64 : require\n"
            + SHARED_TYPES + """
            layout(std430, set = 0, binding = 0) readonly buffer QuadSlab { uint quadWords[]; };
            layout(std430, set = 0, binding = 1) readonly buffer TileDescs { LodTileDesc descs[]; };

            layout(push_constant) uniform LodPush {
                mat4 mvp;              // 0..63
                vec4 cameraPos;        // 64..79 (xyz = camera world pos, w = nearFadeRadius)
                vec4 fogColor;         // 80..95 (rgb = fog color, a = fogMode: 0=none,1=linear,2=exp,3=exp2)
                vec4 fogParams;        // 96..111 (x = start, y = end, z = density, w = viewportWidth)
                vec4 sunAndViewport;   // 112..127 (xyz = sunDir, w = viewportHeight)
            } pc;

            layout(location = 0) out vec4 vColor;
            layout(location = 1) out vec2 vLightUv;
            layout(location = 2) out vec3 vWorldPos;
            layout(location = 3) out vec3 vNormal;
            layout(location = 4) out float vCamDist;
            layout(location = 5) flat out uint vOverlapInfo; // bit 0..3: subChunkBit, bit 4..19: nearOverlapMask16, bit 20..22: lodLevel, bit 23: isEmissive, bit 24: isWater

            const int CORNER_U[6] = int[6](0, 1, 1, 0, 1, 0);
            const int CORNER_V[6] = int[6](0, 0, 1, 0, 1, 1);
            const int CORNER_IDX[6] = int[6](0, 1, 2, 0, 2, 3);

            void main() {
                uint tileSlot = uint(gl_InstanceIndex);
                LodTileDesc desc = descs[tileSlot];
                uint lodLevel = desc.lodAndFlags & 7u;
                float voxelSize = float(1u << lodLevel);

                uint quadIdx = uint(gl_VertexIndex) / 6u;
                uint corner = uint(gl_VertexIndex) % 6u;

                uint baseWord = quadIdx * 3u;
                uint w0 = quadWords[baseWord + 0u];
                uint w1 = quadWords[baseWord + 1u];
                uint w2 = quadWords[baseWord + 2u];

                float qx = float(w0 & 31u);
                float qz = float((w0 >> 5u) & 31u);
                float qy = float((w0 >> 10u) & 255u);
                uint axis = (w0 >> 18u) & 3u;
                bool negFace = ((w0 >> 20u) & 1u) != 0u;
                float extU = float(((w0 >> 21u) & 31u) + 1u);
                float extV = float(((w0 >> 26u) & 63u) + 1u);

                float cu = float(CORNER_U[corner]);
                float cv = float(CORNER_V[corner]);
                // Mirror U exactly when Lane 1 does (Lane1Shaders winding contract): the fixed
                // (U, V) basis winds CCW seen from -X / -Y / +Z, so only the opposite outward
                // faces need the mirror. Mirroring on negFace alone flipped +X/+Y faces into
                // back-face culling (Lane 4 hole fix, DIAG-LANE4 seat #1).
                if (negFace == (axis == 2u)) {
                    cu = 1.0 - cu;
                }

                vec3 localBlocks;
                vec3 normal;
                if (axis == 1u) {
                    // Y face (horizontal): U = X, V = Z
                    float xOff = (qx + cu * extU) * voxelSize;
                    float zOff = (qz + cv * extV) * voxelSize;
                    float yOff = qy + (negFace ? 0.0 : 1.0);
                    localBlocks = vec3(xOff, yOff, zOff);
                    normal = vec3(0.0, negFace ? -1.0 : 1.0, 0.0);
                } else if (axis == 0u) {
                    // X face (vertical): U = Z, V = Y
                    float xOff = (qx + (negFace ? 0.0 : 1.0)) * voxelSize;
                    float zOff = (qz + cu * extU) * voxelSize;
                    float yOff = qy + cv * extV;
                    localBlocks = vec3(xOff, yOff, zOff);
                    normal = vec3(negFace ? -1.0 : 1.0, 0.0, 0.0);
                } else {
                    // Z face (vertical): U = X, V = Y
                    float xOff = (qx + cu * extU) * voxelSize;
                    float zOff = (qz + (negFace ? 0.0 : 1.0)) * voxelSize;
                    float yOff = qy + cv * extV;
                    localBlocks = vec3(xOff, yOff, zOff);
                    normal = vec3(0.0, 0.0, negFace ? -1.0 : 1.0);
                }

                vec3 worldPos = vec3(desc.tileOriginBlocks) + localBlocks;
                vec3 relPos = worldPos - pc.cameraPos.xyz;
                gl_Position = pc.mvp * vec4(relPos, 1.0);

                float r = float(w1 & 255u) / 255.0;
                float g = float((w1 >> 8u) & 255u) / 255.0;
                float b = float((w1 >> 16u) & 255u) / 255.0;
                float a = float((w1 >> 24u) & 63u) / 63.0;
                uint isWater = (w1 >> 30u) & 1u;
                uint isEmissive = (w1 >> 31u) & 1u;

                uint skyLight = w2 & 15u;
                uint blockLight = (w2 >> 4u) & 15u;
                uint cIdx = uint(CORNER_IDX[corner]);
                if (negFace == (axis == 2u)) {
                    cIdx ^= 1u;
                }
                uint ao2 = (w2 >> (8u + cIdx * 2u)) & 3u;
                float aoMul = 0.65 + 0.35 * (float(ao2) / 3.0);

                vColor = vec4(vec3(r, g, b) * aoMul, a);
                vLightUv = (vec2(float(blockLight), float(skyLight)) + 0.5) / 16.0;
                vWorldPos = worldPos;
                vNormal = normal;
                vCamDist = length(relPos.xz);

                uint subChunkBit = (w2 >> 24u) & 15u;
                uint overlapMask = (desc.lodAndFlags >> 4u) & 65535u;
                vOverlapInfo = subChunkBit | (overlapMask << 4u) | (lodLevel << 20u)
                        | (isEmissive << 23u) | (isWater << 24u);
            }
            """;

    private static final String SHARED_FRAGMENT_HELPERS = """
            // 4x4 Bayer ordered dither matrix for seamless Lane 1 <-> Lane 4 boundary transition (§3.1)
            float bayer4x4(ivec2 p) {
                int x = p.x & 3;
                int y = p.y & 3;
                int idx = y * 4 + x;
                const float m[16] = float[16](
                     0.0/16.0,  8.0/16.0,  2.0/16.0, 10.0/16.0,
                    12.0/16.0,  4.0/16.0, 14.0/16.0,  6.0/16.0,
                     3.0/16.0, 11.0/16.0,  1.0/16.0,  9.0/16.0,
                    15.0/16.0,  7.0/16.0, 13.0/16.0,  5.0/16.0
                );
                return m[idx];
            }

            // Ultra-lightweight 3D coordinate micro-noise (+-3%, 4 ALU ops, 0 texture fetch; §2.3 / L4-3)
            float microNoise3(vec3 p) {
                vec3 cell = floor(p * 0.5);
                float h = fract(sin(dot(cell, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
                return 0.97 + 0.06 * h;
            }
            """;

    private static final String LOD_FRAGMENT_VANILLA_BEFORE_OVERLAP = "#version 450\n"
            + SHARED_FRAGMENT_HELPERS + """
            layout(set = 0, binding = 2) uniform sampler2D lightmapTex;

            layout(push_constant) uniform LodPush {
                mat4 mvp;
                vec4 cameraPos;      // w = nearFadeRadius
                vec4 fogColor;       // a = fogMode
                vec4 fogParams;      // x = start, y = end, z = density, w = viewportWidth
                vec4 sunAndViewport; // xyz = sunDir, w = viewportHeight
            } pc;

            layout(location = 0) in vec4 vColor;
            layout(location = 1) in vec2 vLightUv;
            layout(location = 2) in vec3 vWorldPos;
            layout(location = 3) in vec3 vNormal;
            layout(location = 4) in float vCamDist;
            layout(location = 5) flat in uint vOverlapInfo;

            layout(location = 0) out vec4 outColor;

            void main() {
                uint subChunkBit = vOverlapInfo & 15u;
                uint overlapMask = (vOverlapInfo >> 4u) & 65535u;
                uint lodLevel = (vOverlapInfo >> 20u) & 7u;
                bool isEmissive = ((vOverlapInfo >> 23u) & 1u) != 0u;
                bool isWater = ((vOverlapInfo >> 24u) & 1u) != 0u;

            """;

    private static final String LOD_FRAGMENT_VANILLA_OVERLAP_DISCARD = """
                // Discard fragments whose sub-chunk is covered by a finer level (§3.1):
                // for L1 the mask marks sub-chunks resident in Lane 1; for L2/L3 it marks
                // sub-chunks inside the inner LOD ring's actual coverage (inner-coverage
                // mask, q-facet-v040-0598). Without the coarse-level half, the band of
                // coarse tiles between the scheduling inner-hole exclusion radius and the
                // inner ring's real coverage is drawn coplanar with the inner level and
                // z-fights into a black band — no depth bias separates the two surfaces.
                if (((overlapMask >> subChunkBit) & 1u) != 0u) {
                    discard;
                }

            """;

    private static final String LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_HEAD = """
                // Bayer 4x4 boundary fade over [R_near - 16m .. R_near], gated on the
                // overlap mask (q-facet-v040-1126): the fade assumes Lane 1 presents
                // everything inside R_near, but presentation is exactly what the mask
                // now measures (q-facet-v040-1105). Where the mask bit is clear the
                // finer level does not present this sub-chunk, so fade-discarding the
                // LOD surface opens a sky hole with nothing behind it — leg1123's
                // bottom-center patch, whose surviving pixels sit on the Bayer zero
                // cell. Suppression follows presentation, not distance assumption.
                float nearFade = pc.cameraPos.w;
                if (nearFade > 0.0 && vCamDist < nearFade
                        && ((overlapMask >> subChunkBit) & 1u) != 0u) {
                    float t = clamp((vCamDist - (nearFade - 16.0)) / 16.0, 0.0, 1.0);
                    if (t < bayer4x4(ivec2(gl_FragCoord.xy))) {
                        discard;
                    }
                }

            """;

    // Debug variant head for disableOverlapDiscard: fade stays ungated so the
    // overlap-off A/B isolates the mask family alone (leg1080 Run3 form).
    private static final String LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_HEAD_UNGATED = """
                // Bayer 4x4 boundary fade over [R_near - 16m .. R_near] (ungated debug form)
                float nearFade = pc.cameraPos.w;
                if (nearFade > 0.0 && vCamDist < nearFade) {
                    float t = clamp((vCamDist - (nearFade - 16.0)) / 16.0, 0.0, 1.0);
                    if (t < bayer4x4(ivec2(gl_FragCoord.xy))) {
                        discard;
                    }
                }

            """;

    private static final String LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_TAIL = """
                vec3 light = isEmissive ? vec3(1.0) : texture(lightmapTex, vLightUv).rgb;
                float noise = isWater ? 1.0 : microNoise3(vWorldPos);
                vec3 rgb = vColor.rgb * light * noise;

                // Vanilla atmospheric fog match (L4-3)
                int fogMode = int(pc.fogColor.a + 0.5);
                if (fogMode > 0) {
                    float fogFactor = 1.0;
                    if (fogMode == 1) {
                        fogFactor = clamp((pc.fogParams.y - vCamDist) / max(1.0, pc.fogParams.y - pc.fogParams.x), 0.0, 1.0);
                    } else if (fogMode == 2) {
                        fogFactor = clamp(exp(-pc.fogParams.z * vCamDist), 0.0, 1.0);
                    } else if (fogMode == 3) {
                        float d = pc.fogParams.z * vCamDist;
                        fogFactor = clamp(exp(-(d * d)), 0.0, 1.0);
                    }
                    rgb = mix(pc.fogColor.rgb, rgb, fogFactor);
                }

                outColor = vec4(rgb, vColor.a);
            }
            """;

    // Light debug tails (item 3 instrument 4, q-facet-v040-1094; spec ITEM3-NEXT §4).
    // Mode 1 forces the light term to white so a black wedge that survives it is not a
    // light-feed defect; mode 2 outputs the sampled light term itself (fog bypassed, so
    // the reading is the lightmap value at vLightUv, unmixed); mode 3 outputs vColor
    // alone (albedo x AO, fog bypassed) so colour-side defects separate from light.
    private static final String LOD_FRAGMENT_VANILLA_TAIL_LIGHT_WHITE = """
                vec3 light = vec3(1.0);
                float noise = isWater ? 1.0 : microNoise3(vWorldPos);
                vec3 rgb = vColor.rgb * light * noise;

                // Vanilla atmospheric fog match (L4-3)
                int fogMode = int(pc.fogColor.a + 0.5);
                if (fogMode > 0) {
                    float fogFactor = 1.0;
                    if (fogMode == 1) {
                        fogFactor = clamp((pc.fogParams.y - vCamDist) / max(1.0, pc.fogParams.y - pc.fogParams.x), 0.0, 1.0);
                    } else if (fogMode == 2) {
                        fogFactor = clamp(exp(-pc.fogParams.z * vCamDist), 0.0, 1.0);
                    } else if (fogMode == 3) {
                        float d = pc.fogParams.z * vCamDist;
                        fogFactor = clamp(exp(-(d * d)), 0.0, 1.0);
                    }
                    rgb = mix(pc.fogColor.rgb, rgb, fogFactor);
                }

                outColor = vec4(rgb, vColor.a);
            }
            """;

    private static final String LOD_FRAGMENT_VANILLA_TAIL_LIGHT_ONLY = """
                vec3 light = isEmissive ? vec3(1.0) : texture(lightmapTex, vLightUv).rgb;
                outColor = vec4(light, 1.0);
            }
            """;

    private static final String LOD_FRAGMENT_VANILLA_TAIL_COLOR_ONLY = """
                outColor = vec4(vColor.rgb, vColor.a);
            }
            """;

    private static final String LOD_FRAGMENT_VANILLA_AFTER_OVERLAP =
            LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_HEAD + LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_TAIL;

    public static final String LOD_FRAGMENT_VANILLA = LOD_FRAGMENT_VANILLA_BEFORE_OVERLAP
            + LOD_FRAGMENT_VANILLA_OVERLAP_DISCARD
            + LOD_FRAGMENT_VANILLA_AFTER_OVERLAP;

    /**
     * Returns the Option A (Pack OFF) fragment shader source. When {@code disableOverlapDiscard}
     * is {@code false} (default), returns {@link #LOD_FRAGMENT_VANILLA} unchanged so default
     * SPIR-V and presentation are bit-identical.
     */
    public static String vanillaFragmentSource(boolean disableOverlapDiscard) {
        return vanillaFragmentSource(disableOverlapDiscard, 0);
    }

    /**
     * Option A fragment source with the light debug view (item 3 instrument 4,
     * q-facet-v040-1094): {@code lightDebug} 0 = normal, 1 = light forced to white,
     * 2 = sampled light term only, 3 = vColor only. Out-of-range values resolve to 0.
     * The (false, 0) form returns {@link #LOD_FRAGMENT_VANILLA} itself, bit-identical.
     */
    public static String vanillaFragmentSource(boolean disableOverlapDiscard, int lightDebug) {
        String tail = switch (lightDebug) {
            case 1 -> LOD_FRAGMENT_VANILLA_TAIL_LIGHT_WHITE;
            case 2 -> LOD_FRAGMENT_VANILLA_TAIL_LIGHT_ONLY;
            case 3 -> LOD_FRAGMENT_VANILLA_TAIL_COLOR_ONLY;
            default -> LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_TAIL;
        };
        if (!disableOverlapDiscard && tail == LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_TAIL) {
            return LOD_FRAGMENT_VANILLA;
        }
        return LOD_FRAGMENT_VANILLA_BEFORE_OVERLAP
                + (disableOverlapDiscard ? "" : LOD_FRAGMENT_VANILLA_OVERLAP_DISCARD)
                + (disableOverlapDiscard
                        ? LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_HEAD_UNGATED
                        : LOD_FRAGMENT_VANILLA_AFTER_OVERLAP_HEAD)
                + tail;
    }

    public static final String LOD_FRAGMENT_PACK = "#version 450\n"
            + SHARED_FRAGMENT_HELPERS + """
            layout(set = 0, binding = 2) uniform sampler2D lightmapTex;
            layout(set = 0, binding = 3) uniform sampler2D depthtex1;

            layout(push_constant) uniform LodPush {
                mat4 mvp;
                vec4 cameraPos;      // w = nearFadeRadius
                vec4 fogColor;       // rgb = pack fog color, a = fogMode
                vec4 fogParams;      // x = start, y = end, z = density, w = viewportWidth
                vec4 sunAndViewport; // xyz = sunDir, w = viewportHeight
            } pc;

            layout(location = 0) in vec4 vColor;
            layout(location = 1) in vec2 vLightUv;
            layout(location = 2) in vec3 vWorldPos;
            layout(location = 3) in vec3 vNormal;
            layout(location = 4) in float vCamDist;
            layout(location = 5) flat in uint vOverlapInfo;

            layout(location = 0) out vec4 outColor;

            void main() {
                // Tier 1 non-destructive near-scene protection (D-L4-5):
                // depthtex1 already masks every pixel occupied by near opaque geometry exactly,
                // so Pack compose must NOT also discard on nearOverlapMask16 or nearFade (doing so
                // opens sky holes whenever Lane 1 has partial-section residency or Hi-Z/edge gaps).
                vec2 screenUv = gl_FragCoord.xy / vec2(max(1.0, pc.fogParams.w), max(1.0, pc.sunAndViewport.w));
                float nearDepth = texture(depthtex1, screenUv).r;
                if (nearDepth < 0.999999) {
                    discard;
                }

                // Inner-hole discard for coarse levels only (q-facet-v040-0598):
                // depthtex1 protects against the near scene (Lane 1), but L1 LOD tiles
                // are drawn in this same compose pass, so nothing else stops an L2/L3
                // fragment that overlaps the L1 ring's actual coverage from z-fighting
                // its finer counterpart. L1 itself must NOT discard on its mask here —
                // that mask is Lane 1 residency, already handled by depthtex1 above.
                uint subChunkBit = vOverlapInfo & 15u;
                uint innerOverlapMask = (vOverlapInfo >> 4u) & 65535u;
                uint lodLevel = (vOverlapInfo >> 20u) & 7u;
                if (lodLevel >= 2u && ((innerOverlapMask >> subChunkBit) & 1u) != 0u) {
                    discard;
                }

                bool isEmissive = ((vOverlapInfo >> 23u) & 1u) != 0u;
                bool isWater = ((vOverlapInfo >> 24u) & 1u) != 0u;

                vec3 light = isEmissive ? vec3(1.0) : texture(lightmapTex, vLightUv).rgb;
                // Directional sun shading using PackUniformBuffer sunDir (P2 shadow tax = 0.00 ms)
                float sunLen2 = dot(pc.sunAndViewport.xyz, pc.sunAndViewport.xyz);
                vec3 sunDir = sunLen2 > 1e-12 ? pc.sunAndViewport.xyz * inversesqrt(sunLen2) : vec3(0.0, 1.0, 0.0);
                float ndotl = max(0.0, dot(normalize(vNormal), sunDir));
                float sunFactor = isEmissive ? 1.0 : (0.72 + 0.28 * ndotl);

                float noise = isWater ? 1.0 : microNoise3(vWorldPos);
                vec3 rgb = vColor.rgb * light * sunFactor * noise;

                // Tier 1 horizon-blending fog (q-0292): fogParams carry the pack fog
                // curve already stretched by LodFogCurve so its terminal point sits at
                // the LOD far edge. Tint toward the pack fog color with the same
                // visibility the pack's own gbuffers fog would produce, and let the
                // blend alpha fall toward 0 at fogEnd so colortex0's existing deferred
                // pack sky shows through seamlessly at the horizon (§3.2)
                int fogMode = int(pc.fogColor.a + 0.5);
                float fogVisibility = 1.0;
                if (fogMode == 1) {
                    float fogStart = pc.fogParams.x;
                    float fogEnd = max(fogStart + 16.0, pc.fogParams.y);
                    fogVisibility = clamp((fogEnd - vCamDist) / (fogEnd - fogStart), 0.0, 1.0);
                } else if (fogMode == 2) {
                    fogVisibility = clamp(exp(-pc.fogParams.z * vCamDist), 0.0, 1.0);
                } else if (fogMode == 3) {
                    float d = pc.fogParams.z * vCamDist;
                    fogVisibility = clamp(exp(-(d * d)), 0.0, 1.0);
                }
                rgb = mix(pc.fogColor.rgb, rgb, fogVisibility);
                float finalAlpha = vColor.a * fogVisibility;
                if (finalAlpha < 0.004) {
                    discard;
                }

                outColor = vec4(rgb, finalAlpha);
            }
            """;
}
