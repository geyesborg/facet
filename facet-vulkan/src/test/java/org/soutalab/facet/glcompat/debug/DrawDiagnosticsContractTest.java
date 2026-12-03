package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class DrawDiagnosticsContractTest {
    @Test
    void defaultsToDisabledAndHonorsBothLegacyProperties() {
        assertFalse(DrawDiagnostics.resolveEnabled(null, false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(null, true, false));
        assertTrue(DrawDiagnostics.resolveEnabled(null, false, true));
        assertTrue(DrawDiagnostics.resolveEnabled("true", false, false));
        assertFalse(DrawDiagnostics.resolveEnabled("false", true, true));
    }

    @Test
    void limitsEachCategoryAndSkipsClosedGatesWithoutConsumingBudget() {
        boolean enabledBefore = DrawDiagnostics.isEnabled();
        DrawDiagnostics.Category category = DrawDiagnostics.Category.FFP;
        try {
            DrawDiagnostics.setWorldLoadedSupplier(() -> {
                throw new AssertionError("Disabled diagnostics evaluated the world gate");
            });
            DrawDiagnostics.setEnabled(false);
            assertEquals(0, category.reserveLine());

            DrawDiagnostics.setEnabled(true);
            DrawDiagnostics.setWorldLoadedSupplier(() -> false);
            assertEquals(0, category.reserveLine());

            DrawDiagnostics.setWorldLoadedSupplier(() -> true);
            for (int line = 1; line <= 512; line++) {
                assertEquals(line, category.reserveLine());
            }
            assertEquals(0, category.reserveLine());
            assertEquals(0, category.reserveLine());
        } finally {
            category.resetForTest();
            DrawDiagnostics.setWorldLoadedSupplier(() -> true);
            DrawDiagnostics.setEnabled(enabledBefore);
        }
    }
}
