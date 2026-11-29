package org.soutalab.celtium.forge.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;
import org.soutalab.celtium.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.celtium.forge.ui.OptionEntry.CycleOption;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionGroup;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionPage;
import org.soutalab.celtium.forge.ui.OptionEntry.SliderOption;
import org.soutalab.celtium.forge.ui.OptionEntry.ToggleOption;
import org.soutalab.celtium.forge.terrain.CeltiumTerrainDriver;
import org.soutalab.celtium.vulkan.pack.ShaderPackRuntime;
import org.taumc.celeritas.CeleritasVintage;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Facet's video settings screen: a section sidebar on the left (with the Facet version
 * and backend at its foot), the active section's rows in the pane on the right, a fixed
 * description field at the pane's foot that says what the hovered setting changes and
 * when the change takes effect, and the Undo / Apply / Done footer. The panel's height
 * follows the active section's content, so a short section does not leave a tall,
 * mostly-empty window behind.
 */
public class CeltiumVideoSettingsScreen extends GuiScreen {

    private static final int PANEL_MAX_WIDTH = 600;
    private static final int PANEL_MARGIN = 8;
    private static final int SIDEBAR_WIDTH = 132;
    private static final int SIDEBAR_ITEM_HEIGHT = 24;
    private static final int SIDEBAR_TOP_PADDING = 6;
    /** The sidebar foot's reserved band: the version line and the backend line. */
    private static final int SIDEBAR_FOOTER_HEIGHT = 26;
    private static final int GROUP_HEADER_HEIGHT = 18;
    private static final int ROW_HEIGHT = 22;
    private static final int ROW_GAP = 2;
    private static final int GROUP_GAP = 6;
    private static final int DESCRIPTION_HEIGHT = 42;
    private static final int FOOTER_HEIGHT = 28;
    private static final int CONTROL_WIDTH = 168;
    private static final int SCROLLBAR_WIDTH = 6;

    // Palette
    private static final int BG_PANEL = 0xCC10141C;
    private static final int BG_SIDEBAR = 0xB00B0F16;
    private static final int BG_ROW = 0xB0181F2B;
    private static final int BG_ROW_HOVER = 0xD0243044;
    private static final int BG_ROW_CHANGED = 0xC01C2C3B;
    private static final int BG_ITEM = 0x00141822;
    private static final int BG_ITEM_ACTIVE = 0xE02A3C58;
    private static final int BG_ITEM_HOVER = 0xD0223048;
    private static final int ACCENT = 0xFF4FA8FF;
    private static final int BORDER = 0xFF334257;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFFB0BCCF;
    private static final int TEXT_CHANGED = 0xFF7CC4FF;
    private static final int TEXT_DISABLED = 0xFF6B7482;

    private final GuiScreen prevScreen;
    private final CeltiumConfig celtiumOpts;
    private final MinecraftOptionsStorage vanillaOpts;
    private final List<OptionPage> pages;

    private int activePageIndex;
    private int scrollOffset;
    private int maxScroll;

    private SliderOption draggingSlider;
    private int draggingSliderLeft;
    private int draggingSliderWidth;

    private final List<RowLayout> visibleRows = new ArrayList<>();
    private final List<PackRow> packRows = new ArrayList<>();

