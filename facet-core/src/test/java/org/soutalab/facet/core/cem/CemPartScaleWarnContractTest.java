package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CEM part scale record-and-warn half (#2745, maintainer split ruling): an
 * animation writing {@code sx}/{@code sy}/{@code sz} on a vanilla part, or a
 * non-unit static scale, is named once in {@code unsupportedFeatures()}
 * instead of being evaluated and silently dropped. The render seat stays
 * deferred; duplicate writes name the part once.
 */
class CemPartScaleWarnContractTest {

    @Test
    void vanillaPartScaleAnimationNamedOnce() {
        String jem = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "head.sx": "1.5" }, { "head.sx": "2" }, { "head.sy": "0.5" } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("wolf", jem);
        assertEquals(List.of("scale is never applied (head.sx, head.sy)"),
                program.unsupportedFeatures());
    }

    @Test
    void staticScaleNamedOnce() {
        String jem = """
                { "models": [ { "part": "head", "id": "h", "scale": 2,
                    "submodels": [ { "id": "h", "scale": 3 } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("wolf", jem);
        assertEquals(List.of("scale is never applied (h)"),
                program.unsupportedFeatures());
    }

    @Test
    void unitScaleAndNoScaleAnimationStaySilent() {
        CemProgram program = CemModelParser.parse("wolf",
                "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\", \"scale\": 1,"
                        + " \"animations\": [ { \"head.rx\": \"0.1\" } ] } ] }");
        assertEquals(List.of(), program.unsupportedFeatures());
    }
}
