package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code scale.<program>} parser only ever stores finite values between
 * 0.0 and 1.0; the record itself refuses the rest, naming the field, so
 * direct construction cannot freeze a viewport the parser would have
 * dropped. The 0.0 and 1.0 edges stay accepted.
 */
class ViewportDataConstructorContractTest {
    @Test
    void parserShapesStayAccepted() {
        assertEquals(new ViewportData(1.0f, 0.0f, 0.0f), ViewportData.defaultValue());
        assertEquals(0.0f, new ViewportData(0.0f, 0.0f, 1.0f).scale());
        assertEquals(0.25f, new ViewportData(0.5f, 0.25f, 0.125f).viewportX());
    }

    @Test
    void nonFiniteValuesRefuseNamingTheField() {
        assertField("scale", () -> new ViewportData(Float.NaN, 0.0f, 0.0f));
        assertField("viewportX", () -> new ViewportData(0.5f, Float.POSITIVE_INFINITY, 0.0f));
        assertField("viewportY", () -> new ViewportData(0.5f, 0.0f, Float.NEGATIVE_INFINITY));
    }

    @Test
    void outOfRangeValuesRefuseNamingTheField() {
        assertField("scale", () -> new ViewportData(-0.1f, 0.0f, 0.0f));
        assertField("scale", () -> new ViewportData(1.1f, 0.0f, 0.0f));
        assertField("viewportX", () -> new ViewportData(0.5f, -0.1f, 0.0f));
        assertField("viewportY", () -> new ViewportData(0.5f, 0.0f, 1.1f));
    }

    private static void assertField(String field, Runnable construction) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construction::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }
}
