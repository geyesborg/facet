package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The entity-overlay routing, pinned at the source seams in the idiom of
 * {@link RenderedItemBracketWiringTest}: the gbuffers programs the pack table
 * declared ({@code gbuffers_armor_glint}, {@code gbuffers_spidereyes},
 * {@code gbuffers_entities_glowing}) had no
 * input kind naming them, so those draws fell into {@code gbuffers_entities}.
 * The fix is a bracket at the vanilla seats, a section per bracket, a kind
 * per section, and the program name for the kind.
 * <p>
 * Structural pin per AGENTS.md: the mixin HEAD/RETURN seats and the
 * if-chain ordering are game-bound wiring whose shape is the contract, so
 * they are pinned in source form, explicitly labelled as such; the
 * behavioural half (kind -> program/window/shadow/stage) executes against
 * the production seats in {@code Lane2CaptureLedgerTest},
 * {@code PackLane2RenderStageContractTest}, and
 * {@code FramePassTimingsOverlaySectionsTest}.
 */
class EntityOverlayRoutingWiringTest {

    private static final String MIXIN_ROOT = "forge122/src/main/java/org/soutalab/facet/forge/mixin/";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String MODEL_REPLAY =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java";
    private static final String TIMINGS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramePassTimings.java";
    private static final String PATCH_GROUPS =
            "facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchGroups.java";

    private static String source(String repoRelative) throws Exception {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void theGlintBracketHooksTheStaticArmorSeatInBothNameForms() throws Exception {
        String mixin = source(MIXIN_ROOT + "features/render/entity/LayerArmorBaseGlintMixin.java");
        String descriptor =
                "(Lnet/minecraft/client/renderer/entity/RenderLivingBase;Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/client/model/ModelBase;FFFFFFF)V";
        assertTrue(mixin.contains("renderEnchantedGlint" + descriptor)
                        && mixin.contains("func_188364_a" + descriptor),
                "the armor-glint bracket's MCP/SRG target forms are incomplete:"
                        + " a one-form hook is silently unbound in the other environment");
        assertTrue(mixin.contains("begin(\"armorGlint\")")
                        && mixin.contains("end(\"armorGlint\")"),
                "the glint seat does not open and close the armorGlint section");
    }

    @Test
    void theEyesBracketsHookBothEyesLayersOnTheConcreteDescriptors() throws Exception {
        String spider = source(MIXIN_ROOT + "features/render/entity/SpiderEyesLayerMixin.java");
        assertTrue(spider.contains("doRenderLayer(Lnet/minecraft/entity/monster/EntitySpider;FFFFFFF)V")
                        && spider.contains("func_177141_a(Lnet/minecraft/entity/monster/EntitySpider;FFFFFFF)V"),
                "the spider-eyes bracket's MCP/SRG target forms are incomplete");
        assertTrue(spider.contains("begin(\"spiderEyes\")")
                        && spider.contains("end(\"spiderEyes\")"),
                "the spider layer does not bracket the spiderEyes section");
        String enderman = source(MIXIN_ROOT + "features/render/entity/EndermanEyesLayerMixin.java");
        assertTrue(enderman.contains("doRenderLayer(Lnet/minecraft/entity/monster/EntityEnderman;FFFFFFF)V")
                        && enderman.contains("func_177141_a(Lnet/minecraft/entity/monster/EntityEnderman;FFFFFFF)V"),
                "the enderman-eyes bracket's MCP/SRG target forms are incomplete");
        assertTrue(enderman.contains("begin(\"spiderEyes\")"),
                "the enderman layer must land in the same spiderEyes section"
                        + " (OptiFine routes both eyes layers to gbuffers_spidereyes)");
    }

    @Test
    void theGlowingBracketHooksRenderOutlinesInBothNameForms() throws Exception {
        String mixin = source(MIXIN_ROOT + "core/RenderManagerOutlineMixin.java");
        assertTrue(mixin.contains("setRenderOutlines(Z)V")
                        && mixin.contains("func_178632_c(Z)V"),
                "the glowing bracket's MCP/SRG target forms are incomplete: a one-form"
                        + " hook is silently unbound in the other environment");
        assertTrue(mixin.contains("begin(\"entityGlowing\")")
                        && mixin.contains("end(\"entityGlowing\")"),
                "the outline toggle does not open and close the entityGlowing section");
    }

    @Test
    void theSectionHasACounterAndTheCaptureReadsItAheadOfWhatItNestsIn() throws Exception {
        String timings = source(TIMINGS);
        for (String name : new String[] {"armorGlint", "spiderEyes", "entityGlowing"}) {
            assertTrue(timings.contains("\"" + name + "\""),
                    "FramePassTimings does not dispatch the " + name + " bracket name");
        }
        String recorder = source(RECORDER);
        int glowing = recorder.indexOf("entityGlowingSectionActive()");
        int glint = recorder.indexOf("armorGlintSectionActive()");
        int eyes = recorder.indexOf("spiderEyesSectionActive()");
        int blockEntities = recorder.indexOf("blockEntitiesSectionActive()");
        int entities = recorder.indexOf("entitiesSectionActive()");
        assertTrue(glowing > 0 && glowing < glint && glint < eyes
                        && eyes < blockEntities && blockEntities < entities,
                "the overlay arms read glowing > glint > eyes ahead of the"
                        + " TESR/entities arms they nest inside: the outline pass"
                        + " wins over overlays it can itself drive");
        String replay = source(MODEL_REPLAY);
        int replayGlowing = replay.indexOf("entityGlowingSectionActive()");
        int replayGlint = replay.indexOf("armorGlintSectionActive()");
        int replayEyes = replay.indexOf("spiderEyesSectionActive()");
        assertTrue(replayGlowing > 0 && replayGlowing < replayGlint
                        && replayGlint < replayEyes
                        && replayEyes < replay.indexOf("handSectionActive()"),
                "the replay seat's glowing > glint > eyes order mirrors the batch seat's");
    }

    @Test
    void everyMixinIsRegisteredInThePatchGroupTable() throws Exception {
        String groups = source(PATCH_GROUPS);
        for (String name : new String[] {
                "features.render.entity.LayerArmorBaseGlintMixin",
                "features.render.entity.SpiderEyesLayerMixin",
                "features.render.entity.EndermanEyesLayerMixin",
                "core.RenderManagerOutlineMixin"}) {
            assertTrue(groups.contains("\"" + name + "\""),
                    name + " is missing from the patch-group table:"
                            + " check_patch_groups would flag it as unlisted");
        }
    }
}
