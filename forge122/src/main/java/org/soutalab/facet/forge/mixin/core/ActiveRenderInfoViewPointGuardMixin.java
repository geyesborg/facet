package org.soutalab.facet.forge.mixin.core;

import net.minecraft.init.Blocks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Answers the viewpoint block lookup when there is no camera entity, instead of dereferencing null.
 * <p>
 * Measured 2026-10-15 (leg {@code gv-cohort-fix130}, the first GL-less run past the splash, the atlas and the
 * render-ahead fence): the client reached world entry and died with
 * {@code NullPointerException: Cannot read field "field_70169_q" because "entityIn" is null} at
 * {@code ActiveRenderInfo.projectViewFromEntity(ActiveRenderInfo.java:57)} - {@code entityIn.prevPosX} - reached
 * through {@code getBlockStateAtEntityViewpoint} from
 * {@code EntityRenderer.getFOVModifier(EntityRenderer.java:535)} and
 * {@code setupCameraTransform}, inside {@code renderWorld}.
 * <p>
 * The entity is {@code mc.getRenderViewEntity()}, which is null during world entry while {@code mc.world} already
 * exists. That window is the one {@link EntityRendererFogGuardMixin} documents for fog, and it is a property of the
 * vanilla client rather than of this renderer: the guard's comment records it being reproduced twice on the GL
 * (non-GL-less) comparison leg at world load. The GL-less leg happened not to render a frame in it before; now that
 * it does, the same window is reached through a second method.
 * <p>
 * Every caller in the game passes {@code mc.getRenderViewEntity()} for this argument - EntityRenderer's FOV path
 * (line 540), its fog path (693), and the two block-at-viewpoint lookups (1843, 1958) - so guarding the lookup
 * itself covers all four rather than one. Air is the honest answer: with no camera entity there is no viewpoint
 * block to project, and air is not water, so the FOV and fog paths behave as "not in water" instead of throwing.
 * <p>
 * The projection underneath it has two more callers that do not go through the lookup - EntityRenderer's own fog
 * colour path (1855) and {@code BlockLiquid} (547) - so it is guarded too, with the constant origin, which is a
 * usable point where a null dereference is not. Two small guards at the two entry points of one pair, rather than an
 * attempt to catch every caller of either individually.
 */
@Mixin(ActiveRenderInfo.class)
public abstract class ActiveRenderInfoViewPointGuardMixin {

    @Inject(method = "func_186703_a", at = @At("HEAD"), cancellable = true, require = 0)
    private static void facet$answerWithoutCameraEntity(World worldIn, Entity entityIn, float partialTicks,
            CallbackInfoReturnable<IBlockState> info) {
        if (entityIn == null) {
            info.setReturnValue(Blocks.AIR.getDefaultState());
        }
    }

    @Inject(method = "func_178806_a", at = @At("HEAD"), cancellable = true, require = 0)
    private static void facet$projectWithoutCameraEntity(Entity entityIn, double partialTicks,
            CallbackInfoReturnable<Vec3d> info) {
        if (entityIn == null) {
            info.setReturnValue(Vec3d.ZERO);
        }
    }


    /**
     * Keeps the previous camera state while there is no camera entity.
     * <p>
     * Measured on legs {@code gv-cohort-fix132} and {@code gv-cohort-fix134}: {@code NullPointerException: Cannot read
     * field "field_70125_A" because "entityplayerIn" is null} inside {@code updateRenderInfo}, reached from
     * {@code EntityRenderer.updateCameraAndRender:1330}, which passes the render view entity without checking it. A
     * fallback answering {@code Minecraft.getRenderViewEntity} with the player did not prevent it, because that call
     * site reads the field rather than going through the getter.
     * <p>
     * With no camera entity the static camera fields keep the previous frame's values instead of being computed from
     * null, which is what the fog guard's comment describes vanilla doing with the fog colour.
     * <p>
     * The descriptor is spelled out because this class has two {@code updateRenderInfo} overloads: naming the method
     * alone let Mixin pick the wrong one and fail with {@code InvalidInjectionException: Invalid descriptor} on legs
     * {@code gv-cohort-fix133} and {@code gv-cohort-fix135} - and that failure aborts the class definition, so the run
     * died with {@code NoClassDefFoundError} rather than a warning, with {@code require = 0} in place either way.
     * <p>
     * Both names are listed, the project's dual-form convention, and the descriptor names {@code EntityPlayer}:
     * the production jar is SRG-named throughout - measured against {@code srg_merged_minecraft.jar}, whose
     * {@code ActiveRenderInfo} carries only {@code func_74583_a(Lnet/minecraft/entity/player/EntityPlayer;Z)V} -
     * so the MCP name reaches the method only through the environment remapping. This hook originally carried
     * {@code remap = false} and an {@code Entity} descriptor, on the premise that the runtime jar carries the
     * source names for this class; the premise is false, the remapping was disabled, the descriptor matched
     * nothing either, and behind {@code require = 0} the hook was silently unbound in production - it never
     * once applied there (BUG-HUNT-15, BH15-1). The pair is pinned by {@code DualFormHookNamesTest}.
     */
    @Inject(method = {"updateRenderInfo(Lnet/minecraft/entity/player/EntityPlayer;Z)V",
            "func_74583_a(Lnet/minecraft/entity/player/EntityPlayer;Z)V"},
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void facet$keepCameraStateWithoutEntity(EntityPlayer entityIn, boolean thirdPerson,
                                                            CallbackInfo info) {
        if (entityIn == null) {
            info.cancel();
        }
    }
}
