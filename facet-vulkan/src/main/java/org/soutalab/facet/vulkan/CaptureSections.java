package org.soutalab.facet.vulkan;

/**
 * The capture-section registry: which named render sections (gui, screen, the
 * world sections and the sky sub-sections) are open right now.
 * <p>
 * This state used to live inside {@link FramePassTimings}, a timings class
 * doubling as the section registry (#2612). "Is section X active" is a
 * routing question the capture seat asks whether or not the timings are
 * enabled, so the depth counters are unconditional and owned here, in one
 * place; {@code FramePassTimings} keeps only timing and delegates its
 * section accessors to this registry while call sites migrate.
 */
public final class CaptureSections {

    private CaptureSections() {
    }

    /**
     * Whether the {@code gui} bracket is open right now.
     * <p>
     * Kept whether or not the timings are enabled, for the same reason the counts above are: the question it answers
     * ("is this group being created inside the HUD's own drawing function?") has to be answerable without turning the
     * timings on. {@code GuiIngameMixin} brackets Forge's {@code func_175180_a} with {@code require = 0}, so an open
     * bracket plus the group's own identity and projection is what says whether the HUD's batches reach the renderer,
     * which image they name, and with which matrix they were projected.
     */
    public static boolean guiSectionActive() {
        return guiActive;
    }

    private static boolean guiActive;

    /**
     * Whether the {@code screen} bracket is open right now: a {@code GuiScreen} (or a
     * {@code GuiContainer}, whose draw nests the base class' draw inside its own) is being drawn.
     * <p>
     * A depth, not a flag, for the nesting the GUI bracket never has: {@code GuiContainer.drawScreen}
     * calls {@code super.drawScreen}, so the base bracket opens and closes inside the container's,
     * and a plain flag would read closed for the container's own item rendering after the super call
     * returns - which is the heaviest part of the screen to attribute.
     */
    public static boolean screenSectionActive() {
        return screenDepth > 0;
    }

    /** {@return whether either UI bracket - the HUD overlay or an open screen - is open}. */
    public static boolean uiSectionActive() {
        return guiActive || screenDepth > 0;
    }

    private static int screenDepth;

    // -- world-section depths (Lane2Windows capture classification) ----------------
    // The Lane 2 capture seat classifies each submitted batch by the world section it
    // was submitted inside - sky, entities, particles, clouds, hand, weather,
    // blockEntities, and the three world-pass tails the item-648 seams bracket
    // (destroy progress, world border, Forge's RenderWorldLast dispatch) - and the
    // classification has to be answerable with the timings off, on the same rule as
    // the GUI flag above: unconditional depth counters beside the timed brackets,
    // updated by pointer compare against the interned bracket names the mixins pass.

    private static final int[] WORLD_SECTION_DEPTH = new int[15];
    private static final int SECTION_SKY = 0;
    private static final int SECTION_ENTITIES = 1;
    private static final int SECTION_PARTICLES = 2;
    private static final int SECTION_CLOUDS = 3;
    private static final int SECTION_HAND = 4;
    private static final int SECTION_WEATHER = 5;
    private static final int SECTION_BLOCK_ENTITIES = 6;
    private static final int SECTION_DESTROY_PROGRESS = 7;
    private static final int SECTION_WORLD_BORDER = 8;
    private static final int SECTION_RENDER_LAST = 9;
    private static final int SECTION_BEACON_BEAM = 10;
    private static final int SECTION_ARMOR_GLINT = 11;
    private static final int SECTION_SPIDER_EYES = 12;
    private static final int SECTION_ENTITY_GLOWING = 13;
    private static final int SECTION_ITEM = 14;

