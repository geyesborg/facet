package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The compat uniform name tables are frozen: each index is the field/slot
 * contract the {@code LF_*}/{@code MF_*}/{@code LOC_*} constants name, and
 * {@code UNIFORM_NAMES} is read by slot when a program links, so a writable
 * array would let any holder of the reference point a slot at another
 * slot's uniform name. All four tables are unmodifiable lists with the
 * same members in the same order, and the built table keeps the base,
 * light, material and clip-plane-mask names at their slots.
 */
class CompatUniformManagerFrozenTablesContractTest {

    @Test
    void lightAndMaterialFieldNamesAreFrozenInOrder() throws Exception {
        List<?> light = table("LIGHT_FIELD_NAMES");
        assertEquals(List.of("ambient", "diffuse", "specular", "position", "halfVector",
                "spotDirection", "spotExponent", "spotCutoff", "spotCosCutoff",
                "constantAttenuation", "linearAttenuation", "quadraticAttenuation"), light);
        assertEquals(CompatUniformManager.LIGHT_FIELDS, light.size());
        assertEquals("ambient", light.get(CompatUniformManager.LF_AMBIENT));
        assertEquals("quadraticAttenuation", light.get(CompatUniformManager.LF_QUADRATIC_ATTEN));
        assertFrozen(light);

        List<?> material = table("MAT_FIELD_NAMES");
        assertEquals(List.of("emission", "ambient", "diffuse", "specular", "shininess"), material);
        assertEquals(CompatUniformManager.MAT_FIELDS, material.size());
        assertEquals("emission", material.get(CompatUniformManager.MF_EMISSION));
        assertEquals("shininess", material.get(CompatUniformManager.MF_SHININESS));
        assertFrozen(material);
    }

    @Test
    void baseAndBuiltUniformNamesAreFrozenAtTheirSlots() throws Exception {
        List<?> base = table("BASE_NAMES");
        assertEquals(CompatUniformManager.LOC_LIGHT_BASE, base.size(),
                "the base names fill exactly the fixed slots before the light fields");
        assertEquals("glsm_ModelViewMatrix", base.get(CompatUniformManager.LOC_MODELVIEW));
        assertEquals("iris_ColorModulator", base.get(CompatUniformManager.LOC_IRIS_COLOR_MODULATOR));
        assertFrozen(base);

        List<?> uniform = table("UNIFORM_NAMES");
        assertEquals(CompatUniformManager.LOC_COUNT, uniform.size());
        assertEquals(base, uniform.subList(0, base.size()),
                "the built table starts with the base names in slot order");
        assertEquals("glsm_LightSource[0].ambient",
                uniform.get(CompatUniformManager.LOC_LIGHT_BASE + CompatUniformManager.LF_AMBIENT));
        assertEquals("glsm_LightSource[1].quadraticAttenuation", uniform.get(
                CompatUniformManager.LOC_LIGHT_BASE + CompatUniformManager.LIGHT_FIELDS
                        + CompatUniformManager.LF_QUADRATIC_ATTEN));
        assertEquals("glsm_FrontMaterial.emission",
                uniform.get(CompatUniformManager.LOC_MAT_BASE + CompatUniformManager.MF_EMISSION));
        assertEquals("glsm_FrontMaterial.shininess",
                uniform.get(CompatUniformManager.LOC_MAT_BASE + CompatUniformManager.MF_SHININESS));
        assertEquals("glsm_ClipPlaneMask", uniform.get(CompatUniformManager.LOC_CLIP_PLANE_MASK));
        assertFrozen(uniform);
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = CompatUniformManager.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(fieldName + " is not a frozen list: " + value);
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
