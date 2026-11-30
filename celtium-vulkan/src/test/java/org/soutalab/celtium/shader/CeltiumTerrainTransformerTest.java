package org.soutalab.celtium.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.shader.TerrainVertexRequirements;
import org.soutalab.celtium.shader.model.InputAvailability;
import org.soutalab.celtium.shader.transform.CeltiumTerrainTransformer;
import org.soutalab.celtium.shader.transform.PatchShaderType;
import org.soutalab.celtium.shader.transform.TransformPatcher;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CeltiumTerrainTransformerTest {

    @Test
    void detectsTerrainVertexRequirementsAccurately() {
        TerrainVertexRequirements none = CeltiumTerrainTransformer.detectVertexRequirements(
                "#version 120\nvoid main() { gl_Position = ftransform(); }");
        assertFalse(none.mcEntity());
        assertEquals(0, none.auxiliaryBytesPerQuad());

        TerrainVertexRequirements full = CeltiumTerrainTransformer.detectVertexRequirements(
                "#version 120\nattribute vec2 mc_Entity;\nattribute vec4 at_tangent;\nattribute vec2 mc_midTexCoord;\n"
                        + "void main() { vec3 n = gl_Normal; gl_Position = ftransform(); }");
        assertTrue(full.mcEntity());
        assertTrue(full.normal());
        assertTrue(full.tangent());
        assertTrue(full.midTexCoord());
        assertEquals(2, full.auxiliaryBytesPerQuad());
    }

    @Test
    void transformsLegacyTerrainShaderToCeltiumNativeInputs() {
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

        Map<PatchShaderType, String> result = TransformPatcher.patchCeltiumTerrain(vsh, null, fsh);
        assertNotNull(result);
        String patchedVsh = result.get(PatchShaderType.VERTEX);
        String patchedFsh = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(patchedVsh);
        assertNotNull(patchedFsh);

        assertTrue(patchedVsh.contains("celtium_Position"), "should inject Celtium native position input");
        assertTrue(patchedVsh.contains("celtium_Color"), "should remap gl_Color to celtium_Color");
        // Method A (diagnosis T0-2): the vertex values are pulled from the lane's
        // storage buffers by the fetch header - no vertex inputs survive, and
        // mc_Entity is decoded from the fetch at its use site, not read from a
        // location-6 attribute.
        assertTrue(patchedVsh.contains("vec3 celtium_Position;"),
                "position should be a plain global the fetch assigns");
        assertFalse(patchedVsh.contains("in vec3 celtium_Position"),
                "no vertex input may survive the fetch unification");
        assertTrue(patchedVsh.contains("celtium_fetchEntityRaw"),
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

        String axis = TransformPatcher.patchCeltiumTerrain(vsh, null, fsh, null,
                        org.soutalab.celtium.shader.transform.parameter.CeltiumTerrainParameters.Stream.AXIS)
                .get(PatchShaderType.VERTEX);
        String general = TransformPatcher.patchCeltiumTerrain(vsh, null, fsh, null,
                        org.soutalab.celtium.shader.transform.parameter.CeltiumTerrainParameters.Stream.GENERAL)
                .get(PatchShaderType.VERTEX);

        assertTrue(axis.contains("CeltiumTerrainDescs"), "axis fetch reads the section descriptors");
        assertTrue(axis.contains("uvec4 celtium_quads[]"), "axis fetch reads packed axis quads");
        assertFalse(axis.contains("CeltiumTerrainRects"), "axis fetch has no texture-rect table");
        assertTrue(general.contains("CeltiumTerrainRects"), "general fetch composes atlas UVs from rects");
        assertTrue(general.contains("float celtium_generalWords[]"), "general fetch reads raw quad words");
        assertTrue(axis.contains("celtium_RegionOffset"), "the region offset is a fetch global");
        assertTrue(general.contains("celtium_RegionOffset"), "the region offset is a fetch global");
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

        String patched = TransformPatcher.patchCeltiumTerrain(vsh, null, fsh)
                .get(PatchShaderType.VERTEX);
        assertTrue(patched.contains("celtium_RegionOffset"),
                "chunkOffset uses should read the fetch-computed region offset");
        assertFalse(patched.contains("uniform vec3 chunkOffset"),
                "the chunkOffset uniform declaration is removed, not zero-written");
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
}
