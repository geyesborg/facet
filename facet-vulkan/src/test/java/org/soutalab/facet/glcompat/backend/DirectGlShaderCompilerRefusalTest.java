package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Refusals carry their kind on the CompiledProgram (#3117): the FFP path
 * reads COMPILE_TIMEOUT off the record to defer a variant whose compile
 * is still in flight, instead of parsing the failure string. Plain
 * refusals and successes carry no kind.
 */
class DirectGlShaderCompilerRefusalTest {

    @Test
    void timeoutRefusalsCarryTheirKind() {
        DirectGlShaderCompiler.CompiledProgram refused =
                DirectGlShaderCompiler.refuse(DirectGlRefusalCensus.Reason.COMPILE_TIMEOUT, "vertex stage: slow");
        assertFalse(refused.ok());
        assertEquals(DirectGlRefusalCensus.Reason.COMPILE_TIMEOUT, refused.refusalReason());
        assertEquals("vertex stage: slow", refused.failure());
    }

    @Test
    void plainRefusalsCarryNoKind() {
        DirectGlShaderCompiler.CompiledProgram refused = DirectGlShaderCompiler.CompiledProgram.refused("boom");
        assertFalse(refused.ok());
        assertNull(refused.refusalReason());
    }
}
