package org.soutalab.celtium.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionGroup;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionPage;
import org.soutalab.celtium.forge.ui.OptionEntry.ToggleOption;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Layout contracts for the sidebar video settings screen: the panel is centered and
 * capped, the pane sits right of a fixed-width sidebar, the panel's height follows the
 * active section's content (the dead-space rule), and the description field's timing
 * line follows the entry's flags.
 */
class CeltiumVideoSettingsScreenLayoutTest {

    private static OptionPage pageWithRows(int rows) {
        List<OptionEntry<?>> entries = new java.util.ArrayList<>();
        for (int i = 0; i < rows; i++) {
            AtomicBoolean backing = new AtomicBoolean();
            entries.add(new ToggleOption("test." + i, "test.tooltip", ConfigTarget.CELTIUM,
                    EnumSet.noneOf(OptionFlag.class), backing::get, backing::set));
        }
        return new OptionPage("test", "test.title", List.of(new OptionGroup("test.group", entries)));
    }

    @Test
    void panelIsCenteredAndCapped() {
        assertEquals(600, CeltiumVideoSettingsScreen.panelWidth(854));
        assertEquals(127, CeltiumVideoSettingsScreen.panelLeft(854));
        assertEquals(384, CeltiumVideoSettingsScreen.panelWidth(400));
        assertEquals(8, CeltiumVideoSettingsScreen.panelLeft(400));
    }

    @Test
    void paneSitsRightOfTheSidebar() {
        assertEquals(CeltiumVideoSettingsScreen.panelLeft(854) + 132,
                CeltiumVideoSettingsScreen.paneLeft(854));
        assertEquals(600 - 132, CeltiumVideoSettingsScreen.paneWidth(854));
    }

    @Test
    void contentHeightCountsGroupsHeadersAndRows() {
        // 4 top padding + 18 group header + 3 rows * 24 + 6 group gap.
        assertEquals(100, CeltiumVideoSettingsScreen.contentHeight(pageWithRows(3)));
        assertEquals(100 + 5 * 24, CeltiumVideoSettingsScreen.contentHeight(pageWithRows(8)));
    }

    @Test
    void panelHeightFollowsShortContentDownToTheSidebarFloor() {
        // A 3-row section on a tall screen: the panel is the sidebar's height
        // (8 sections * 24 + version block), not the full screen height.
        int height = CeltiumVideoSettingsScreen.panelHeight(480, 100, 8);
        assertEquals(CeltiumVideoSettingsScreen.sidebarHeight(8), height);
        assertTrue(height < 480 - 100, "short sections must not leave a full-height panel");
    }

    @Test
    void panelHeightCapsAtTheScreenForLongContent() {
        int height = CeltiumVideoSettingsScreen.panelHeight(480, 400, 8);
        assertEquals(480 - 16, height);
        assertTrue(CeltiumVideoSettingsScreen.panelHeight(240, 5000, 8) <= 240 - 16);
    }

    @Test
    void panelIsVerticallyCentered() {
        int panelH = CeltiumVideoSettingsScreen.panelHeight(480, 100, 8);
        int top = CeltiumVideoSettingsScreen.panelTop(480, panelH);
        assertEquals((480 - panelH) / 2, top);
    }

    @Test
    void packContentHeightGrowsWithThePackCount() {
        assertEquals(82, CeltiumVideoSettingsScreen.packContentHeight(0));
        assertEquals(82 + 5 * 24, CeltiumVideoSettingsScreen.packContentHeight(5));
    }

    private static String screenSource() throws IOException {
        String relative = "org/soutalab/celtium/forge/ui/CeltiumVideoSettingsScreen.java";
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("forge122").resolve(direct));
    }

    /**
     * The sidebar's text must be offered in the scissor-off part of the frame.
     * The immediate recorder's late scissor capture (BH-09) gives a group that
     * opened under a disabled scissor the live box as its clip when the group
     * closes while the test is enabled, so a sidebar drawn before the pane's
     * glScissor had every label clipped to the pane box and vanished while its
     * backgrounds - separate draws, closed before the enable - survived. The
     * seat is a call order in one method, so it is pinned on the source.
     */
    @Test
    void sidebarIsDrawnAfterThePaneScissorIsDisabled() throws IOException {
        String source = screenSource();
        int enable = source.indexOf("GL11.glEnable(GL11.GL_SCISSOR_TEST)");
        int disable = source.indexOf("GL11.glDisable(GL11.GL_SCISSOR_TEST)");
        int sidebar = source.indexOf("drawSidebar(left, top, panelH, mouseX, mouseY);");
        assertTrue(enable >= 0 && disable > enable,
                "the pane scissor bracket must exist in drawScreen");
        assertTrue(sidebar > disable,
                "drawSidebar must be called after the pane scissor is disabled, "
                        + "or the late scissor capture clips its labels to the pane box");
    }

    @Test
    void timingLineFollowsTheEntryFlags() {
        AtomicBoolean backing = new AtomicBoolean();
        ToggleOption restart = new ToggleOption("test.r", "test.tooltip", ConfigTarget.CELTIUM,
                EnumSet.of(OptionFlag.REQUIRES_RESTART), backing::get, backing::set);
        ToggleOption reload = new ToggleOption("test.l", "test.tooltip", ConfigTarget.CELTIUM,
                EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD), backing::get, backing::set);
        ToggleOption immediate = new ToggleOption("test.i", "test.tooltip", ConfigTarget.CELTIUM,
                EnumSet.noneOf(OptionFlag.class), backing::get, backing::set);

        assertEquals("celtium.options.timing.restart", CeltiumVideoSettingsScreen.timingKey(restart));
        assertEquals("celtium.options.timing.renderer_reload", CeltiumVideoSettingsScreen.timingKey(reload));
        assertEquals("celtium.options.timing.immediate", CeltiumVideoSettingsScreen.timingKey(immediate));
    }
}
