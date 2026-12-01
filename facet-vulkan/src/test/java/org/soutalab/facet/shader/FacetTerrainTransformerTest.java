package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.FacetTerrainTransformer;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FacetTerrainTransformerTest {

    @Test
    void detectsTerrainVertexRequirementsAccurately() {
        TerrainVertexRequirements none = FacetTerrainTransformer.detectVertexRequirements(
                "#version 120\nvoid main() { gl_Position = ftransform(); }");
        assertFalse(none.mcEntity());
        assertEquals(0, none.auxiliaryBytesPerQuad());

        TerrainVertexRequirements full = FacetTerrainTransformer.detectVertexRequirements(
                "#version 120\nattribute vec2 mc_Entity;\nattribute vec4 at_tangent;\nattribute vec2 mc_midTexCoord;\n"
                        + "attribute vec4 at_midBlock;\n"
                        + "void main() { vec3 n = gl_Normal; gl_Position = ftransform(); }");
        assertTrue(full.mcEntity());
        assertTrue(full.normal());
        assertTrue(full.tangent());
        assertTrue(full.midTexCoord());
        assertTrue(full.midBlock());
        assertEquals(2, full.auxiliaryBytesPerQuad());
        assertEquals(16, full.midBlockBytesPerQuad());
        assertTrue(full.needsMidBlockColumn());
    }

    @Test
    void transformsLegacyTerrainShaderToFacetNativeInputs() {
        String vsh = """
                #version 120
                attribute vec2 mc_Entity;
                varying vec2 texcoord;
                varying vec4 color;
                void main() {
                    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                    color = gl_Color;
                    float id = mc_Entity.x;
                    gl_Position = ftransform();
                }
                """;
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                varying vec4 color;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord) * color;
                }
                """;

        Map<PatchShaderType, String> result = TransformPatcher.patchFacetTerrain(vsh, null, fsh);
        assertNotNull(result);
        String patchedVsh = result.get(PatchShaderType.VERTEX);
        String patchedFsh = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(patchedVsh);
        assertNotNull(patchedFsh);

        assertTrue(patchedVsh.contains("facet_Position"), "should inject Facet native position input");
        assertTrue(patchedVsh.contains("facet_Color"), "should remap gl_Color to facet_Color");
        // Method A (diagnosis T0-2): the vertex values are pulled from the lane's
        // storage buffers by the fetch header - no vertex inputs survive, and
        // mc_Entity is decoded from the fetch at its use site, not read from a
        // location-6 attribute.
        assertTrue(patchedVsh.contains("vec3 facet_Position;"),
                "position should be a plain global the fetch assigns");
        assertFalse(patchedVsh.contains("in vec3 facet_Position"),
                "no vertex input may survive the fetch unification");
        assertTrue(patchedVsh.contains("facet_fetchEntityRaw"),
                "mc_Entity should decode through the fetch's entity read");
        assertTrue(patchedVsh.contains("iris_Entity()"),
                "mc_Entity uses should lower to the lazy entity function");
        assertFalse(patchedVsh.contains("layout(location = 6"),
                "the location-6 mc_Entity attribute is gone");
        assertFalse(patchedVsh.contains("u_RegionOffset"),
                "the region offset is computed by the fetch, never a uniform");
        assertFalse(patchedVsh.contains("_celeritas_"), "must contain zero Celeritas symbols");
        assertTrue(patchedFsh.contains("texture("), "texture2D should be rewritten to core texture()");
    }

    @Test
    void terrainFetchHeadersDifferPerStream() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord);
                }
                """;

        String axis = TransformPatcher.patchFacetTerrain(vsh, null, fsh, null,
                        org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.AXIS)
                .get(PatchShaderType.VERTEX);
        String general = TransformPatcher.patchFacetTerrain(vsh, null, fsh, null,
                        org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.GENERAL)
                .get(PatchShaderType.VERTEX);

        assertTrue(axis.contains("FacetTerrainDescs"), "axis fetch reads the section descriptors");
        assertTrue(axis.contains("uvec4 facet_quads[]"), "axis fetch reads packed axis quads");
        assertFalse(axis.contains("FacetTerrainRects"), "axis fetch has no texture-rect table");
        assertTrue(general.contains("FacetTerrainRects"), "general fetch composes atlas UVs from rects");
        assertTrue(general.contains("float facet_generalWords[]"), "general fetch reads raw quad words");
        assertTrue(axis.contains("facet_RegionOffset"), "the region offset is a fetch global");
        assertTrue(general.contains("facet_RegionOffset"), "the region offset is a fetch global");
    }

    @Test
    void chunkOffsetLowersToTheFetchRegionOffset() {
        String vsh = """
                #version 120
                uniform vec3 chunkOffset;
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform() + vec4(chunkOffset, 0.0);
                }
                """;
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord);
                }
                """;

        String patched = TransformPatcher.patchFacetTerrain(vsh, null, fsh)
                .get(PatchShaderType.VERTEX);
        assertTrue(patched.contains("facet_RegionOffset"),
                "chunkOffset uses should read the fetch-computed region offset");
        assertFalse(patched.contains("uniform vec3 chunkOffset"),
                "the chunkOffset uniform declaration is removed, not zero-written");
    }

    @Test
    void terrainFetchRegionOffsetUsesTheIntegerCameraDifference() {
        // CS-5: the fetch composes the region offset from the camera's split
        // integer/fraction pair, never from a float32 absolute subtraction -
        // at |coordinate| >= 2^24 the old form quantized the offset to whole
        // blocks and the terrain jittered against the camera. The split pair
        // is already supplied by the frame block (Std140UniformPacker), so
        // the header declares exactly those two uniforms.
        String vsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord);
                }
                """;
        for (org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream stream
                : org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.values()) {
            String patched = TransformPatcher.patchFacetTerrain(vsh, null, fsh, null, stream)
                    .get(PatchShaderType.VERTEX);
            assertTrue(patched.contains(
                            "facet_RegionOffset = vec3(d.section * 16 - cameraPositionInt)"
                                    + " - cameraPositionFract;"),
                    stream + " fetch does not use the integer camera difference");
            assertFalse(patched.contains("vec3(d.section) * 16.0 - cameraPosition"),
                    stream + " fetch still subtracts the absolute camera in float32");
            assertTrue(patched.contains("uniform ivec3 cameraPositionInt;"),
                    stream + " fetch does not declare the integer camera");
            assertTrue(patched.contains("uniform vec3 cameraPositionFract;"),
                    stream + " fetch does not declare the fractional camera");
        }
    }

    @Test
    void integerCameraDifferenceIsExactAtEveryWorldCoordinate() {
        // The arithmetic the CS-5 shader form performs, mirrored in Java:
        // vec3(section * 16 - floor(camera)) - fract(camera) must equal
        // section * 16 - camera exactly, in every quadrant and at the world
        // border, where the float32 form it replaces loses whole blocks.
        double[][] cases = {
                {0, -0.25}, {0, 0.0}, {3, 100.5}, {-2, -200.75},
                {1_874_999, 29_999_999.75}, {-1_874_999, -29_999_999.75},
                {1_875_000, 30_000_000.0}, {-1_875_000, -30_000_000.0}};
        for (double[] c : cases) {
            int section = (int) c[0];
            double camera = c[1];
            int cameraInt = (int) Math.floor(camera);
            double cameraFract = camera - Math.floor(camera);
            double viaSplit = (section * 16.0 - cameraInt) - cameraFract;
            double direct = section * 16.0 - camera;
            assertEquals(direct, viaSplit, 0.0,
                    "section " + section + " camera " + camera);
        }
        // The float32 form the shader used before: at the border the camera
        // operand itself rounds onto the 2-block float32 grid (the ulp at
        // 3.0e7 is 2), so a section 15 blocks away is fetched as 16 blocks
        // away - a full block of positional error, the defect pinned shut
        // above. (29,999,999 is a tie on that grid and rounds to even,
        // 30,000,000; the section origin 29,999,984 is representable.)
        float viaFloat = (float) (1_874_999 * 16.0) - (float) 29_999_999.0;
        assertEquals(1.0, Math.abs(viaFloat - (1_874_999 * 16.0 - 29_999_999.0)), 0.0,
                "the float32 form must be a full block off at the border");
    }

    private static final String TANGENT_FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec3 binormal;
            void main() {
                gl_FragData[0] = texture2D(texture, vec2(0.5)) + vec4(binormal, 0.0);
            }
            """;

    /**
     * The at_tangent supply (Neon at_tangent ruling, Wave 3): a terrain vertex
     * shader declaring at_tangent must come out of the terrain patch with the
     * declaration gone and every use lowered to iris_Tangent(), which reads the
     * fetch header's in-shader derivation - in every declaration spelling and on
     * both quad streams. A live location-13 vertex input would be an input no
     * Lane 1 draw ever binds (VUID-vkCmdDraw-None-04007).
     */
    @Test
    void tangentDeclarationsLowerToTheFetchDerivation() {
        String[] declarations = {
                "attribute vec4 at_tangent;",
                "in vec4 at_tangent;",
                "attribute vec3 at_tangent;",
        };
        String[] uses = {
                "binormal = normalize(gl_NormalMatrix * cross(at_tangent.xyz, gl_Normal.xyz) * at_tangent.w);",
                "binormal = normalize(gl_NormalMatrix * cross(at_tangent.xyz, gl_Normal.xyz) * at_tangent.w);",
                "binormal = at_tangent;",
        };
        for (int form = 0; form < declarations.length; form++) {
            String vsh = "#version 120\n" + declarations[form] + "\n"
                    + "varying vec3 binormal;\n"
                    + "void main() {\n"
                    + "    " + uses[form] + "\n"
                    + "    gl_Position = ftransform();\n"
                    + "}\n";
            for (var stream : new org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream[]{
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.AXIS,
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.GENERAL}) {
                String patched = TransformPatcher.patchFacetTerrain(vsh, null, TANGENT_FSH, null, stream)
                        .get(PatchShaderType.VERTEX);
                assertFalse(patched.contains("at_tangent"),
                        "no at_tangent declaration or use may survive (" + declarations[form]
                                + ", " + stream + "): " + patched);
                assertTrue(patched.contains("iris_Tangent()"),
                        "uses lower to the lazy tangent function (" + declarations[form]
                                + ", " + stream + ")");
                assertTrue(patched.contains("facet_fetchTangent()"),
                        "the tangent function reads the fetch derivation (" + declarations[form]
                                + ", " + stream + ")");
            }
        }
        // The vec4 spelling injects the full-width function.
        String vsh = "#version 120\n" + declarations[0] + "\n"
                + "varying vec3 binormal;\n"
                + "void main() {\n"
                + "    " + uses[0] + "\n"
                + "    gl_Position = ftransform();\n"
                + "}\n";
        String patched = TransformPatcher.patchFacetTerrain(vsh, null, TANGENT_FSH)
                .get(PatchShaderType.VERTEX);
        assertTrue(patched.contains("vec4 iris_Tangent()"),
                "the vec4 form injects the unswizzled tangent function: " + patched);
        assertTrue(patched.contains("return facet_fetchTangent();"),
                "the vec4 tangent function returns the fetch derivation unswizzled: " + patched);
    }

    private static final String MID_BLOCK_FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec3 center;
            void main() {
                gl_FragData[0] = texture2D(texture, vec2(0.5)) + vec4(center, 0.0);
            }
            """;

    /**
     * The at_midBlock supply (C4-04, hunt bundle L-I): a terrain vertex shader
     * declaring at_midBlock must come out of the terrain patch with the declaration
     * gone and every use lowered to iris_MidBlock(), which pulls the mesher-baked
     * value from the mid-block column through the fetch header - the vec3 spelling
     * the yardstick packs use (shadow voxelization) and the vec4 spelling (the
     * emission in w) alike, on both quad streams.
     */
    @Test
    void midBlockDeclarationsLowerToTheFetchColumn() {
        String[] declarations = {
                "attribute vec3 at_midBlock;",
                "in vec3 at_midBlock;",
                "attribute vec4 at_midBlock;",
        };
        String[] uses = {
                "center = gl_Vertex.xyz + at_midBlock.xyz / 64.0;",
                "center = gl_Vertex.xyz + at_midBlock.xyz / 64.0;",
                "center = gl_Vertex.xyz + at_midBlock.xyz / 64.0 + vec3(at_midBlock.w);",
        };
        for (int form = 0; form < declarations.length; form++) {
            String vsh = "#version 120\n" + declarations[form] + "\n"
                    + "varying vec3 center;\n"
                    + "void main() {\n"
                    + "    " + uses[form] + "\n"
                    + "    gl_Position = ftransform();\n"
                    + "}\n";
            for (var stream : new org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream[]{
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.AXIS,
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.GENERAL}) {
                String patched = TransformPatcher.patchFacetTerrain(vsh, null, MID_BLOCK_FSH, null, stream)
                        .get(PatchShaderType.VERTEX);
                assertFalse(patched.contains("at_midBlock"),
                        "no at_midBlock declaration or use may survive (" + declarations[form]
                                + ", " + stream + "): " + patched);
                assertTrue(patched.contains("iris_MidBlock()"),
                        "uses lower to the lazy mid-block function (" + declarations[form]
                                + ", " + stream + ")");
                assertTrue(patched.contains("facet_fetchMidBlock()"),
                        "the mid-block function reads the fetch column (" + declarations[form]
                                + ", " + stream + ")");
            }
        }
        // The vec3 spelling injects the xyz projection of the fetched vec4.
        String vsh = "#version 120\n" + declarations[0] + "\n"
                + "varying vec3 center;\n"
                + "void main() {\n"
                + "    " + uses[0] + "\n"
                + "    gl_Position = ftransform();\n"
                + "}\n";
        String patched = TransformPatcher.patchFacetTerrain(vsh, null, MID_BLOCK_FSH)
                .get(PatchShaderType.VERTEX);
        assertTrue(patched.contains("vec3 iris_MidBlock()"),
                "the vec3 form injects the xyz projection: " + patched);
        assertTrue(patched.contains("return facet_fetchMidBlock().xyz;"),
                "the vec3 mid-block function projects the fetched value: " + patched);
    }

    /** A terrain shader that never declares at_midBlock gets no mid-block injection. */
    @Test
    void midBlockIsNotInjectedWhenUndeclared() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String patched = TransformPatcher.patchFacetTerrain(vsh, null, MID_BLOCK_FSH)
                .get(PatchShaderType.VERTEX);
        assertFalse(patched.contains("iris_MidBlock"),
                "no iris_MidBlock may be injected into a shader that never declared at_midBlock");
    }

    /**
     * D-3 + H3-02 (hunt bundle L-I) at the header level: the general stream's entity
     * fetch reads the shared mc_Entity column at the axis-then-general index (it was
     * a constant-0 stub while the column was axis-sized); the axis stream's atlas UV
     * divides per component, so a non-square atlas maps V by its own cell count; and
     * the separate-AO header form carries the AO factor in facet_Color's alpha.
     */
    @Test
    void fetchHeaderSuppliesGeneralEntityPerComponentUvAndSeparateAo() {
        String general = org.soutalab.facet.shader.transform.FacetTerrainFetch.headerGlsl(true);
        assertTrue(general.contains("uint(d.axisCount)"),
                "the general entity fetch indexes past the axis part of the column");
        assertTrue(general.contains("uint(d.mcEntityBase) + localQuad"),
                "the general entity fetch reads the mc_Entity column");
        assertFalse(general.contains("no entity channel"),
                "the constant-0 stub text is gone");

        String axis = org.soutalab.facet.shader.transform.FacetTerrainFetch.headerGlsl(false);
        assertTrue(axis.contains("vec2 cells = vec2(float(max(atlasSize.x / 16, 1)),"),
                "the axis UV divides U by the atlas width in cells");
        assertTrue(axis.contains("float(max(atlasSize.y / 16, 1)))"),
                "the axis UV divides V by the atlas height in cells");
        assertFalse(axis.contains("cellsAcross"),
                "the single-divisor form is gone");
        assertTrue(axis.contains("facet_Color = vec4(tint * shade * aoFactor, alpha);"),
                "the default form bakes AO into the colour product and carries the baked alpha");
        assertTrue(general.contains("facet_Color = vec4(tint * aoFactor * shade, alpha);"),
                "the default general form bakes AO into the colour product and carries the baked alpha");

        String axisSeparate = org.soutalab.facet.shader.transform.FacetTerrainFetch
                .headerGlsl(false, true);
        assertTrue(axisSeparate.contains("facet_Color = vec4(tint * shade, aoFactor);"),
                "separate AO carries the factor in the alpha channel (axis)");
        assertFalse(axisSeparate.contains("aoFactor, alpha"),
                "the baked form is replaced, not duplicated (axis)");
        String generalSeparate = org.soutalab.facet.shader.transform.FacetTerrainFetch
                .headerGlsl(true, true);
        assertTrue(generalSeparate.contains("facet_Color = vec4(tint * shade, aoFactor);"),
                "separate AO carries the factor in the alpha channel (general)");
        assertFalse(generalSeparate.contains("aoFactor * shade, alpha"),
                "the baked form is replaced, not duplicated (general)");
    }

    /** A terrain shader that never declares at_tangent gets no tangent injection. */
    @Test
    void tangentIsNotInjectedWhenUndeclared() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String patched = TransformPatcher.patchFacetTerrain(vsh, null, TANGENT_FSH)
                .get(PatchShaderType.VERTEX);
        assertFalse(patched.contains("iris_Tangent"),
                "no iris_Tangent may be injected into a shader that never declared at_tangent");
    }

    @Test
    void transformsCompositeAndAttributesStages() {
        String compVsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    gl_Position = ftransform();
                    texcoord = gl_MultiTexCoord0.xy;
                }
                """;
        String compFsh = """
                #version 120
                uniform sampler2D colortex0;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(colortex0, texcoord);
                }
                """;

        Map<PatchShaderType, String> comp = TransformPatcher.patchComposite(compVsh, null, compFsh);
        assertNotNull(comp);
        assertNotNull(comp.get(PatchShaderType.VERTEX));
        assertNotNull(comp.get(PatchShaderType.FRAGMENT));

        Map<PatchShaderType, String> attr = TransformPatcher.patchAttributes(compVsh, null, compFsh, InputAvailability.ALL);
        assertNotNull(attr);
        assertNotNull(attr.get(PatchShaderType.VERTEX));
        assertNotNull(attr.get(PatchShaderType.FRAGMENT));
    }

    /**
     * BH5-1: mc_midTexCoord is replaced by the fetch-backed iris_MidTex() only in the
     * vertex stage - the fetch header declaring facet_fetchMidRaw exists only there.
     * A fragment stage declaring and using its own mc_midTexCoord varying keeps it:
     * the old unguarded rewrite stripped the declaration and left calls to an
     * undeclared function, refusing the whole terrain program.
     */
    @Test
    void midTexCoordIsRewrittenOnlyInTheVertexStage() {
        String vsh = """
                #version 120
                attribute vec2 mc_midTexCoord;
                varying vec2 midcoord;
                void main() {
                    midcoord = mc_midTexCoord;
                    gl_Position = ftransform();
                }
                """;
        String fsh = """
                #version 120
                varying vec2 mc_midTexCoord;
                varying vec2 midcoord;
                void main() {
                    gl_FragData[0] = vec4(mc_midTexCoord + midcoord, 0.0, 1.0);
                }
                """;

        Map<PatchShaderType, String> result = TransformPatcher.patchFacetTerrain(vsh, null, fsh);
        assertNotNull(result);
        String patchedVsh = result.get(PatchShaderType.VERTEX);
        String patchedFsh = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(patchedVsh);
        assertNotNull(patchedFsh);

        assertTrue(patchedVsh.contains("iris_MidTex()"),
                "vertex uses of mc_midTexCoord lower to the fetch-backed function");
        assertTrue(patchedVsh.contains("facet_fetchMidRaw"),
                "the vertex stage carries the fetch the replacement calls");
        assertFalse(patchedFsh.contains("iris_MidTex"),
                "the fragment stage must not gain a call to the vertex-only fetch");
        assertFalse(patchedFsh.contains("facet_fetchMidRaw"),
                "the fragment stage has no fetch header to declare facet_fetchMidRaw");
        assertTrue(patchedFsh.contains("mc_midTexCoord"),
                "the fragment stage keeps its own mc_midTexCoord varying");
    }

    /**
     * The terrain vaUV0 seat (R-96, NEON-RULING-BUNDLE-2 sec. 4.1): a terrain
     * vertex shader declaring the modern Iris name vaUV0 must come out of the
     * terrain patch with the declaration gone and every use pointed at the
     * fetched facet_TexCoord global - in both declaration spellings and on
     * both quad streams - so the compiled program carries no vertex input
     * for it (Lane 1 binds no vertex inputs at all). The Lane 2 alias of the
     * same name is pinned separately by VaAttributeAliasTest.
     */
    @Test
    void vaUV0DeclarationsLowerToTheFetchedTexCoord() {
        String[] declarations = {
                "attribute vec2 vaUV0;",
                "in vec2 vaUV0;",
        };
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord);
                }
                """;
        for (String declaration : declarations) {
            String vsh = "#version 120\n" + declaration + "\n"
                    + "varying vec2 texcoord;\n"
                    + "void main() {\n"
                    + "    texcoord = vaUV0;\n"
                    + "    gl_Position = ftransform();\n"
                    + "}\n";
            for (var stream : new org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream[]{
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.AXIS,
                    org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream.GENERAL}) {
                Map<PatchShaderType, String> result =
                        TransformPatcher.patchFacetTerrain(vsh, null, fsh, null, stream);
                String patched = result.get(PatchShaderType.VERTEX);
                assertFalse(patched.contains("vaUV0"),
                        "no vaUV0 declaration or use may survive (" + declaration
                                + ", " + stream + "): " + patched);
                assertTrue(patched.contains("texcoord = facet_TexCoord;"),
                        "uses lower to the fetched texcoord global (" + declaration
                                + ", " + stream + ")");

                PackSpirvCompiler.CompiledProgram compiled =
                        PackSpirvCompiler.SHADERC.compileGraphics(
                                "gbuffers_terrain", patched,
                                result.get(PatchShaderType.FRAGMENT), null);
                assertNotNull(compiled);
                SpirvReflection.ModuleInfo vertex =
                        SpirvReflection.reflect(compiled.spirv().vertexWords());
                assertTrue(vertex.inputs().isEmpty(),
                        "the compiled terrain program carries no vertex inputs ("
                                + declaration + ", " + stream + "): " + vertex.inputs());
            }
        }
    }
}
