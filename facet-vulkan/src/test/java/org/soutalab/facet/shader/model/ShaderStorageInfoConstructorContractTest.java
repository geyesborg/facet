package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code bufferObject.<index>} parser only ever stores size >= 1 with
 * finite positive scales (absolute buffers as 1.0/1.0); the record itself
 * refuses the rest, naming the field, so direct construction cannot freeze
 * a declaration the parser would have dropped or never stored.
 */
class ShaderStorageInfoConstructorContractTest {
    @Test
    void parserShapesStayAccepted() {
        assertEquals(1, new ShaderStorageInfo(1, false, 1.0f, 1.0f).size());
        assertEquals(0.5f, new ShaderStorageInfo(4, true, 0.5f, 0.25f).scaleX());
        // Scales above 1.0 stay accepted, as the parser accepts them.
        assertEquals(2.0f, new ShaderStorageInfo(4, true, 2.0f, 1.5f).scaleX());
    }

    @Test
    void nonPositiveSizeRefusesNamingTheField() {
        assertField("size", () -> new ShaderStorageInfo(0, false, 1.0f, 1.0f));
        assertField("size", () -> new ShaderStorageInfo(-1024, true, 0.5f, 0.5f));
    }

    @Test
    void nonFiniteOrNonPositiveScalesRefuseNamingTheField() {
        assertField("scaleX", () -> new ShaderStorageInfo(4, true, Float.NaN, 0.5f));
        assertField("scaleY", () -> new ShaderStorageInfo(4, true, 0.5f, Float.POSITIVE_INFINITY));
        assertField("scaleX", () -> new ShaderStorageInfo(4, true, 0.0f, 0.5f));
        assertField("scaleY", () -> new ShaderStorageInfo(4, false, 1.0f, -0.5f));
    }

    private static void assertField(String field, Runnable construction) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construction::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }
}
