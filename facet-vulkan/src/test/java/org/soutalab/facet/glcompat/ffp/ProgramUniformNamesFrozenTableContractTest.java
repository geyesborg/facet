package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code Program.UNIFORM_NAMES} is read by slot in
 * {@code resolveLocations}: index i is queried for its uniform location and
 * filed into the matching {@code loc*} field, so the table's order is the
 * slot contract. As a bare array any holder of the reference could rewrite
 * a slot to another uniform's name; frozen as a {@code List.of} table it
 * keeps the same 67 names in the same order and refuses writes.
 */
class ProgramUniformNamesFrozenTableContractTest {

    @Test
    void uniformNamesKeepSlotOrder() throws Exception {
        List<?> names = table();
        assertEquals(List.of(
                "u_ModelViewMatrix", "u_ProjectionMatrix", "u_MVPMatrix", "u_NormalMatrix",
                "u_TextureMatrix0", "u_TextureMatrix2", "u_TextureMatrix3", "u_CurrentNormal",
                "u_WeatherParams0", "u_WeatherParams1", "u_WeatherParams2", "u_WeatherParams3",
                "u_CurrentColor", "u_CurrentTexCoord", "u_CurrentTexCoord2", "u_CurrentTexCoord3",
                "u_CurrentLightmapCoord", "u_LightmapTextureMatrix", "u_LightModelAmbient", "u_MaterialEmission",
                "u_MaterialAmbient", "u_MaterialDiffuse", "u_MaterialSpecular", "u_MaterialShininess",
                "u_Light0Ambient", "u_Light0Diffuse", "u_Light0Specular", "u_Light1Ambient",
                "u_Light1Diffuse", "u_Light1Specular", "u_SceneColor", "u_LightProd0Ambient",
                "u_LightProd0Diffuse", "u_LightProd0Specular", "u_LightProd1Ambient", "u_LightProd1Diffuse",
                "u_LightProd1Specular", "u_Light0Position", "u_Light1Position", "u_NormalScale",
                "u_TexGenObjPlaneS", "u_TexGenObjPlaneT", "u_TexGenObjPlaneR", "u_TexGenObjPlaneQ",
                "u_TexGenEyePlaneS", "u_TexGenEyePlaneT", "u_TexGenEyePlaneR", "u_TexGenEyePlaneQ",
                "u_ClipPlane[0]", "u_ViewportSize", "u_LineWidth", "u_Viewport",
                "u_LineStipple", "u_Sampler0", "u_Sampler1", "u_Sampler2",
                "u_Sampler3", "u_AlphaRef", "u_AtlasGutter", "u_TexEnvColor0",
                "u_TexEnvColor1", "u_TexEnvColor2", "u_TexEnvColor3", "u_OverlayColor",
                "u_SecondaryColor", "u_FogParams", "u_FogColor"), names);
        assertEquals(67, names.size());
        assertEquals(67, Set.copyOf(names).size(), "no slot may repeat another slot's name");
        assertEquals("u_ModelViewMatrix", names.get(0));
        assertEquals("u_ClipPlane[0]", names.get(48));
        assertEquals("u_Sampler0", names.get(53));
        assertEquals("u_AlphaRef", names.get(57));
        assertEquals("u_OverlayColor", names.get(63));
        assertEquals("u_FogColor", names.get(66));
    }

    @Test
    void uniformNamesRefuseWrites() throws Exception {
        List<?> names = table();
        assertFrozen(names);
        assertEquals("u_ModelViewMatrix", names.get(0),
                "a refused write must leave the slot contract intact");
    }

    private static List<?> table() throws Exception {
        Field field = Program.class.getDeclaredField("UNIFORM_NAMES");
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError("UNIFORM_NAMES is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
