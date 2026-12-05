package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.math.BlockPos;
import org.soutalab.facet.core.frame.StaticBlockEntityBake;

/**
 * Forge 1.12.2 bridge for {@link StaticBlockEntityBake} (#429 section 2): enforces the vanilla
 * renderer compatibility guard, detects two-layer animation state on chests/ender chests/shulker
 * boxes, consults any attached {@link StaticBlockEntityBake.GeometrySource}, and records the
 * per-frame route census.
 *
 * <p>Only {@link StaticBlockEntityBake.Route#BAKE} suppresses the TESR call. When no geometry
 * source is attached (or when the source has no baked quads for a block entity), the route falls
 * back to {@link StaticBlockEntityBake.Route#TESR_NO_GEOMETRY} and the TESR still runs, so this
 * bridge can never hide a block entity.
 */
public final class StaticBlockEntityRouter {

    private static final String VANILLA_TESR_PACKAGE = "net.minecraft.client.renderer.tileentity";

    private StaticBlockEntityRouter() {
    }

    /**
     * Compatibility guard (#429 section 2): a renderer is considered vanilla only when its exact
     * runtime class lives in {@code net.minecraft.client.renderer.tileentity} and is one of the
     * 14 vanilla 1.12.2 TESR entries. Any mod replacement or subclass returns {@code false}.
     */
    public static boolean isVanillaRenderer(Class<?> rendererClass) {
        if (rendererClass == null) {
            return false;
        }
        Package pkg = rendererClass.getPackage();
        if (pkg == null || !VANILLA_TESR_PACKAGE.equals(pkg.getName())) {
            return false;
        }
        return StaticBlockEntityBake.entryFor(rendererClass.getSimpleName()) != null;
    }

    /**
     * Two-layer animation check for 1.12.2 vanilla tile entities whose static pose is bakeable
     * while their opening/closing animation stays on the TESR.
     */
    public static boolean isAnimating(TileEntity tileEntity) {
        if (tileEntity instanceof TileEntityChest chest) {
            return chest.lidAngle > 0.0f || chest.prevLidAngle > 0.0f;
        }
        if (tileEntity instanceof TileEntityEnderChest ender) {
            return ender.lidAngle > 0.0f || ender.prevLidAngle > 0.0f;
        }
        if (tileEntity instanceof TileEntityShulkerBox shulker) {
            return shulker.getAnimationStatus() != TileEntityShulkerBox.AnimationStatus.CLOSED;
        }
        return false;
    }

    /**
     * Decides the draw route for one block entity and records it in {@code census} when non-null.
     */
    public static StaticBlockEntityBake.Route decide(
            TileEntity tileEntity,
            TileEntitySpecialRenderer<?> renderer,
            StaticBlockEntityBake.GeometrySource geometrySource,
            StaticBlockEntityBake.Census census) {
        if (tileEntity == null || renderer == null) {
            return StaticBlockEntityBake.Route.TESR;
        }
        return decide(tileEntity, renderer.getClass(), geometrySource, census);
    }

    /**
     * Class-based overload of {@link #decide(TileEntity, TileEntitySpecialRenderer,
     * StaticBlockEntityBake.GeometrySource, StaticBlockEntityBake.Census)} so tests and callers
     * can classify a renderer class without instantiating vanilla TESR models.
     */
    public static StaticBlockEntityBake.Route decide(
            TileEntity tileEntity,
            Class<?> rendererClass,
            StaticBlockEntityBake.GeometrySource geometrySource,
            StaticBlockEntityBake.Census census) {
        if (tileEntity == null || rendererClass == null) {
            return StaticBlockEntityBake.Route.TESR;
        }
        String simpleName = rendererClass.getSimpleName();
        boolean vanilla = isVanillaRenderer(rendererClass);
        // If a mod replaced a vanilla TESR by subclassing it, resolve the vanilla table row from
        // the superclass chain so the compatibility guard reports TESR_MOD_RENDERER instead of
        // an unknown renderer.
        String tableKey = vanilla ? simpleName : findVanillaSuperRendererName(rendererClass);
        boolean animating = isAnimating(tileEntity);
        boolean geometryAvailable = false;
        if (vanilla && !animating && geometrySource != null) {
            BlockPos pos = tileEntity.getPos();
            if (pos != null) {
                geometryAvailable = geometrySource.hasBakedGeometry(
                        pos.getX(), pos.getY(), pos.getZ(), tableKey);
            }
        }
        StaticBlockEntityBake.Route route = StaticBlockEntityBake.route(
                tableKey, vanilla, animating, geometryAvailable);
        if (census != null) {
            census.note(route);
        }
        return route;
    }

    /**
     * Whether the TESR must be invoked for {@code tileEntity}: true for every route except
     * {@link StaticBlockEntityBake.Route#BAKE}.
     */
    public static boolean shouldInvokeTesr(
            TileEntity tileEntity,
            TileEntitySpecialRenderer<?> renderer,
            StaticBlockEntityBake.GeometrySource geometrySource,
            StaticBlockEntityBake.Census census) {
        return decide(tileEntity, renderer, geometrySource, census)
                != StaticBlockEntityBake.Route.BAKE;
    }

    private static String findVanillaSuperRendererName(Class<?> rendererClass) {
        Class<?> cur = rendererClass.getSuperclass();
        while (cur != null && cur != Object.class) {
            if (isVanillaRenderer(cur)) {
                return cur.getSimpleName();
            }
            cur = cur.getSuperclass();
        }
        return rendererClass.getSimpleName();
    }
}