    /** Whether the {@code sky} bracket is open right now (the renderSky seat). */
    public static boolean skySectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_SKY] > 0;
    }

    /** Whether the {@code entities} bracket is open right now. */
    public static boolean entitiesSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_ENTITIES] > 0;
    }

    /** Whether either particle bracket ({@code particles} / {@code particlesLit}) is open. */
    public static boolean particlesSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_PARTICLES] > 0;
    }

    /** Whether the {@code clouds} bracket is open right now. */
    public static boolean cloudsSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_CLOUDS] > 0;
    }

    /** Whether the {@code hand} bracket is open right now. */
    public static boolean handSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_HAND] > 0;
    }

    /** Whether the {@code weather} bracket is open right now. */
    public static boolean weatherSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_WEATHER] > 0;
    }

    /**
     * Whether the {@code blockEntities} bracket is open right now: a tile entity
     * special renderer is being rendered (or its batch flushed) through
     * {@code TileEntityRendererDispatcher}. The Lane 2 capture seat reads this
     * ahead of the entities section - TESR rendering nests inside the entity
     * phase, and a batch submitted inside the dispatcher is a block entity
     * draw whatever phase surrounds it (diagnosis T1-1 (1e)).
     */
    public static boolean blockEntitiesSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_BLOCK_ENTITIES] > 0;
    }

    /**
     * Whether the {@code beaconBeam} bracket is open right now: a beacon tile
     * entity is being rendered through the dispatcher (issue #429). The Lane 2
     * capture seat reads this ahead of the block-entities section so the beam
     * batches classify as BEACON_BEAM instead of plain TESR.
     */
    public static boolean beaconBeamSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_BEACON_BEAM] > 0;
    }

    /**
     * Whether the {@code wpDestroyProgress} bracket is open right now: the
     * destroy-progress tail ({@code RenderGlobal.drawBlockDamageTexture}) is
     * being drawn. The bracket is the item-648 timing seam; the Lane 2 capture
     * seat classifies the draws inside it as DESTROY instead of dropping them
     * as unclassified (BH10-2).
     */
    public static boolean destroyProgressSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_DESTROY_PROGRESS] > 0;
    }

    /**
     * Whether the {@code wpWorldBorder} bracket is open right now: the world
     * border ({@code RenderGlobal.renderWorldBorder}) is being drawn, and the
     * capture seat classifies its draws as WORLD_BORDER (BH10-2).
     */
    public static boolean worldBorderSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_WORLD_BORDER] > 0;
    }

    /**
     * Whether the {@code wpRenderLast} bracket is open right now: Forge's
     * RenderWorldLast dispatch is running mod handlers inside the world pass,
     * and the capture seat classifies their draws instead of dropping them as
     * unclassified (BH10-2).
     */
    public static boolean renderLastSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_RENDER_LAST] > 0;
    }


    /**
     * Whether the {@code armorGlint} bracket is open right now: an enchantment
     * glint is being drawn - {@code LayerArmorBase.renderEnchantedGlint} for worn
     * armor or {@code RenderItem.renderEffect} for an enchanted item. The capture
     * seat classifies the draws as ARMOR_GLINT, routed to
     * {@code gbuffers_armor_glint}.
     */
    public static boolean armorGlintSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_ARMOR_GLINT] > 0;
    }

    /**
     * Whether the {@code spiderEyes} bracket is open right now: a spider or
     * enderman eyes layer ({@code LayerSpiderEyes} / {@code LayerEndermanEyes})
     * is replaying the model. The capture seat classifies the draws as
     * SPIDER_EYES, routed to {@code gbuffers_spidereyes}.
     */
    public static boolean spiderEyesSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_SPIDER_EYES] > 0;
    }

    /**
     * Whether the {@code entityGlowing} bracket is open right now: the outline
     * entity loop is rendering under {@code RenderManager.setRenderOutlines(true)}.
     * The Lane 2 capture seat classifies the draws inside it as ENTITY_GLOWING so
     * they route to the pack's {@code gbuffers_entities_glowing} program instead
     * of plain {@code gbuffers_entities}.
     */
    public static boolean entityGlowingSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_ENTITY_GLOWING] > 0;
    }

    /**
     * Whether the {@code item} bracket is open right now: {@code RenderItem}'s
     * world funnel ({@code renderItem(ItemStack, IBakedModel)}) is rendering an
     * item stack. The capture seat classifies the draws as ITEM, routed to
     * {@code gbuffers_item} - except nested inside the hand section, where the
     * first-person held item keeps the HAND kind it already classified as.
     */
    public static boolean itemSectionActive() {
        return WORLD_SECTION_DEPTH[SECTION_ITEM] > 0;
    }

    // -- sky sub-section depths (render-stage subdivision, EXE-08) ----------------
    // Inside the sky section, vanilla's renderSky draws its parts in sequence -
    // the sunset glow fan, the sun quad, the moon quad, the star field, and below
    // the horizon the void - and pack sky programs branch on that distinction
    // through the renderStage uniform. The sub-sections are bracketed at the
    // sub-draw seats by RenderGlobalAnchorMixin and maintained here beside the
    // world sections, on the same rule: unconditional depths, answerable with
    // the timings off. The dome and the horizon plane sit in no sub-section and
    // read as the plain sky stage.

    private static final int[] SKY_SUB_DEPTH = new int[5];
    private static final int SKY_SUB_SUNSET = 0;
    private static final int SKY_SUB_SUN = 1;
    private static final int SKY_SUB_MOON = 2;
    private static final int SKY_SUB_STARS = 3;
    private static final int SKY_SUB_VOID = 4;

    /**
     * The sky sub-stage open right now, for the Lane 2 capture seat: the
     * sub-section a batch submitted at this moment belongs to, or
     * {@link org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage#NONE}
     * outside every sub-section. Vanilla never nests the sub-sections, so the
     * check order only has to be total; it follows the draw order's reverse, so
     * the latest-opened part would win if a foreign renderSky replacement ever
     * did nest them.
     */
    public static org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage skySubStage() {
        if (SKY_SUB_DEPTH[SKY_SUB_VOID] > 0) {
            return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.VOID;
        }
        if (SKY_SUB_DEPTH[SKY_SUB_STARS] > 0) {
            return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.STARS;
        }
        if (SKY_SUB_DEPTH[SKY_SUB_MOON] > 0) {
            return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.MOON;
        }
        if (SKY_SUB_DEPTH[SKY_SUB_SUN] > 0) {
            return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.SUN;
        }
        if (SKY_SUB_DEPTH[SKY_SUB_SUNSET] > 0) {
            return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.SUNSET;
        }
        return org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage.NONE;
    }

    private static void noteWorldSectionBegin(String pass) {
        if (pass == null) {
            return;
        }
        switch (pass.length()) {
            case 3 -> {
                if (pass == "sky" || "sky".equals(pass)) WORLD_SECTION_DEPTH[SECTION_SKY]++;
            }
            case 4 -> {
                if (pass == "hand" || "hand".equals(pass)) WORLD_SECTION_DEPTH[SECTION_HAND]++;
                else if (pass == "item" || "item".equals(pass)) WORLD_SECTION_DEPTH[SECTION_ITEM]++;
            }
            case 6 -> {
                if (pass == "clouds" || "clouds".equals(pass)) WORLD_SECTION_DEPTH[SECTION_CLOUDS]++;
                else if (pass == "skySun" || "skySun".equals(pass)) SKY_SUB_DEPTH[SKY_SUB_SUN]++;
            }
            case 7 -> {
                if (pass == "weather" || "weather".equals(pass)) WORLD_SECTION_DEPTH[SECTION_WEATHER]++;
                else if (pass == "skyMoon" || "skyMoon".equals(pass)) SKY_SUB_DEPTH[SKY_SUB_MOON]++;
                else if (pass == "skyVoid" || "skyVoid".equals(pass)) SKY_SUB_DEPTH[SKY_SUB_VOID]++;
            }
            case 8 -> {
                if (pass == "entities" || "entities".equals(pass)) WORLD_SECTION_DEPTH[SECTION_ENTITIES]++;
                else if (pass == "skyStars" || "skyStars".equals(pass)) SKY_SUB_DEPTH[SKY_SUB_STARS]++;
            }
            case 9 -> {
                if (pass == "particles" || "particles".equals(pass)) WORLD_SECTION_DEPTH[SECTION_PARTICLES]++;
                else if (pass == "skySunset" || "skySunset".equals(pass)) SKY_SUB_DEPTH[SKY_SUB_SUNSET]++;
            }
            case 10 -> {
                if (pass == "armorGlint" || "armorGlint".equals(pass)) WORLD_SECTION_DEPTH[SECTION_ARMOR_GLINT]++;
                else if (pass == "spiderEyes" || "spiderEyes".equals(pass)) WORLD_SECTION_DEPTH[SECTION_SPIDER_EYES]++;
                else if (pass == "beaconBeam" || "beaconBeam".equals(pass)) WORLD_SECTION_DEPTH[SECTION_BEACON_BEAM]++;
            }
            case 12 -> {
                if (pass == "particlesLit" || "particlesLit".equals(pass)) WORLD_SECTION_DEPTH[SECTION_PARTICLES]++;
                else if (pass == "wpRenderLast" || "wpRenderLast".equals(pass)) WORLD_SECTION_DEPTH[SECTION_RENDER_LAST]++;
            }
            case 13 -> {
                if (pass == "blockEntities" || "blockEntities".equals(pass)) WORLD_SECTION_DEPTH[SECTION_BLOCK_ENTITIES]++;
                else if (pass == "wpWorldBorder" || "wpWorldBorder".equals(pass)) WORLD_SECTION_DEPTH[SECTION_WORLD_BORDER]++;
                else if (pass == "entityGlowing" || "entityGlowing".equals(pass)) WORLD_SECTION_DEPTH[SECTION_ENTITY_GLOWING]++;
            }
            case 17 -> {
                if (pass == "wpDestroyProgress" || "wpDestroyProgress".equals(pass)) WORLD_SECTION_DEPTH[SECTION_DESTROY_PROGRESS]++;
            }
            default -> {
            }
        }
    }

    private static void noteWorldSectionEnd(String pass) {
        if (pass == null) {
            return;
        }
        switch (pass.length()) {
            case 3 -> {
                if (pass == "sky" || "sky".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_SKY] > 0) WORLD_SECTION_DEPTH[SECTION_SKY]--; }
            }
            case 4 -> {
                if (pass == "hand" || "hand".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_HAND] > 0) WORLD_SECTION_DEPTH[SECTION_HAND]--; }
                else if (pass == "item" || "item".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_ITEM] > 0) WORLD_SECTION_DEPTH[SECTION_ITEM]--; }
            }
            case 6 -> {
                if (pass == "clouds" || "clouds".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_CLOUDS] > 0) WORLD_SECTION_DEPTH[SECTION_CLOUDS]--; }
                else if (pass == "skySun" || "skySun".equals(pass)) { if (SKY_SUB_DEPTH[SKY_SUB_SUN] > 0) SKY_SUB_DEPTH[SKY_SUB_SUN]--; }
            }
            case 7 -> {
                if (pass == "weather" || "weather".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_WEATHER] > 0) WORLD_SECTION_DEPTH[SECTION_WEATHER]--; }
                else if (pass == "skyMoon" || "skyMoon".equals(pass)) { if (SKY_SUB_DEPTH[SKY_SUB_MOON] > 0) SKY_SUB_DEPTH[SKY_SUB_MOON]--; }
                else if (pass == "skyVoid" || "skyVoid".equals(pass)) { if (SKY_SUB_DEPTH[SKY_SUB_VOID] > 0) SKY_SUB_DEPTH[SKY_SUB_VOID]--; }
            }
            case 8 -> {
                if (pass == "entities" || "entities".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_ENTITIES] > 0) WORLD_SECTION_DEPTH[SECTION_ENTITIES]--; }
                else if (pass == "skyStars" || "skyStars".equals(pass)) { if (SKY_SUB_DEPTH[SKY_SUB_STARS] > 0) SKY_SUB_DEPTH[SKY_SUB_STARS]--; }
            }
            case 9 -> {
                if (pass == "particles" || "particles".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_PARTICLES] > 0) WORLD_SECTION_DEPTH[SECTION_PARTICLES]--; }
                else if (pass == "skySunset" || "skySunset".equals(pass)) { if (SKY_SUB_DEPTH[SKY_SUB_SUNSET] > 0) SKY_SUB_DEPTH[SKY_SUB_SUNSET]--; }
            }
            case 10 -> {
                if (pass == "armorGlint" || "armorGlint".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_ARMOR_GLINT] > 0) WORLD_SECTION_DEPTH[SECTION_ARMOR_GLINT]--; }
                else if (pass == "spiderEyes" || "spiderEyes".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_SPIDER_EYES] > 0) WORLD_SECTION_DEPTH[SECTION_SPIDER_EYES]--; }
                else if (pass == "beaconBeam" || "beaconBeam".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_BEACON_BEAM] > 0) WORLD_SECTION_DEPTH[SECTION_BEACON_BEAM]--; }
            }
            case 12 -> {
                if (pass == "particlesLit" || "particlesLit".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_PARTICLES] > 0) WORLD_SECTION_DEPTH[SECTION_PARTICLES]--; }
                else if (pass == "wpRenderLast" || "wpRenderLast".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_RENDER_LAST] > 0) WORLD_SECTION_DEPTH[SECTION_RENDER_LAST]--; }
            }
            case 13 -> {
                if (pass == "blockEntities" || "blockEntities".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_BLOCK_ENTITIES] > 0) WORLD_SECTION_DEPTH[SECTION_BLOCK_ENTITIES]--; }
                else if (pass == "wpWorldBorder" || "wpWorldBorder".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_WORLD_BORDER] > 0) WORLD_SECTION_DEPTH[SECTION_WORLD_BORDER]--; }
                else if (pass == "entityGlowing" || "entityGlowing".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_ENTITY_GLOWING] > 0) WORLD_SECTION_DEPTH[SECTION_ENTITY_GLOWING]--; }
            }
            case 17 -> {
                if (pass == "wpDestroyProgress" || "wpDestroyProgress".equals(pass)) { if (WORLD_SECTION_DEPTH[SECTION_DESTROY_PROGRESS] > 0) WORLD_SECTION_DEPTH[SECTION_DESTROY_PROGRESS]--; }
            }
            default -> {
            }
        }
    }

    /**
     * Records a bracket opening against the section state: the gui/screen
     * identity checks always, the world-section name dispatch only when
     * {@code classify} (diagnostic-only brackets skip it). Semantics are
     * exactly the ones {@code FramePassTimings.beginBracket} had inline.
     */
    static void noteBracketBegin(String pass, boolean classify) {
        if (pass == "gui") {
            guiActive = true;
        }
        if (pass == "screen") {
            screenDepth++;
        }
        if (classify) {
            noteWorldSectionBegin(pass);
        }
    }

    /** Records a bracket closing; the mirror of {@link #noteBracketBegin}. */
    static void noteBracketEnd(String pass, boolean classify) {
        if (pass == "gui" || (guiActive && "gui".equals(pass))) {
            guiActive = false;
        }
        if (pass == "screen" || (screenDepth > 0 && "screen".equals(pass))) {
            if (screenDepth > 0) {
                screenDepth--;
            }
        }
        if (classify) {
            noteWorldSectionEnd(pass);
        }
    }
}
