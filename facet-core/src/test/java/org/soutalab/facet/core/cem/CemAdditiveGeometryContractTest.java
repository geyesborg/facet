package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Custom geometry (issue #2767): boxes and sprites draw with the root sheet, added to the
 * vanilla part on an {@code attach=true} entry and in its place on an {@code attach=false}
 * one. A part whose effective sheet differs from the root is never drawn with the root
 * sheet and stays named in {@code unsupportedFeatures()}; the diagnostic and the draw
 * share the one {@code drawsCustomGeometry} ruling.
 */
class CemAdditiveGeometryContractTest {

    private static final String BOX =
            "\"boxes\": [ { \"coordinates\": [0, 0, 0, 2, 2, 2], \"textureOffset\": [0, 0] } ]";

    @Test
    void attachTrueGeometryOnTheRootSheetDrawsAndIsNotReported() {
        String jem = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "hat", "attach": true, %s,
                      "sprites": [ { "coordinates": [0, -2, 0, 4, 4, 1],
                                     "textureOffset": [8, 0] } ],
                      "submodels": [ { "id": "tip", %s } ] } ] }
                """.formatted(BOX, BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        CemModelEntry entry = program.models().get(0);
        assertTrue(program.drawsCustomGeometry(entry, entry.customPart()));
        assertTrue(program.drawsCustomGeometry(entry, entry.customPart().submodels().get(0)),
                "a submodel inheriting the root sheet draws with it");
        assertTrue(program.changesGeometry());
        assertEquals(List.of(), program.unsupportedFeatures(),
                "drawn geometry is not reported never-drawn");
    }

    @Test
    void attachTrueGeometryWithNoSheetAnywhereDrawsOnTheVanillaSheet() {
        String jem = """
                { "models": [ { "part": "head", "id": "hat", "attach": true, %s } ] }
                """.formatted(BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        assertTrue(program.changesGeometry(),
                "no root texture means the vanilla entity sheet is the root sheet");
        assertEquals(List.of(), program.unsupportedFeatures());
    }

    @Test
    void attachFalseGeometryReplacesTheVanillaPartAndIsNotReported() {
        String jem = """
                { "models": [ { "part": "head", "id": "hat", "attach": false, %s,
                      "submodels": [ { "id": "tip", %s } ] } ] }
                """.formatted(BOX, BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        CemModelEntry entry = program.models().get(0);
        assertTrue(program.replacesVanillaPart(entry));
        assertTrue(program.drawsCustomGeometry(entry, entry.customPart()));
        assertTrue(program.drawsCustomGeometry(entry, entry.customPart().submodels().get(0)));
        assertTrue(program.changesGeometry());
        assertEquals(List.of(), program.unsupportedFeatures());
    }

    @Test
    void attachFalseTreeNeedingAnotherSheetKeepsTheVanillaPartAndStaysNamed() {
        String jem = """
                { "models": [ { "part": "head", "id": "hat", %s,
                      "submodels": [ { "id": "tip", "texture": "tip_sheet", %s } ] } ] }
                """.formatted(BOX, BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        CemModelEntry entry = program.models().get(0);
        assertFalse(program.replacesVanillaPart(entry),
                "a tree that cannot be drawn whole does not take the vanilla part away");
        assertFalse(program.drawsCustomGeometry(entry, entry.customPart()),
                "and is not drawn on top of it either");
        assertFalse(program.changesGeometry());
        List<String> reasons = program.unsupportedFeatures();
        assertTrue(reasons.get(0).startsWith("custom geometry is never drawn")
                && reasons.get(0).contains("hat") && reasons.get(0).contains("tip"),
                reasons.toString());
    }

    @Test
    void animationOnlyEntryKeepsItsPartAndAnEmptyEntryHidesIt() {
        String jem = """
                { "models": [
                    { "part": "head", "id": "h", "animations": [ { "part.ry": "head_yaw" } ] },
                    { "part": "nose", "id": "n" } ] }
                """;
        CemProgram program = CemModelParser.parse("kind", jem);
        assertFalse(program.replacesVanillaPart(program.models().get(0)));
        assertTrue(program.replacesVanillaPart(program.models().get(1)));
        assertTrue(program.changesGeometry());
        assertEquals(List.of(), program.unsupportedFeatures());
    }

    @Test
    void onlyVariablesAnAnimationWritesAreAnimated() {
        String jem = """
                { "models": [ { "part": "head", "id": "h",
                    "animations": [ { "part.ry": "head_yaw" } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("kind", jem);
        int head = program.findPartIndexById("head");
        assertTrue(program.animates(head));
        assertTrue(program.animates(head, CemVariableType.RY));
        assertFalse(program.animates(head, CemVariableType.TY));
        assertFalse(program.animates(program.findPartIndexById("h")));
    }

    @Test
    void ownTexturePartIsNotDrawnWithTheRootSheetAndStaysNamed() {
        String jem = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "texture": "hat_sheet", %s,
                      "submodels": [ { "id": "tip", %s },
                                     { "id": "brim", "texture": "root_sheet", %s } ] } ] }
                """.formatted(BOX, BOX, BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        CemModelEntry entry = program.models().get(0);
        CemPart hat = entry.customPart();
        assertFalse(program.drawsCustomGeometry(entry, hat),
                "a part declaring its own texture is not drawn with the root sheet");
        assertFalse(program.drawsCustomGeometry(entry, hat.submodels().get(0)),
                "a submodel inheriting the part sheet is not drawn either");
        assertTrue(program.drawsCustomGeometry(entry, hat.submodels().get(1)),
                "a submodel declaring the root sheet itself draws with it");
        assertTrue(program.changesGeometry(), "the brim still draws");
        List<String> reasons = program.unsupportedFeatures();
        assertEquals(2, reasons.size(), reasons.toString());
        assertTrue(reasons.get(0).startsWith("custom geometry is never drawn"), reasons.get(0));
        assertTrue(reasons.get(0).contains("hat") && reasons.get(0).contains("tip")
                && !reasons.get(0).contains("brim"), reasons.get(0));
        assertTrue(reasons.get(1).startsWith("per-part texture is never bound"), reasons.get(1));
    }

    @Test
    void partDeclaringTheRootSheetByAnotherSpellingDraws() {
        String jem = """
                { "texture": "root_sheet",
                  "models": [ { "part": "head", "id": "hat", "attach": true,
                      "texture": "./root_sheet.png", %s } ] }
                """.formatted(BOX);
        CemProgram program = CemModelParser.parse("kind", jem);
        assertTrue(program.changesGeometry(),
                "the resolved sheet is compared, not the authored spelling");
        assertEquals(List.of(), program.unsupportedFeatures());
    }

    @Test
    void animationOnlyAndGeometryFreeProgramsHaveNoAdditiveGeometry() {
        String jem = """
                { "models": [ { "part": "head", "id": "h", "attach": true,
                      "animations": [ { "this.ry": "head_yaw" } ] } ] }
                """;
        CemProgram program = CemModelParser.parse("kind", jem);
        assertFalse(program.changesGeometry());
        assertEquals(List.of(), program.unsupportedFeatures());
    }
}
