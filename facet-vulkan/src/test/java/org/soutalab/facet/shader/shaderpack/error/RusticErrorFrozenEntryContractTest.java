package org.soutalab.facet.shader.shaderpack.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A {@code RusticError} is frozen into the include-failure table and
 * rendered later; a null field stored at construction died unnamed in
 * {@code toString} (the badLine caret repeat) exactly when the
 * diagnostic was shown.
 */
class RusticErrorFrozenEntryContractTest {

    @Test
    void nullFieldsAreRefusedByName() {
        assertEquals("severity", assertThrows(NullPointerException.class,
                () -> new RusticError(null, "m", "d", "f", 1, "x")).getMessage());
        assertEquals("message", assertThrows(NullPointerException.class,
                () -> new RusticError("error", null, "d", "f", 1, "x")).getMessage());
        assertEquals("detailMessage", assertThrows(NullPointerException.class,
                () -> new RusticError("error", "m", null, "f", 1, "x")).getMessage());
        assertEquals("file", assertThrows(NullPointerException.class,
                () -> new RusticError("error", "m", "d", null, 1, "x")).getMessage());
        assertEquals("badLine", assertThrows(NullPointerException.class,
                () -> new RusticError("error", "m", "d", "f", 1, null)).getMessage());
    }

    @Test
    void renderingAndGettersAreUnchanged() {
        RusticError error = new RusticError("error", "cycle", "detail",
                "/shaders/a.vsh", 3, "#include \"b\"");
        assertEquals("error", error.getSeverity());
        assertEquals("cycle", error.getMessage());
        assertEquals("detail", error.getDetailMessage());
        assertEquals("/shaders/a.vsh", error.getFile());
        assertEquals(3, error.getLineNumber());
        assertEquals("#include \"b\"", error.getBadLine());
        assertTrue(error.toString().startsWith("error: cycle\n --> /shaders/a.vsh:3\n"),
                error.toString());
        assertTrue(error.toString().contains("^^^^^^^^^^^^ detail"), error.toString());
    }

    @Test
    void emptyBadLineAndUnknownLineStayLegal() {
        // The budget errors pass an empty badLine; the cycle error
        // passes -1 when the include line is unknown.
        RusticError budget = new RusticError("error", "budget", "detail",
                "/shaders/a.vsh", 1, "");
        assertTrue(budget.toString().contains("  |  detail"), budget.toString());
        RusticError cycle = new RusticError("note", "cycle", "detail",
                "/shaders/a.vsh", -1, "");
        assertEquals(-1, cycle.getLineNumber());
    }
}