    private record RowLayout(OptionEntry<?> entry, int x, int y, int w, int h, int controlX, int controlW) {
        boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record PackRow(int x, int y, int w, int h, Runnable action) {
        boolean contains(int mx, int my) {
            return action != null && mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    public CeltiumVideoSettingsScreen(GuiScreen prevScreen) {
        this.prevScreen = prevScreen;
        this.celtiumOpts = CeleritasVintage.options();
        this.vanillaOpts = new MinecraftOptionsStorage();
        this.pages = CeltiumVideoSettingsPages.createPages(this.celtiumOpts, this.vanillaOpts);
    }

    // ---- geometry (static, so the layout contract can be tested without a screen) ----------------

    static int panelWidth(int screenWidth) {
        return Math.min(PANEL_MAX_WIDTH, Math.max(240, screenWidth - PANEL_MARGIN * 2));
    }

    static int panelLeft(int screenWidth) {
        return (screenWidth - panelWidth(screenWidth)) / 2;
    }

    static int paneLeft(int screenWidth) {
        return panelLeft(screenWidth) + SIDEBAR_WIDTH;
    }

    static int paneWidth(int screenWidth) {
        return panelWidth(screenWidth) - SIDEBAR_WIDTH;
    }

    /** Height of one section's scrollable content: groups, headers and rows. */
    static int contentHeight(OptionPage page) {
        int y = 4;
        for (OptionGroup group : page.getGroups()) {
            y += GROUP_HEADER_HEIGHT;
            y += group.getOptions().size() * (ROW_HEIGHT + ROW_GAP);
            y += GROUP_GAP;
        }
        return y;
    }

    /**
     * Height of the shader pack section's content for a given number of packs on disk:
     * the status block, one row per pack plus the Off row, and the editor button row.
     */
    static int packContentHeight(int packCount) {
        return packContentHeight(packCount, 1);
    }

    /**
     * As above, with the pack status text wrapped to the given number of lines:
     * the status block grows by one text line per extra wrapped line, so the
     * scrollable height the layout reserves always matches what is drawn.
     */
    static int packContentHeight(int packCount, int statusLines) {
        int y = 4 + 26 + Math.max(0, statusLines - 1) * 10;
        y += (packCount + 1) * (ROW_HEIGHT + ROW_GAP);
        y += ROW_HEIGHT + ROW_GAP + 4;
        return y;
    }

    /**
     * The width long text is wrapped to inside a container of the given width:
     * the container's width minus padding, the one wrapping rule every text
     * block on this screen shares (row descriptions, page hints, pack status).
     */
    static int textWrapWidth(int containerWidth) {
        return containerWidth - 12;
    }

    /**
     * Whether a row of the given height at y lies fully inside the scroll
     * viewport. Rows are only drawn whole: a row straddling an edge would be
     * sliced mid-glyph by the pane scissor, so it waits until it fits.
     */
    static boolean rowFullyVisible(int y, int height, int top, int bottom) {
        return y >= top && y + height <= bottom;
    }

    /** Top of one sidebar item: the list starts below the top padding, one item per section. */
    static int sidebarItemTop(int top, int index) {
        return top + SIDEBAR_TOP_PADDING + index * SIDEBAR_ITEM_HEIGHT;
    }

    /**
     * Top of the sidebar foot's reserved band. The band sits at the sidebar's
     * own bottom (the panel's footer row is below it) and holds the version
     * line and the backend line; nothing else is drawn into it.
     */
    static int sidebarFooterTop(int top, int panelH) {
        return top + panelH - FOOTER_HEIGHT - SIDEBAR_FOOTER_HEIGHT;
    }

    /** Bottom of the sidebar's item list: the list ends where the foot band begins. */
    static int sidebarListBottom(int top, int panelH) {
        return sidebarFooterTop(top, panelH);
    }

    /**
     * Whether a sidebar item's rect lies fully inside the list region. An item
     * that would reach into the foot band is not presented at all - the same
     * rule the pane applies to its rows - so a short panel never lets the list
     * draw over the version and backend lines.
     */
    static boolean sidebarItemFullyVisible(int top, int panelH, int index) {
        return sidebarItemTop(top, index) + SIDEBAR_ITEM_HEIGHT <= sidebarListBottom(top, panelH);
    }

    /**
     * The sidebar item at y, or -1: only a fully visible item can be hovered
     * or clicked, so the drawn highlight and the click target are the same
     * rects. A point in the foot band selects nothing.
     */
    static int sidebarItemAt(int top, int panelH, int y, int pageCount) {
        if (y < sidebarItemTop(top, 0) || y >= sidebarListBottom(top, panelH)) {
            return -1;
        }
        int index = (y - sidebarItemTop(top, 0)) / SIDEBAR_ITEM_HEIGHT;
        return index < pageCount && sidebarItemFullyVisible(top, panelH, index) ? index : -1;
    }

    /**
     * The sidebar's own minimum: the item list plus its reserved foot band,
     * inside the panel's footer row. The band is part of the height, so at
     * this panel height the last item's rect ends exactly where the band
     * begins and the two never overlap.
     */
    static int sidebarHeight(int pageCount) {
        return SIDEBAR_TOP_PADDING + pageCount * SIDEBAR_ITEM_HEIGHT
                + SIDEBAR_FOOTER_HEIGHT + FOOTER_HEIGHT;
    }

    /**
     * The panel height for a section: its content viewport (capped by the screen) plus
     * the fixed description field and the footer, and never shorter than the sidebar.
     */
    static int panelHeight(int screenHeight, int contentHeight, int pageCount) {
        int maxViewport = Math.max(60, screenHeight - PANEL_MARGIN * 2 - DESCRIPTION_HEIGHT - FOOTER_HEIGHT);
        int viewport = Math.min(contentHeight, maxViewport);
        int height = viewport + DESCRIPTION_HEIGHT + FOOTER_HEIGHT;
        height = Math.max(height, sidebarHeight(pageCount));
        return Math.min(height, Math.max(120, screenHeight - PANEL_MARGIN * 2));
    }

    static int panelTop(int screenHeight, int panelHeight) {
        return Math.max(PANEL_MARGIN, (screenHeight - panelHeight) / 2);
    }

    // ---- lifecycle --------------------------------------------------------------------------------

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        clampScroll();
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        this.draggingSlider = null;
    }

    public List<OptionPage> getPages() {
        return this.pages;
    }

    public int getActivePageIndex() {
        return this.activePageIndex;
    }

    public void selectPage(int index) {
        if (index >= 0 && index < this.pages.size() && index != this.activePageIndex) {
            this.activePageIndex = index;
            this.scrollOffset = 0;
            this.draggingSlider = null;
            clampScroll();
        }
    }

    public boolean hasPendingChanges() {
        for (OptionPage page : this.pages) {
            for (OptionGroup group : page.getGroups()) {
                for (OptionEntry<?> entry : group.getOptions()) {
                    if (entry.hasChanged()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public void undoChanges() {
        for (OptionPage page : this.pages) {
            for (OptionGroup group : page.getGroups()) {
                for (OptionEntry<?> entry : group.getOptions()) {
                    entry.reset();
                }
            }
        }
    }

    public void applyChanges() {
        Set<OptionFlag> flags = EnumSet.noneOf(OptionFlag.class);
        boolean dirtyVanilla = false;
        boolean dirtyCeltium = false;

        for (OptionPage page : this.pages) {
            for (OptionGroup group : page.getGroups()) {
                for (OptionEntry<?> entry : group.getOptions()) {
                    if (entry.hasChanged()) {
                        flags.addAll(entry.getFlags());
                        if (entry.getTarget() == ConfigTarget.VANILLA) {
                            dirtyVanilla = true;
                        } else {
                            dirtyCeltium = true;
                        }
                        entry.apply();
                    }
                }
            }
        }

        if (dirtyVanilla) {
            this.vanillaOpts.save();
        }
        if (dirtyCeltium && !this.celtiumOpts.isReadOnly()) {
            this.celtiumOpts.save();
        }

        applySideEffects(flags);
    }

    private void applySideEffects(Set<OptionFlag> flags) {
        Minecraft client = this.mc != null ? this.mc : Minecraft.getMinecraft();
        if (client == null) {
            return;
        }
        if (client.world != null) {
            if (flags.contains(OptionFlag.REQUIRES_RENDERER_RELOAD)) {
                client.renderGlobal.loadRenderers();
            } else if (flags.contains(OptionFlag.REQUIRES_RENDERER_UPDATE)) {
                // Renderer-affecting settings changed: reload the terrain driver
                // explicitly. This used to poke RenderGlobal.setDisplayListEntitiesDirty
                // and rely on its notification reaching the driver; that notification
                // path was cut (P0-1), so the hook is direct now.
                CeltiumTerrainDriver driver = CeltiumTerrainDriver.instanceNullable();
                if (driver != null) {
                    driver.reload();
                }
            }
        }
        if (flags.contains(OptionFlag.REQUIRES_ASSET_RELOAD)) {
            client.getTextureMapBlocks().setMipmapLevels(client.gameSettings.mipmapLevels);
            client.refreshResources();
        }
    }

    // ---- layout of the live screen ----------------------------------------------------------------

    private int activeContentHeight() {
        OptionPage page = this.pages.get(this.activePageIndex);
        if (page.getKind() == OptionPage.Kind.SHADER_PACKS) {
            int statusLines = this.fontRenderer == null
                    ? 1 : Math.max(1, packStatusLines(paneWidth(this.width) - 8).size());
            return packContentHeight(ShaderPackAccess.runtime().availablePacks().size(), statusLines);
        }
        return contentHeight(page);
    }

    /** Wraps one text block to the shared rule: the container's width minus padding. */
    private List<String> wrap(String text, int containerWidth) {
        return this.fontRenderer.listFormattedStringToWidth(text, textWrapWidth(containerWidth));
    }

    /** The pack status text, wrapped to the pack pane's content width. */
    private List<String> packStatusLines(int contentWidth) {
        return wrap(packStateText(), contentWidth);
    }

    private int panelHeight() {
        return panelHeight(this.height, activeContentHeight(), this.pages.size());
    }

    private int panelTop() {
        return panelTop(this.height, panelHeight());
    }

    private int viewportTop() {
        return panelTop() + 2;
    }

    private int viewportBottom() {
        return panelTop() + panelHeight() - DESCRIPTION_HEIGHT - FOOTER_HEIGHT;
    }

    private void clampScroll() {
        int viewHeight = Math.max(1, viewportBottom() - viewportTop());
        int contentHeight = activeContentHeight();
        this.maxScroll = Math.max(0, contentHeight - viewHeight);
        if (this.scrollOffset < 0) {
            this.scrollOffset = 0;
        } else if (this.scrollOffset > this.maxScroll) {
            this.scrollOffset = this.maxScroll;
        }
    }

    // ---- drawing -----------------------------------------------------------------------------------

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        clampScroll();

        int left = panelLeft(this.width);
        int top = panelTop();
        int panelW = panelWidth(this.width);
        int panelH = panelHeight();
        int paneX = left + SIDEBAR_WIDTH;
        int paneW = panelW - SIDEBAR_WIDTH;
        int viewTop = viewportTop();
        int viewBottom = viewportBottom();

        // Panel and sidebar backgrounds.
        Gui.drawRect(left - 2, top - 2, left + panelW + 2, top + panelH + 2, BORDER);
        Gui.drawRect(left - 1, top - 1, left + panelW + 1, top + panelH + 1, BG_PANEL);
        Gui.drawRect(left, top, paneX, top + panelH - FOOTER_HEIGHT, BG_SIDEBAR);
        Gui.drawRect(paneX - 1, top, paneX, top + panelH - FOOTER_HEIGHT, BORDER);

        OptionPage page = this.pages.get(this.activePageIndex);
        this.visibleRows.clear();
        this.packRows.clear();

        // Scissor to the pane viewport.
        ScaledResolution sr = new ScaledResolution(this.mc);
        int scale = sr.getScaleFactor();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(paneX * scale, (this.height - viewBottom) * scale,
                paneW * scale, Math.max(0, (viewBottom - viewTop) * scale));

        OptionEntry<?> hoveredEntry = null;
        if (page.getKind() == OptionPage.Kind.SHADER_PACKS) {
            drawPackPage(paneX, viewTop, viewBottom, paneW, mouseX, mouseY);
        } else {
            hoveredEntry = drawOptionPage(page, paneX, viewTop, viewBottom, paneW, mouseX, mouseY);
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);

        // The sidebar is drawn here, in the scissor-off part of the frame, with the
        // description field and the footer - never before the pane's scissor above.
        // The immediate recorder gives a group that opened under a disabled scissor
        // the live box as its clip when the group closes while the test is enabled
        // (the BH-09 late capture in Lane2ImmediateRecorder), so sidebar text
        // offered before the pane's glScissor was closed under the pane's box and
        // clipped away whole: the item backgrounds, submitted as their own draws
        // before the enable, survived, and every label vanished.
        drawSidebar(left, top, panelH, mouseX, mouseY);

        if (this.maxScroll > 0) {
            drawScrollbar(paneX + paneW - SCROLLBAR_WIDTH - 2, viewTop + 2, viewBottom - viewTop - 4);
        }

        drawDescription(page, hoveredEntry, paneX, viewBottom, paneW);
        drawFooterButtons(left, top + panelH, panelW, mouseX, mouseY);

        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void drawSidebar(int left, int top, int panelH, int mouseX, int mouseY) {
        int hoveredIndex = mouseX >= left && mouseX < left + SIDEBAR_WIDTH
                ? sidebarItemAt(top, panelH, mouseY, this.pages.size()) : -1;
        for (int i = 0; i < this.pages.size(); i++) {
            if (!sidebarItemFullyVisible(top, panelH, i)) {
                continue;
            }
            int y = sidebarItemTop(top, i);
            boolean active = i == this.activePageIndex;
            boolean hovered = i == hoveredIndex;
            if (active) {
                Gui.drawRect(left, y, left + SIDEBAR_WIDTH, y + SIDEBAR_ITEM_HEIGHT, BG_ITEM_ACTIVE);
                Gui.drawRect(left, y, left + 2, y + SIDEBAR_ITEM_HEIGHT, ACCENT);
            } else if (hovered) {
                Gui.drawRect(left, y, left + SIDEBAR_WIDTH, y + SIDEBAR_ITEM_HEIGHT, BG_ITEM_HOVER);
            }
            String title = this.fontRenderer.trimStringToWidth(this.pages.get(i).getTitle(), SIDEBAR_WIDTH - 16);
            this.fontRenderer.drawStringWithShadow(title, left + 10,
                    y + (SIDEBAR_ITEM_HEIGHT - this.fontRenderer.FONT_HEIGHT) / 2,
                    active ? TEXT_PRIMARY : TEXT_MUTED);
        }

        // The sidebar's foot, in its reserved band: what this build is, and what renders it.
        int footY = sidebarFooterTop(top, panelH);
        String version = CeleritasVintage.VERSION;
        this.fontRenderer.drawStringWithShadow("Facet " + (version == null ? "" : version),
                left + 10, footY, TEXT_MUTED);
        this.fontRenderer.drawStringWithShadow(I18n.format("celtium.options.sidebar.backend"),
                left + 10, footY + 11, TEXT_DISABLED);
    }

    private OptionEntry<?> drawOptionPage(OptionPage page, int paneX, int top, int bottom, int paneW,
                                          int mouseX, int mouseY) {
        int contentWidth = this.maxScroll > 0 ? paneW - SCROLLBAR_WIDTH - 10 : paneW - 8;
        int rowX = paneX + 4;
        int y = top + 4 - this.scrollOffset;
        OptionEntry<?> hoveredEntry = null;

        for (OptionGroup group : page.getGroups()) {
            String title = group.getTitle();
            if (!title.isEmpty() && rowFullyVisible(y, GROUP_HEADER_HEIGHT, top, bottom)) {
                this.fontRenderer.drawStringWithShadow(title, rowX + 4, y + 5, ACCENT);
                Gui.drawRect(rowX + 2, y + GROUP_HEADER_HEIGHT - 2, rowX + contentWidth - 2, y + GROUP_HEADER_HEIGHT - 1, BORDER);
            }
            y += GROUP_HEADER_HEIGHT;

            for (OptionEntry<?> entry : group.getOptions()) {
                if (rowFullyVisible(y, ROW_HEIGHT, top, bottom)) {
                    int controlW = Math.min(CONTROL_WIDTH, Math.max(120, contentWidth / 3));
                    int controlX = rowX + contentWidth - controlW - 6;
                    RowLayout layout = new RowLayout(entry, rowX, y, contentWidth, ROW_HEIGHT, controlX, controlW);
                    this.visibleRows.add(layout);

                    boolean hovered = mouseY >= top && mouseY <= bottom && layout.contains(mouseX, mouseY);
                    if (hovered) {
                        hoveredEntry = entry;
                    }
                    drawOptionRow(layout, hovered);
                }
                y += ROW_HEIGHT + ROW_GAP;
            }
            y += GROUP_GAP;
        }

        return hoveredEntry;
    }

    private void drawOptionRow(RowLayout layout, boolean hovered) {
        OptionEntry<?> entry = layout.entry();
        boolean changed = entry.hasChanged();
        boolean enabled = entry.isEnabled();
        int bg = hovered && enabled ? BG_ROW_HOVER : (changed ? BG_ROW_CHANGED : BG_ROW);
        Gui.drawRect(layout.x(), layout.y(), layout.x() + layout.w(), layout.y() + layout.h(), bg);
        if (changed) {
            Gui.drawRect(layout.x(), layout.y(), layout.x() + 2, layout.y() + layout.h(), ACCENT);
        }

        int labelMaxW = Math.max(40, layout.controlX() - layout.x() - 12);
        String label = this.fontRenderer.trimStringToWidth(entry.getName(), labelMaxW);
        int textY = layout.y() + (layout.h() - this.fontRenderer.FONT_HEIGHT) / 2;
        int labelColor = !enabled ? TEXT_DISABLED : (changed ? TEXT_CHANGED : TEXT_PRIMARY);
        this.fontRenderer.drawStringWithShadow(label, layout.x() + 8, textY, labelColor);

        if (entry instanceof SliderOption slider) {
            drawSliderControl(slider, layout.controlX(), layout.y(), layout.controlW(), layout.h(), enabled);
        } else if (entry instanceof ToggleOption toggle) {
            drawToggleControl(toggle, layout.controlX(), layout.y(), layout.controlW(), layout.h(), enabled);
        } else if (entry instanceof CycleOption<?> cycle) {
            drawCycleControl(cycle, layout.controlX(), layout.y(), layout.controlW(), layout.h(), enabled);
        }
    }

    private void drawSliderControl(SliderOption slider, int cx, int y, int cw, int h, boolean enabled) {
        String val = slider.getDisplayValue();
        int valW = this.fontRenderer.getStringWidth(val);
        int trackLeft = cx;
        int trackRight = cx + cw - valW - 8;
        int trackW = Math.max(30, trackRight - trackLeft);
        int trackY = y + h / 2 - 1;

        Gui.drawRect(trackLeft, trackY, trackLeft + trackW, trackY + 2, 0xFF4A586E);
        int fillW = Math.round(slider.getFraction() * trackW);
        Gui.drawRect(trackLeft, trackY, trackLeft + fillW, trackY + 2, enabled ? ACCENT : TEXT_DISABLED);
        int thumbX = trackLeft + fillW;
        Gui.drawRect(thumbX - 2, y + 5, thumbX + 2, y + h - 5, enabled ? TEXT_PRIMARY : TEXT_DISABLED);

        int textY = y + (h - this.fontRenderer.FONT_HEIGHT) / 2;
        this.fontRenderer.drawStringWithShadow(val, cx + cw - valW, textY, enabled ? TEXT_PRIMARY : TEXT_DISABLED);
    }

    private void drawToggleControl(ToggleOption toggle, int cx, int y, int cw, int h, boolean enabled) {
        boolean on = Boolean.TRUE.equals(toggle.getValue());
        int boxSize = 12;
        int boxX = cx + cw - boxSize - 2;
        int boxY = y + (h - boxSize) / 2;

        Gui.drawRect(boxX - 1, boxY - 1, boxX + boxSize + 1, boxY + boxSize + 1, BORDER);
        Gui.drawRect(boxX, boxY, boxX + boxSize, boxY + boxSize, on && enabled ? ACCENT : 0xFF1A222E);

        String val = toggle.getDisplayValue();
        int valW = this.fontRenderer.getStringWidth(val);
        int textY = y + (h - this.fontRenderer.FONT_HEIGHT) / 2;
        this.fontRenderer.drawStringWithShadow(val, boxX - valW - 6, textY,
                !enabled ? TEXT_DISABLED : (on ? TEXT_PRIMARY : TEXT_MUTED));
    }

    private void drawCycleControl(CycleOption<?> cycle, int cx, int y, int cw, int h, boolean enabled) {
        String val = cycle.getDisplayValue();
        String clipped = this.fontRenderer.trimStringToWidth(val, cw - 8);
        int valW = this.fontRenderer.getStringWidth(clipped);
        int textY = y + (h - this.fontRenderer.FONT_HEIGHT) / 2;
        this.fontRenderer.drawStringWithShadow(clipped, cx + cw - valW - 2, textY,
                enabled ? TEXT_PRIMARY : TEXT_DISABLED);
    }

    // ---- the shader pack section ---------------------------------------------------------------------

    /** The pack runtime's state, in the words the description field and status block share. */
    private String packStateText() {
        String selected = this.celtiumOpts.shaders.shaderPack;
        if (selected == null || selected.isEmpty()) {
            return I18n.format("celtium.options.shaders.state_off");
        }
        ShaderPackRuntime runtime = ShaderPackAccess.runtime();
        if (runtime.packActive() && selected.equals(runtime.activePackName())) {
            return I18n.format("celtium.options.shaders.state_active", selected);
        }
        return I18n.format("celtium.options.shaders.state_inactive", selected);
    }

    private void drawPackPage(int paneX, int top, int bottom, int paneW, int mouseX, int mouseY) {
        int rowX = paneX + 4;
        int contentWidth = paneW - 8;
        int y = top + 4 - this.scrollOffset;

        // Status block: the selection and whether the runtime is actually running it.
        // The selection is a one-line label and is trimmed like the other labels on
        // this screen; the state text is a sentence and wraps to the content width
        // instead of running past the pane's right edge.
        String selected = this.celtiumOpts.shaders.shaderPack;
        String selectedLabel = selected == null || selected.isEmpty()
                ? I18n.format("celtium.options.shaders.off") : selected;
        String selectedText = this.fontRenderer.trimStringToWidth(
                I18n.format("celtium.options.shaders.selected", selectedLabel), contentWidth - 8);
        if (rowFullyVisible(y, 11, top, bottom)) {
            this.fontRenderer.drawStringWithShadow(selectedText, rowX + 4, y, TEXT_MUTED);
        }
        y += 11;
        for (String line : packStatusLines(contentWidth)) {
            if (rowFullyVisible(y, 10, top, bottom)) {
                this.fontRenderer.drawStringWithShadow(line, rowX + 4, y, ACCENT);
            }
            y += 10;
        }
        y += 5;

        ShaderPackRuntime runtime = ShaderPackAccess.runtime();
        y = addPackRow(rowX, y, contentWidth, I18n.format("celtium.options.shaders.off"),
                selected == null || selected.isEmpty(), mouseX, mouseY, top, bottom,
                () -> ShaderPackAccess.selectPack(""));
        List<String> packs = runtime.availablePacks();
        for (String pack : packs) {
            y = addPackRow(rowX, y, contentWidth, pack, pack.equals(selected), mouseX, mouseY, top, bottom,
                    () -> ShaderPackAccess.selectPack(pack));
        }
        if (packs.isEmpty()) {
            if (rowFullyVisible(y, ROW_HEIGHT, top, bottom)) {
                String noneText = this.fontRenderer.trimStringToWidth(
                        I18n.format("celtium.options.shaders.none"), contentWidth - 8);
                this.fontRenderer.drawStringWithShadow(noneText, rowX + 4, y + 5, TEXT_MUTED);
            }
            y += ROW_HEIGHT;
        }

        // The per-pack option editor keeps its own screen; the section links to it.
        if (selected != null && !selected.isEmpty()) {
            y += 4;
            if (rowFullyVisible(y, ROW_HEIGHT, top, bottom)) {
                boolean hovered = mouseX >= rowX && mouseX < rowX + contentWidth
                        && mouseY >= y && mouseY < y + ROW_HEIGHT;
                Gui.drawRect(rowX, y, rowX + contentWidth, y + ROW_HEIGHT, BORDER);
                Gui.drawRect(rowX + 1, y + 1, rowX + contentWidth - 1, y + ROW_HEIGHT - 1,
                        hovered ? BG_ITEM_ACTIVE : BG_ROW);
                String label = this.fontRenderer.trimStringToWidth(
                        I18n.format("celtium.options.shaders.openPacks"), contentWidth - 16);
                this.fontRenderer.drawStringWithShadow(label,
                        rowX + (contentWidth - this.fontRenderer.getStringWidth(label)) / 2,
                        y + (ROW_HEIGHT - this.fontRenderer.FONT_HEIGHT) / 2, TEXT_PRIMARY);
                this.packRows.add(new PackRow(rowX, y, contentWidth, ROW_HEIGHT,
                        () -> this.mc.displayGuiScreen(new CeltiumShaderPackScreen(this))));
            }
        }
    }

    private int addPackRow(int rowX, int y, int contentWidth, String label, boolean selected,
                           int mouseX, int mouseY, int top, int bottom, Runnable action) {
        if (rowFullyVisible(y, ROW_HEIGHT, top, bottom)) {
            boolean hovered = mouseX >= rowX && mouseX < rowX + contentWidth
                    && mouseY >= y && mouseY < y + ROW_HEIGHT;
            int bg = selected ? BG_ITEM_ACTIVE : (hovered ? BG_ROW_HOVER : BG_ROW);
            Gui.drawRect(rowX, y, rowX + contentWidth, y + ROW_HEIGHT, bg);
            if (selected) {
                Gui.drawRect(rowX, y, rowX + 2, y + ROW_HEIGHT, ACCENT);
            }
            String clipped = this.fontRenderer.trimStringToWidth(label, contentWidth - 16);
            this.fontRenderer.drawStringWithShadow(clipped, rowX + 8,
                    y + (ROW_HEIGHT - this.fontRenderer.FONT_HEIGHT) / 2, TEXT_PRIMARY);
            this.packRows.add(new PackRow(rowX, y, contentWidth, ROW_HEIGHT, action));
        }
        return y + ROW_HEIGHT + ROW_GAP;
    }

    // ---- description field and footer ------------------------------------------------------------------

    /** When a change takes effect, in one line, from the entry's flags. */
    static String timingKey(OptionEntry<?> entry) {
        Set<OptionFlag> flags = entry.getFlags();
        if (flags.contains(OptionFlag.REQUIRES_RESTART)) {
            return "celtium.options.timing.restart";
        }
        if (flags.contains(OptionFlag.REQUIRES_ASSET_RELOAD)) {
            return "celtium.options.timing.asset_reload";
        }
        if (flags.contains(OptionFlag.REQUIRES_RENDERER_RELOAD)) {
            return "celtium.options.timing.renderer_reload";
        }
        if (flags.contains(OptionFlag.REQUIRES_RENDERER_UPDATE)) {
            return "celtium.options.timing.renderer_update";
        }
        return "celtium.options.timing.immediate";
    }

    private void drawDescription(OptionPage page, OptionEntry<?> hoveredEntry, int paneX, int viewBottom, int paneW) {
        int x = paneX + 4;
        int w = paneW - 8;
        int y = viewBottom + 3;
        int h = DESCRIPTION_HEIGHT - 6;
        Gui.drawRect(x, y, x + w, y + h, BG_SIDEBAR);
        Gui.drawRect(x, y, x + w, y + 1, BORDER);

        // Every line the field shows goes through the same wrap: the hovered
        // entry's description, the timing line, the pack state and the page
        // hints. A line added raw would run past the field's right edge on one
        // unwrapped line, which is how the hints and the pack state overflowed.
        List<String> lines = new ArrayList<>();
        int textColor = TEXT_MUTED;
        if (hoveredEntry != null) {
            for (String paragraph : hoveredEntry.getTooltip().split("\n")) {
                if (!paragraph.isEmpty()) {
                    lines.addAll(wrap(paragraph, w));
                }
            }
            if (lines.size() > 2) {
                lines = new ArrayList<>(lines.subList(0, 2));
            }
            lines.addAll(wrap(I18n.format(timingKey(hoveredEntry)), w));
            textColor = TEXT_PRIMARY;
        } else if (page.getKind() == OptionPage.Kind.SHADER_PACKS) {
            lines.addAll(wrap(packStateText(), w));
            lines.addAll(wrap(I18n.format("celtium.options.shaders.description_hint"), w));
        } else {
            lines.addAll(wrap(I18n.format("celtium.options.description.hint"), w));
        }

        int ty = y + 5;
        for (int i = 0; i < lines.size() && i < 3; i++) {
            int color = i == lines.size() - 1 && hoveredEntry != null ? ACCENT : textColor;
            this.fontRenderer.drawStringWithShadow(lines.get(i), x + 6, ty, color);
            ty += 10;
        }
    }

    private void drawScrollbar(int x, int y, int height) {
        Gui.drawRect(x, y, x + SCROLLBAR_WIDTH, y + height, 0x801A222E);
        int contentH = Math.max(1, activeContentHeight());
        int thumbH = Math.max(20, (int) ((float) height * height / contentH));
        int trackRange = Math.max(1, height - thumbH);
        int thumbY = y + (int) ((float) this.scrollOffset / this.maxScroll * trackRange);
        Gui.drawRect(x, thumbY, x + SCROLLBAR_WIDTH, thumbY + thumbH, ACCENT);
    }

    private void drawFooterButtons(int left, int panelBottom, int panelW, int mouseX, int mouseY) {
        boolean changed = hasPendingChanges();
        int btnW = 76;
        int btnH = 20;
        int btnY = panelBottom - FOOTER_HEIGHT + 4;
        int right = left + panelW;

        // Undo sits apart at the footer's left; Apply and Done close the panel at the right.
        drawActionButton(left + 8, btnY, btnW, btnH, I18n.format("celtium.options.buttons.undo"), changed, mouseX, mouseY);
        int doneX = right - btnW - 2;
        int applyX = doneX - btnW - 6;
        drawActionButton(applyX, btnY, btnW, btnH, I18n.format("celtium.options.buttons.apply"), changed, mouseX, mouseY);
        drawActionButton(doneX, btnY, btnW, btnH, I18n.format("gui.done"), !changed, mouseX, mouseY);
    }

    private void drawActionButton(int x, int y, int w, int h, String label, boolean enabled, int mouseX, int mouseY) {
        boolean hovered = enabled && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        int bg = !enabled ? 0x80141A24 : (hovered ? BG_ITEM_ACTIVE : BG_ROW);
        Gui.drawRect(x, y, x + w, y + h, BORDER);
        Gui.drawRect(x + 1, y + 1, x + w - 1, y + h - 1, bg);
        int textX = x + (w - this.fontRenderer.getStringWidth(label)) / 2;
        int textY = y + (h - this.fontRenderer.FONT_HEIGHT) / 2;
        this.fontRenderer.drawStringWithShadow(label, textX, textY, enabled ? TEXT_PRIMARY : TEXT_DISABLED);
    }

    // ---- input ------------------------------------------------------------------------------------------

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        super.mouseClicked(mouseX, mouseY, mouseButton);

        int left = panelLeft(this.width);
        int top = panelTop();
        int panelW = panelWidth(this.width);
        int panelH = panelHeight();

        // Sidebar section clicks: the same item rects the draw pass presents,
        // so a point in the reserved foot band selects nothing.
        if (mouseButton == 0 && mouseX >= left && mouseX < left + SIDEBAR_WIDTH) {
            int index = sidebarItemAt(top, panelH, mouseY, this.pages.size());
            if (index >= 0) {
                selectPage(index);
                return;
            }
        }

        // Pack section rows (selection applies immediately, like the pack screen).
        if (mouseButton == 0) {
            for (PackRow row : this.packRows) {
                if (row.contains(mouseX, mouseY)) {
                    row.action().run();
                    return;
                }
            }
        }

        // Footer buttons.
        if (mouseButton == 0) {
            boolean changed = hasPendingChanges();
            int btnW = 76;
            int btnH = 20;
            int btnY = top + panelH - FOOTER_HEIGHT + 4;
            int right = left + panelW;
            int doneX = right - btnW - 2;
            int applyX = doneX - btnW - 6;
            int undoX = left + 8;

            if (mouseY >= btnY && mouseY < btnY + btnH) {
                if (changed && mouseX >= undoX && mouseX < undoX + btnW) {
                    undoChanges();
                    return;
                }
                if (changed && mouseX >= applyX && mouseX < applyX + btnW) {
                    applyChanges();
                    return;
                }
                if (!changed && mouseX >= doneX && mouseX < doneX + btnW) {
                    this.mc.displayGuiScreen(this.prevScreen);
                    return;
                }
            }
        }

        // Option rows.
        if (mouseY >= viewportTop() && mouseY <= viewportBottom()) {
            for (RowLayout layout : this.visibleRows) {
                if (!layout.contains(mouseX, mouseY)) {
                    continue;
                }
                OptionEntry<?> entry = layout.entry();
                if (!entry.isEnabled()) {
                    return;
                }
                if (entry instanceof SliderOption slider && mouseButton == 0) {
                    String val = slider.getDisplayValue();
                    int valW = this.fontRenderer.getStringWidth(val);
                    int trackLeft = layout.controlX();
                    int trackW = Math.max(30, layout.controlW() - valW - 8);
                    this.draggingSlider = slider;
                    this.draggingSliderLeft = trackLeft;
                    this.draggingSliderWidth = trackW;
                    updateSliderFromMouse(mouseX);
                    return;
                } else if (entry instanceof ToggleOption toggle && mouseButton == 0) {
                    toggle.toggle();
                    return;
                } else if (entry instanceof CycleOption<?> cycle) {
                    int delta = (mouseButton == 1) ? -1 : 1;
                    cycle.cycle(delta);
                    return;
                }
            }
        }
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);
        if (this.draggingSlider != null && clickedMouseButton == 0) {
            updateSliderFromMouse(mouseX);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        super.mouseReleased(mouseX, mouseY, state);
        this.draggingSlider = null;
    }

    private void updateSliderFromMouse(int mouseX) {
        if (this.draggingSlider == null || this.draggingSliderWidth <= 0) {
            return;
        }
        float fraction = (float) (mouseX - this.draggingSliderLeft) / (float) this.draggingSliderWidth;
        this.draggingSlider.setFromFraction(fraction);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int dWheel = Mouse.getEventDWheel();
        if (dWheel != 0 && this.maxScroll > 0) {
            int delta = dWheel > 0 ? -24 : 24;
            this.scrollOffset += delta;
            clampScroll();
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            this.mc.displayGuiScreen(this.prevScreen);
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }
}
