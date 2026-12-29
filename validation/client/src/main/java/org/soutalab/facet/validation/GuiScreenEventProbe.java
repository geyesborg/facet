package org.soutalab.facet.validation;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.soutalab.facet.harness.HarnessConfig;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.event.GuiContainerEvent;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * Probe matrix for the Forge screen-event family (#6340 slice 1): mods add
 * buttons in {@code InitGuiEvent.Post}, cancel or replace a screen opening
 * in {@code GuiOpenEvent}, cancel the draw or the input, and draw over the
 * screen, its background, or a container foreground. Facet replaces the
 * renderer around the vanilla seats those events fire from, and until now
 * only {@code DrawScreenEvent.Post} had a probe (the ja-font leg), so a
 * handler effect that does not survive would fail silently.
 *
 * <p>Opt-in only ({@code guiScreenEventProbe=true}, default off, registered
 * from {@code ValidationClient.init}). Every member logs one first-fire
 * census line, {@code FACET_GUI_SCREEN_EVENT member=... seq=N gui=...},
 * with {@code seq} in firing order, so a leg records which members fire and
 * in what order. Exactly one effect runs per leg, chosen by
 * {@code guiScreenEventMode}; the default is {@code observe} (census only).
 *
 * <p>Forge 1.12.2 has no {@code GuiContainerEvent.DrawBackground} (that
 * member arrived in later versions); the container member here is
 * {@code DrawForeground} only. {@code PotionShiftEvent} is part of the
 * family and is censused too, with a cancel effect.
 *
 * <p>Cancel/replace effects that could trap a leg (cancelling every screen
 * opening, every keystroke, or the whole draw) require
 * {@code guiScreenEventTarget} to name the target screen's simple class
 * name exactly; without a target they are named in a warning and treated as
 * {@code observe}, never applied to every screen. An unknown mode is
 * likewise named and treated as {@code observe}.
 */
final class GuiScreenEventProbe {

    /** The probe button's id, far from vanilla's small ids. */
    static final int PROBE_BUTTON_ID = 634001;

    private static final Set<String> MODES = new HashSet<>();
    static {
        MODES.add("observe");
        MODES.add("initButton");
        MODES.add("drawPost");
        MODES.add("backgroundDrawn");
        MODES.add("containerForeground");
        MODES.add("drawPreCancel");
        MODES.add("guiOpenCancel");
        MODES.add("guiOpenReplace");
        MODES.add("mouseCancel");
        MODES.add("keyboardCancel");
        MODES.add("actionCancel");
        MODES.add("potionShiftCancel");
    }

    private final String mode;
    private final String target;
    private final Set<String> censused = new HashSet<>();
    private int censusSeq;
    private boolean announced;

    GuiScreenEventProbe() {
        String configured = HarnessConfig.string("guiScreenEventMode", "observe");
        String trimmed = configured == null ? "" : configured.trim();
        if (!MODES.contains(trimmed)) {
            System.out.println("[Facet] FACET_GUI_SCREEN_EVENT unknown guiScreenEventMode='"
                    + configured + "', treating as observe");
            trimmed = "observe";
        }
        this.mode = trimmed;
        String configuredTarget = HarnessConfig.string("guiScreenEventTarget", "");
        this.target = configuredTarget == null ? "" : configuredTarget.trim();
        if (needsTarget(this.mode) && this.target.isEmpty()) {
            System.out.println("[Facet] FACET_GUI_SCREEN_EVENT mode=" + this.mode
                    + " needs guiScreenEventTarget naming the target screen class,"
                    + " treating as observe");
        }
    }

    /** Effects that must not apply to every screen, so a leg cannot trap itself. */
    private static boolean needsTarget(String mode) {
        return "drawPreCancel".equals(mode) || "guiOpenCancel".equals(mode)
                || "guiOpenReplace".equals(mode) || "mouseCancel".equals(mode)
                || "keyboardCancel".equals(mode);
    }

    private boolean effectArmed() {
        return !needsTarget(this.mode) || !this.target.isEmpty();
    }

    private boolean targetMatches(GuiScreen gui) {
        return gui != null && gui.getClass().getSimpleName().equals(this.target);
    }

    private void census(String member, GuiScreen gui) {
        if (!this.announced) {
            this.announced = true;
            System.out.println("[Facet] FACET_GUI_SCREEN_EVENT mode=" + this.mode
                    + " target=" + (this.target.isEmpty() ? "<none>" : this.target));
        }
        if (this.censused.add(member)) {
            System.out.println("[Facet] FACET_GUI_SCREEN_EVENT member=" + member
                    + " seq=" + (++this.censusSeq)
                    + " gui=" + (gui == null ? "null" : gui.getClass().getSimpleName()));
        }
    }

    private void drawMarker(String label, int x, int y) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.fontRenderer == null) {
            return;
        }
        mc.fontRenderer.drawString("FACET_GUI_SCREEN_PROBE " + label, x, y, 0xFF00FF);
    }

    @SubscribeEvent
    public void guiOpen(GuiOpenEvent event) {
        census("GuiOpen", event.getGui());
        if (!effectArmed() || !targetMatches(event.getGui())) {
            return;
        }
        if ("guiOpenCancel".equals(this.mode)) {
            event.setCanceled(true);
        } else if ("guiOpenReplace".equals(this.mode)
                && !(event.getGui() instanceof ProbeScreen)) {
            event.setGui(new ProbeScreen());
        }
    }

    @SubscribeEvent
    public void initGuiPre(GuiScreenEvent.InitGuiEvent.Pre event) {
        census("InitGui.Pre", event.getGui());
    }

    @SubscribeEvent
    public void initGuiPost(GuiScreenEvent.InitGuiEvent.Post event) {
        census("InitGui.Post", event.getGui());
        if (!"initButton".equals(this.mode)) {
            return;
        }
        List<GuiButton> buttons = event.getButtonList();
        if (buttons == null) {
            return;
        }
        for (GuiButton button : buttons) {
            if (button != null && button.id == PROBE_BUTTON_ID) {
                return;
            }
        }
        buttons.add(new GuiButton(PROBE_BUTTON_ID, 4, 4, 160, 20, "Facet probe button"));
    }

    @SubscribeEvent
    public void drawScreenPre(GuiScreenEvent.DrawScreenEvent.Pre event) {
        census("DrawScreen.Pre", event.getGui());
        if ("drawPreCancel".equals(this.mode) && effectArmed()
                && targetMatches(event.getGui())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void drawScreenPost(GuiScreenEvent.DrawScreenEvent.Post event) {
        census("DrawScreen.Post", event.getGui());
        if ("drawPost".equals(this.mode)) {
            drawMarker("DrawScreen.Post", 4, 4);
        }
    }

    @SubscribeEvent
    public void actionPerformedPre(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        census("ActionPerformed.Pre", event.getGui());
        if ("actionCancel".equals(this.mode) && event.getButton() != null
                && event.getButton().id == PROBE_BUTTON_ID) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void actionPerformedPost(GuiScreenEvent.ActionPerformedEvent.Post event) {
        census("ActionPerformed.Post", event.getGui());
    }

    @SubscribeEvent
    public void mouseInputPre(GuiScreenEvent.MouseInputEvent.Pre event) {
        census("MouseInput.Pre", event.getGui());
        if ("mouseCancel".equals(this.mode) && effectArmed()
                && targetMatches(event.getGui())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void mouseInputPost(GuiScreenEvent.MouseInputEvent.Post event) {
        census("MouseInput.Post", event.getGui());
    }

    @SubscribeEvent
    public void keyboardInputPre(GuiScreenEvent.KeyboardInputEvent.Pre event) {
        census("KeyboardInput.Pre", event.getGui());
        if ("keyboardCancel".equals(this.mode) && effectArmed()
                && targetMatches(event.getGui())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void keyboardInputPost(GuiScreenEvent.KeyboardInputEvent.Post event) {
        census("KeyboardInput.Post", event.getGui());
    }

    @SubscribeEvent
    public void backgroundDrawn(GuiScreenEvent.BackgroundDrawnEvent event) {
        census("BackgroundDrawn", event.getGui());
        if ("backgroundDrawn".equals(this.mode)) {
            drawMarker("BackgroundDrawn", 4, 16);
        }
    }

    @SubscribeEvent
    public void potionShift(GuiScreenEvent.PotionShiftEvent event) {
        census("PotionShift", event.getGui());
        if ("potionShiftCancel".equals(this.mode)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void containerDrawForeground(GuiContainerEvent.DrawForeground event) {
        census("GuiContainer.DrawForeground", event.getGuiContainer());
        if ("containerForeground".equals(this.mode)) {
            // The foreground layer is drawn translated to the container's
            // guiLeft/guiTop, so this marker sits inside the container.
            drawMarker("GuiContainer.DrawForeground", 4, 4);
        }
    }

    /** The replacement screen for the guiOpenReplace leg. */
    static final class ProbeScreen extends GuiScreen {
        @Override
        public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            this.drawDefaultBackground();
            if (this.fontRenderer != null) {
                this.fontRenderer.drawString("FACET_GUI_SCREEN_PROBE GuiOpen replace",
                        4, 4, 0xFF00FF);
            }
            super.drawScreen(mouseX, mouseY, partialTicks);
        }

        @Override
        public boolean doesGuiPauseGame() {
            return false;
        }
    }
}
