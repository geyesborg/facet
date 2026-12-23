package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for Unicode case-fold CEM spellings: the reserved
 * {@code this}/{@code part} roots, the {@code assets/} segment and the
 * {@code .jpm} extension are fixed ASCII spellings recognised in any
 * ASCII case, but {@code equalsIgnoreCase}/{@code regionMatches(ignoreCase)}
 * also fold Unicode case, so a long-s {@code thiſ.tx} root resolved as
 * {@code this} and an {@code aſsets/<ns>/} tree resolved as the assets
 * root instead of rejecting/falling back like other mistyped spellings.
 * Matching is ASCII-only; {@code part}/{@code .jpm} have no Unicode fold
 * and move for parity.
 */
class CemUnicodeCaseFoldContractTest {

    @Test
    void unicodeFoldThisRootRejectsTheModel() {
        String jem = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "thiſ.tx": "1" } ] } ] }
                """;
        assertThrows(CemParseException.class, () -> CemModelParser.parse("bad", jem));
    }

    @Test
    void unicodeFoldAssetsSegmentFallsBack() {
        assertEquals("assets/minecraft/optifine/hat.jpm",
                CemModelParser.resolveJpmPath(
                        "aſsets/custom/optifine/cem/cow.jem", "~/hat"));
    }

    @Test
    void asciiSpellingsInAnyCaseStillResolve() {
        String jem = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "THIS.tx": "1" }, { "Part.ty": "2" } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("test", jem);
        CemPart part = program.models().get(0).customPart();
        CemState state = program.createState();
        program.updateAll(state, CemRenderContext.defaults());
        assertEquals(1.0f, state.get(part.index(), CemVariableType.TX), 1e-5f);

        assertEquals("ASSETS/custom/optifine/hat.jpm",
                CemModelParser.resolveJpmPath(
                        "ASSETS/custom/optifine/cem/cow.jem", "~/hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.JPM",
                CemModelParser.resolveJpmPath(
                        "assets/minecraft/optifine/cem/cow.jem", "./hat.JPM"));
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(
                        "assets/minecraft/optifine/cem/cow.jem", "./hat"));
    }
}
