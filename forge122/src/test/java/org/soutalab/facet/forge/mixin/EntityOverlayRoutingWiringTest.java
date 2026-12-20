package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The armor-glint routing, pinned at the source seams in the idiom of
 * {@link RenderedItemBracketWiringTest}: {@code gbuffers_armor_glint} is a
 * gbuffers program the pack table declared but nothing routed - no input
 * kind named it, so glint draws fell into {@code gbuffers_entities}. The fix
 * is a bracket at the vanilla seat, a section for the bracket, a kind for
 * the section, and the program name for the kind.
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
    void theSectionHasACounterAndTheCaptureReadsItAheadOfWhatItNestsIn() throws Exception {
        String timings = source(TIMINGS);
        assertTrue(timings.contains("\"armorGlint\""),
                "FramePassTimings does not dispatch the armorGlint bracket name");
        String recorder = source(RECORDER);
        int glint = recorder.indexOf("armorGlintSectionActive()");
        int blockEntities = recorder.indexOf("blockEntitiesSectionActive()");
        int entities = recorder.indexOf("entitiesSectionActive()");
        assertTrue(glint > 0 && glint < blockEntities && blockEntities < entities,
                "the glint arm must read ahead of the TESR/entities arms it nests inside");
        String replay = source(MODEL_REPLAY);
        int replayGlint = replay.indexOf("armorGlintSectionActive()");
        assertTrue(replayGlint > 0 && replayGlint < replay.indexOf("handSectionActive()"),
                "the replay seat's glint arm mirrors the batch seat's position");
    }

    @Test
    void theMixinIsRegisteredInThePatchGroupTable() throws Exception {
        String groups = source(PATCH_GROUPS);
        assertTrue(groups.contains("\"features.render.entity.LayerArmorBaseGlintMixin\""),
                "the glint mixin is missing from the patch-group table:"
                        + " check_patch_groups would flag it as unlisted");
    }
}
