package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Rows in the shader pack screen (pack list, profile, options, sub-screen
 * links) never hover-highlighted: {@code addRow} was not passed the mouse
 * and filled every row with the plain or selected background, while the
 * sibling pack list in the video settings highlights the hovered row with
 * selected winning. Long option labels were also drawn untrimmed and could
 * run into the right-aligned value. The pure row seats (background choice,
 * hover bounds, label width) are executed directly below; the draw seat
 * itself is game-bound, so its wiring is a structural pin (its shape is
 * the contract, per AGENTS.md) and the live presentation is a fixture-leg
 * matter.
 */
class ShaderPackScreenRowHoverContractTest {

    private static final String SCREEN =
            "forge122/src/main/java/org/soutalab/facet/forge/ui/FacetShaderPackScreen.java";

    @Test
    void hoveredRowGetsTheHoverBackgroundAndSelectedStillWins() {
        int plain = FacetShaderPackScreen.rowBackground(false, false);
        int hovered = FacetShaderPackScreen.rowBackground(false, true);
        int selected = FacetShaderPackScreen.rowBackground(true, false);
        int selectedHovered = FacetShaderPackScreen.rowBackground(true, true);
        assertNotEquals(plain, hovered, "a hovered row is visibly different from a plain row");
        assertNotEquals(plain, selected, "a selected row is visibly different from a plain row");
        assertEquals(selected, selectedHovered, "selected wins over hover, as in the pack list");
    }

    @Test
    void hoverBoundsMatchTheDrawnRow() {
        // Row drawn at (100, 50) with width 444 and height 18 (ROW_HEIGHT - 2).
        assertTrue(FacetShaderPackScreen.rowHovered(100, 50, 100, 50, 444, 18));
        assertTrue(FacetShaderPackScreen.rowHovered(543, 67, 100, 50, 444, 18));
        assertFalse(FacetShaderPackScreen.rowHovered(544, 60, 100, 50, 444, 18),
                "the right edge is outside, matching the click bounds");
        assertFalse(FacetShaderPackScreen.rowHovered(200, 68, 100, 50, 444, 18),
                "the bottom edge is outside, matching the click bounds");
        assertFalse(FacetShaderPackScreen.rowHovered(99, 60, 100, 50, 444, 18));
        assertFalse(FacetShaderPackScreen.rowHovered(200, 49, 100, 50, 444, 18));
    }

    @Test
    void labelWidthLeavesRoomForPaddingAndTheValue() {
        assertEquals(444 - 16, FacetShaderPackScreen.labelMaxWidth(444, 0),
                "no value: the label may use the row minus its left/right padding");
        assertEquals(444 - 16 - 30 - 8, FacetShaderPackScreen.labelMaxWidth(444, 30),
                "with a value: the label stops before the value and its gap");
        assertEquals(0, FacetShaderPackScreen.labelMaxWidth(20, 30),
                "a row too narrow for the value leaves no label width, never a negative trim");
    }

    @Test
    void theDrawSeatPassesTheMouseAndTrimsTheLabel() throws Exception {
        String screen = Files.readString(findRepoFile(SCREEN)).replace("\r\n", "\n");
        assertTrue(screen.contains("rowBackground(selected, rowHovered(mouseX, mouseY"),
                "addRow fills the row from the selected/hover seat, fed the real mouse");
        assertTrue(screen.contains("trimStringToWidth(label, labelMaxWidth(w,"),
                "the label is trimmed to the space left of the value before drawing");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
