package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Root/per-part CEM {@code texture} sheets (round 23 F28): the root sheet resolves per
 * {@code cem_part.txt} path forms and is the sheet the renderer binds; a part sheet is
 * inherited root -> part -> submodel, and a part sheet differing from the root is
 * reported unsupported instead of silently dropped.
 */
class CemTextureContractTest {

    @Test
    void rootTexturePathFormsResolvePerCemPartDoc() {
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath("zombie"));
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath("zombie.png"));
        assertEquals("assets/minecraft/optifine/cem/skins/zombie.png",
                CemProgram.resolveTexturePath("./skins/zombie"));
        assertEquals("assets/minecraft/optifine/skins/zombie.png",
                CemProgram.resolveTexturePath("~/skins/zombie"));
        assertEquals("assets/minecraft/textures/entity/zombie/zombie.png",
                CemProgram.resolveTexturePath("textures/entity/zombie/zombie.png"));
        assertEquals("assets/mymod/textures/zombie.png",
                CemProgram.resolveTexturePath("mymod:textures/zombie"));
        assertNull(CemProgram.resolveTexturePath(null));
        assertNull(CemProgram.resolveTexturePath("  "));
        assertNull(CemProgram.resolveTexturePath("../escape"));
        assertNull(CemProgram.resolveTexturePath("textures/../../escape"));
    }

    @Test
    void rootSheetIsExposedResolvedAndNotReportedUnsupported() {
        String jem = """
                { "texture": "creeper_custom",
                  "models": [ { "part": "head", "id": "h" }, { "part": "body", "id": "b" } ] }
                """;
        CemProgram program = CemModelParser.parse("creeper", jem);
        assertEquals("assets/minecraft/optifine/cem/creeper_custom.png",
                program.resolvedTexturePath());
        assertEquals(List.of(), program.unsupportedFeatures(),
                "parts inheriting the root sheet are served by the root bind");
        assertEquals("creeper_custom", program.models().get(0).customPart().texture());
    }

    @Test
    void perPartTextureInheritsAndOverridesDownSubmodels() {
        String jem = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "h", "texture": "head_sheet",
                      "submodels": [ { "id": "hat" },
                                     { "id": "tip", "texture": "tip_sheet" } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("kind", jem);
        CemPart head = program.models().get(0).customPart();
        assertEquals("head_sheet", head.texture());
        assertEquals("head_sheet", head.submodels().get(0).texture(),
                "a submodel without its own texture inherits the part sheet");
        assertEquals("tip_sheet", head.submodels().get(1).texture());
    }

    @Test
    void perPartSheetDifferingFromRootIsReportedNeverBound() {
        String jem = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "h", "texture": "head_sheet" },
                              { "part": "body", "id": "b" } ] }
                """;
        List<String> reasons = CemModelParser.parse("kind", jem).unsupportedFeatures();
        assertEquals(1, reasons.size());
        assertTrue(reasons.get(0).startsWith("per-part texture is never bound"), reasons.get(0));
        assertTrue(reasons.get(0).contains("h"), reasons.get(0));
        assertTrue(reasons.get(0).endsWith("(h)"), reasons.get(0));

        String noRoot = """
                { "models": [ { "part": "head", "id": "h", "texture": "head_sheet" } ] }
                """;
        List<String> noRootReasons = CemModelParser.parse("kind", noRoot).unsupportedFeatures();
        assertEquals(1, noRootReasons.size());
        assertTrue(noRootReasons.get(0).startsWith("per-part texture is never bound"),
                noRootReasons.get(0));

        String sameAsRoot = """
                { "texture": "./root_sheet.png",
                  "models": [ { "part": "head", "id": "h", "texture": "root_sheet" } ] }
                """;
        assertEquals(List.of(), CemModelParser.parse("kind", sameAsRoot).unsupportedFeatures(),
                "a part sheet resolving to the root sheet is served by the root bind");
    }
}
