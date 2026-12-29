package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The {@code GuiScreenEvent}/{@code GuiOpenEvent} probe matrix (#6340),
 * pinned at the source seam the offline suite can check.
 * <p>
 * The probe lives in the validation client, which the offline suite does not
 * compile against Forge, so its handler signatures and mode spellings are
 * pinned here as literals: a rename or a dropped member fails in CI instead
 * of silently shrinking the matrix a live leg thinks it ran. The probe's
 * behaviour in a running game is covered by the fixture legs that opt into
 * it ({@code guiScreenEventProbe} plus one {@code guiScreenEventMode} per
 * leg); this test proves the matrix exists, defaults to observe, and keeps
 * its cancel/replace effects target-gated, not that any effect survives
 * Facet's renderer.
 */
class GuiScreenEventProbeMatrixPinTest {

    private static final String PROBE =
            "validation/client/src/main/java/org/soutalab/facet/validation/GuiScreenEventProbe.java";
    private static final String CLIENT =
            "validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java";

    private static String read(String relative) throws Exception {
        Path direct = Paths.get(relative);
        Path fromModule = Paths.get("../" + relative);
        return Files.readString(Files.exists(direct) ? direct : fromModule);
    }

    @Test
    void everyFamilyMemberHasAHandlerAndACensusName() throws Exception {
        String probe = read(PROBE);
        String[][] members = {
            {"GuiOpenEvent", "GuiOpen"},
            {"GuiScreenEvent.InitGuiEvent.Pre", "InitGui.Pre"},
            {"GuiScreenEvent.InitGuiEvent.Post", "InitGui.Post"},
            {"GuiScreenEvent.DrawScreenEvent.Pre", "DrawScreen.Pre"},
            {"GuiScreenEvent.DrawScreenEvent.Post", "DrawScreen.Post"},
            {"GuiScreenEvent.ActionPerformedEvent.Pre", "ActionPerformed.Pre"},
            {"GuiScreenEvent.ActionPerformedEvent.Post", "ActionPerformed.Post"},
            {"GuiScreenEvent.MouseInputEvent.Pre", "MouseInput.Pre"},
            {"GuiScreenEvent.MouseInputEvent.Post", "MouseInput.Post"},
            {"GuiScreenEvent.KeyboardInputEvent.Pre", "KeyboardInput.Pre"},
            {"GuiScreenEvent.KeyboardInputEvent.Post", "KeyboardInput.Post"},
            {"GuiScreenEvent.BackgroundDrawnEvent", "BackgroundDrawn"},
            {"GuiScreenEvent.PotionShiftEvent", "PotionShift"},
            {"GuiContainerEvent.DrawForeground", "GuiContainer.DrawForeground"},
        };
        for (String[] member : members) {
            assertTrue(probe.contains("(" + member[0] + " event)"),
                    "a handler takes " + member[0]);
            assertTrue(probe.contains("census(\"" + member[1] + "\""),
                    member[1] + " logs a first-fire census line under its own name");
        }
        assertTrue(probe.contains("FACET_GUI_SCREEN_EVENT member="),
                "census lines share the greppable prefix");
        assertTrue(probe.contains("\" seq=\" + (++this.censusSeq)"),
                "census lines carry firing order, not just presence");
        assertFalse(probe.contains("(GuiContainerEvent.DrawBackground"),
                "Forge 1.12.2 has no GuiContainerEvent.DrawBackground to probe");
    }

    @Test
    void eachEffectModeUsesTheForgeShape() throws Exception {
        String probe = read(PROBE);
        assertTrue(probe.contains("new GuiButton(PROBE_BUTTON_ID, 4, 4, 160, 20,"),
                "initButton mode adds the probe button in InitGui.Post");
        assertTrue(probe.contains("button.id == PROBE_BUTTON_ID"),
                "the probe button is not duplicated on re-init");
        assertTrue(probe.contains("event.setGui(new ProbeScreen())"),
                "guiOpenReplace mode replaces the opening screen via setGui");
        assertTrue(probe.contains("event.getButton().id == PROBE_BUTTON_ID"),
                "actionCancel cancels only the probe button's action");
        for (String mode : new String[] {"observe", "initButton", "drawPost",
                "backgroundDrawn", "containerForeground", "drawPreCancel",
                "guiOpenCancel", "guiOpenReplace", "mouseCancel",
                "keyboardCancel", "actionCancel", "potionShiftCancel"}) {
            assertTrue(probe.contains("MODES.add(\"" + mode + "\")"),
                    mode + " is a recognised mode");
        }
    }

    @Test
    void defaultsAreObserveAndCancelEffectsAreTargetGated() throws Exception {
        String probe = read(PROBE);
        assertTrue(probe.contains(
                        "HarnessConfig.string(\"guiScreenEventMode\", \"observe\")"),
                "the default mode observes and changes nothing");
        assertTrue(probe.contains("treating as observe"),
                "an unknown or untargeted mode is named and falls back to observe");
        assertTrue(probe.contains("getSimpleName().equals(this.target)"),
                "cancel/replace effects match the named target screen exactly");
        String client = read(CLIENT);
        assertTrue(client.contains("HarnessConfig.bool(\"guiScreenEventProbe\", false)"),
                "the probe is opt-in and off by default");
        assertTrue(client.contains("register(new GuiScreenEventProbe())"),
                "the probe registers on the Forge event bus when opted in");
    }
}
