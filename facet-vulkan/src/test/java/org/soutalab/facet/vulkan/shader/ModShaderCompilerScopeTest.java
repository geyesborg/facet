package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The scoped max-wait override behind the FFP compile budget (#3117):
 * a scope bounds compiles on its thread, closing restores whatever
 * override (if any) was in force before, and scopes nest.
 */
class ModShaderCompilerScopeTest {

    @Test
    void scopeSetsAndRestoresTheOverride() throws Exception {
        assertEquals(0L, ModShaderCompiler.currentMaxWaitOverrideMs(), "no override outside a scope");
        try (AutoCloseable scope = ModShaderCompiler.withMaxWaitMs(8L)) {
            assertEquals(8L, ModShaderCompiler.currentMaxWaitOverrideMs());
            try (AutoCloseable inner = ModShaderCompiler.withMaxWaitMs(3L)) {
                assertEquals(3L, ModShaderCompiler.currentMaxWaitOverrideMs(), "the inner scope wins");
            }
            assertEquals(8L, ModShaderCompiler.currentMaxWaitOverrideMs(), "closing the inner scope restores the outer");
        }
        assertEquals(0L, ModShaderCompiler.currentMaxWaitOverrideMs(), "closing the outer scope clears the override");
    }

    @Test
    void nonPositiveBudgetsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ModShaderCompiler.withMaxWaitMs(0L));
        assertThrows(IllegalArgumentException.class, () -> ModShaderCompiler.withMaxWaitMs(-1L));
        assertEquals(0L, ModShaderCompiler.currentMaxWaitOverrideMs(), "a rejected scope installs nothing");
    }
}
