package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The animation variable seat already accepts any case ({@code this.TX}),
 * so the reserved {@code this}/{@code part} roots spelled {@code THIS.tx}
 * or {@code Part.tx} mean those roots, not an unresolvable target that
 * rejects the whole model. Vanilla part names and custom part ids keep
 * their exact case.
 */
class CemThisPartUppercaseContractTest {

    private static final float EPS = 1e-5f;

    @Test
    void uppercaseAndMixedCaseRootsResolve() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "Hat",
                      "animations": [
                        { "THIS.tx": "1" },
                        { "Part.ty": "2" },
                        { "this.tz": "THIS.tx + PART.ty" },
                        { "Hat.rx": "3" }
                      ]
                    }
                  ]
                }
                """;
        CemProgram program = CemModelParser.parse("test", jem);
        CemPart part = program.models().get(0).customPart();
        CemState state = program.createState();
        program.updateAll(state, CemRenderContext.defaults());
        assertEquals(1.0f, state.get(part.index(), CemVariableType.TX), EPS);
        assertEquals(3.0f, state.get(part.index(), CemVariableType.TZ), EPS);
        assertEquals(3.0f, state.get(part.index(), CemVariableType.RX), EPS);
    }

    @Test
    void garbageAndWrongCaseIdsStillReject() {
        String garbage = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "THISS.tx": "1" } ] } ] }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("bad", garbage));

        String wrongCaseId = """
                { "models": [ { "part": "head", "id": "Hat",
                    "animations": [ { "hat.rx": "1" } ] } ] }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("bad2", wrongCaseId));
    }
}
