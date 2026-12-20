package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Root CEM {@code shadowSize} (round 23 F51 record-half): the key was parsed nowhere
 * and absent from {@code unsupportedFeatures()}, so a pack's declared shadow size was
 * silently ignored. It is now recorded on the program and named unsupported until a
 * shadow consumer seat applies it; the numbered-variant half stays queued.
 */
class CemShadowSizeContractTest {

    @Test
    void declaredShadowSizeIsRecordedAndNamedUnsupported() {
        String jem = """
                { "shadowSize": 2.5,
                  "models": [ { "part": "head", "id": "h" } ] }
                """;
        CemProgram program = CemModelParser.parse("wolf", jem);
        assertEquals(2.5f, program.shadowSize());
        assertEquals(List.of("shadowSize is never applied (2.5)"),
                program.unsupportedFeatures());
    }

    @Test
    void absentOrUnitShadowSizeIsNotReported() {
        CemProgram absent = CemModelParser.parse("wolf",
                "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }");
        assertEquals(1.0f, absent.shadowSize());
        assertEquals(List.of(), absent.unsupportedFeatures());

        CemProgram unit = CemModelParser.parse("wolf",
                "{ \"shadowSize\": 1, \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }");
        assertEquals(1.0f, unit.shadowSize());
        assertEquals(List.of(), unit.unsupportedFeatures());
    }

    @Test
    void zeroShadowSizeIsRecordedAndNamedUnsupported() {
        CemProgram program = CemModelParser.parse("wolf",
                "{ \"shadowSize\": 0, \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }");
        assertEquals(0.0f, program.shadowSize());
        assertTrue(program.unsupportedFeatures().stream()
                .anyMatch(s -> s.contains("shadowSize")));
    }

    @Test
    void shadowSizeWithoutModelsIsStillRecorded() {
        CemProgram program = CemModelParser.parse("wolf", "{ \"shadowSize\": 0.5 }");
        assertEquals(0.5f, program.shadowSize());
        assertEquals(List.of("shadowSize is never applied (0.5)"),
                program.unsupportedFeatures());
    }

    @Test
    void garbledShadowSizeRefusesTheModelNamingTheField() {
        CemParseException e = assertThrows(CemParseException.class, () ->
                CemModelParser.parse("wolf",
                        "{ \"shadowSize\": \"big\", \"models\": [] }"));
        assertTrue(e.getMessage().contains("shadowSize"), e.getMessage());
    }
}
