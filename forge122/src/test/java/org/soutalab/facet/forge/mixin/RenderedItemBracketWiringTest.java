package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The rendered-item bracket wiring, pinned at the source seams in the idiom
 * of {@link EntityIdBracketWiringTest}: the bracket is opened by exactly one
 * mixin - {@code ItemRenderer.renderItemInFirstPerson} (the seven-argument
 * overload, dual-named so the hook binds in both the MCP and the SRG
 * environment) - around the one first-person item render call every hand
 * draw passes through, and it resolves the rendered stack through the
 * feeder's held-item seat, the same item.properties conversion
 * {@code heldItemId} carries. The bracket closes at RETURN, so a draw
 * captured outside the call reads -1 again. The behavioural half - that a
 * captured hand draw's payload carries the resolved id - is a fixture-leg
 * matter; what the offline suite pins is that the wiring sits at the seats
 * the fix named.
 */
class RenderedItemBracketWiringTest {

    private static final String ITEM_RENDERER_MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ItemRendererRenderedItemIdMixin.java";
    private static final String FEEDER =
            "forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java";
    private static final String PATCH_GROUPS =
            "facet-vulkan/src/main/java/org/soutalab/facet/patch/PatchGroups.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void theRenderedItemBracketHooksTheItemRenderCallInBothNameForms() throws Exception {
        String mixin = source(ITEM_RENDERER_MIXIN);
        String descriptor =
                "(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V";
        assertTrue(mixin.contains("renderItemInFirstPerson" + descriptor),
                "the rendered-item bracket's MCP-form target is missing");
        assertTrue(mixin.contains("func_187457_a" + descriptor),
                "the rendered-item bracket's SRG-form target is missing: a one-form hook is"
                        + " silently unbound in the other environment");
        assertTrue(mixin.contains("backend.pushCurrentRenderedItemId(")
                        && mixin.contains("backend.popCurrentRenderedItemId()"),
                "the bracket does not open and close on the backend");
        assertTrue(mixin.contains("at = @At(\"HEAD\"), require = 0")
                        && mixin.contains("at = @At(\"RETURN\"), require = 0"),
                "the bracket is not a HEAD/RETURN pair with require = 0");
    }

    @Test
    void theBracketResolvesThroughTheFeedersHeldItemSeat() throws Exception {
        String mixin = source(ITEM_RENDERER_MIXIN);
        assertTrue(mixin.contains("ShaderFrameStateFeeder.heldItemId(stack,"),
                "the bracket does not resolve the rendered stack through the feeder's"
                        + " held-item seat (the item.properties conversion)");
        assertTrue(mixin.contains("FacetTerrainDriver.packBlockSettings()"),
                "the bracket does not resolve against the terrain driver's pack settings");
        String feeder = source(FEEDER);
        assertTrue(feeder.contains("public static int heldItemId(ItemStack stack,"),
                "the feeder's held-item seat is not public for the mixin caller");
        assertTrue(feeder.contains("packSettings.resolveItemId("),
                "the held-item seat no longer converts through the pack's item id map");
    }

    @Test
    void theMixinIsRegisteredInThePatchGroupTable() throws Exception {
        String groups = source(PATCH_GROUPS);
        assertTrue(groups.contains("\"core.ItemRendererRenderedItemIdMixin\""),
                "the mixin is missing from the patch-group table:"
                        + " check_patch_groups would flag the discovered mixin as unlisted");
    }
}
