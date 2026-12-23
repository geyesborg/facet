package org.soutalab.facet.forge.mixin.core;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dropped-item render distance, after Angelica PR #653 (`MixinRenderGlobal_ItemRenderDist` /
 * `MixinEntityItem_RenderDist`): vanilla gives a dropped item the generic entity range of
 * {@code box.averageEdgeLength * 64} - about 16 blocks for the 0.25m item box. The Angelica change
 * bases the item range on a real block count instead (32), and shrinks it dynamically when very many
 * item entities are already in view, which is the degenerate scene (a mob farm's item overflow, a
 * cactus farm unlucky tick) that turns the per-item render path into the frame's cost.
 *
 * <p>Implemented on {@link Entity#isInRangeToRenderDist} with an instanceof guard because
 * {@link EntityItem} does not declare the method in 1.12.2 - a mixin into the subclass has nothing to
 * attach to. Non-item entities keep the original expression untouched.</p>
 *
 * <p>The "already drawn" census resets on the world-tick boundary ({@code getTotalWorldTime}) - the
 * only cheap clock an entity carries. One tick covers a handful of frames, so the soft cap counts
 * items drawn over a tick rather than per frame; the shrink still engages only in scenes already
 * pathological. Behaviour deltas versus vanilla: the item range widens 16 -&gt; 32 blocks (Angelica's
 * setting) and contracts past the cap. Kill switch {@code -Dfacet.droppedItemRange=false}.</p>
 */
@Mixin(Entity.class)
public abstract class EntityItemRangeMixin {

    /** Kill flag: {@code -Dfacet.droppedItemRange=false} restores the vanilla 16-ish blocks. */
    private static final boolean FACET_RANGE = facet$droppedItemRangeEnabled(
            System.getProperty("facet.droppedItemRange"),
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.droppedItemRange"));

    /**
     * Pure parse for {@link #FACET_RANGE}: the direct {@code -Dfacet.droppedItemRange}
     * property wins over the {@code -Dfacet.debug.probes} token. This key was previously
     * read only through {@code FacetDebugFlags.probeString}, which searches the probes
     * token list and never the direct property, so the documented
     * {@code -Dfacet.droppedItemRange=false} kill switch was silently ignored and the
     * widened dropped-item range could not be turned off. The key is now registered in
     * {@code FacetDebugFlags.REGISTERED_PROPERTIES} and read directly here, following
     * the parallelAtlas precedent; the probes-token spelling stays as a fallback so
     * existing leg args keep working. The value resolves through the shared
     * {@code DebugProps} grammar with an on default: {@code false} (any case,
     * ASCII-padded) and {@code 0} disable, while absent, {@code true}/{@code 1} and
     * unrecognised values leave the widened range on exactly as before. Pure;
     * {@code @Unique} and private per the mixin visibility contract, so the contract
     * test drives it by reflection.
     */
    @Unique
    private static boolean facet$droppedItemRangeEnabled(String directValue, String probeValue) {
        return org.soutalab.facet.core.DebugProps.parse(directValue != null ? directValue : probeValue, true);
    }

    /** Angelica's base range for a dropped item, in blocks. */
    private static final double FACET_BASE_BLOCKS = facet$droppedItemRangeBlocks(
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.droppedItemRangeBlocks"));
    /** Items drawn per tick before the range starts shrinking; Angelica's hard ceiling is 2048 items. */
    private static final int FACET_SOFT_CAP = facet$droppedItemRangeSoftCap(
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.droppedItemRangeSoftCap"));

    /**
     * Pure parse for {@link #FACET_BASE_BLOCKS}: plain ASCII decimal above
     * zero (fraction/exponent kept), else the 32-block default. Bare
     * {@code Double.parseDouble} in the static initialiser threw on a garbled
     * knob during class load - even with the kill switch off - and landed
     * {@code NaN} (hides every dropped item), {@code Infinity} (defeats the
     * shrink), negatives (sign erased by {@code cap * cap}) and hex-float /
     * {@code d}-suffix / control-padded spellings as canonical ranges. Pure;
     * {@code @Unique} and private per the mixin visibility contract.
     */
    @Unique
    private static double facet$droppedItemRangeBlocks(String value) {
        if (value == null) {
            return 32.0;
        }
        String token = facet$asciiTrim(value);
        if (!token.matches("[0-9]+(\\.[0-9]*)?([eE][+-]?[0-9]+)?|\\.[0-9]+([eE][+-]?[0-9]+)?")) {
            return 32.0;
        }
        double parsed = Double.parseDouble(token);
        return Double.isFinite(parsed) && parsed > 0 ? parsed : 32.0;
    }

    /**
     * Pure parse for {@link #FACET_SOFT_CAP}: plain ASCII digits above zero,
     * else the 256 default. Bare {@code Integer.parseInt} threw on a garbled
     * or overflowing knob during class load, landed plus-signed/Unicode-digit
     * spellings as canonical, and a zero/negative cap broke the shrink math
     * (immediate floor, or {@code sqrt} of a negative making the cap
     * {@code NaN} and hiding every dropped item).
     */
    @Unique
    private static int facet$droppedItemRangeSoftCap(String value) {
        if (value == null) {
            return 256;
        }
        String token = facet$asciiTrim(value);
        if (!token.matches("[0-9]+")) {
            return 256;
        }
        try {
            int parsed = Integer.parseInt(token);
            return parsed > 0 ? parsed : 256;
        } catch (NumberFormatException overflow) {
            return 256;
        }
    }

    // Probe whitespace is ASCII: String.trim/Double.parseDouble also strip
    // control pads, landing a control-padded knob as canonical.
    @Unique
    private static String facet$asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && " \t\n\u000b\f\r".indexOf(value.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && " \t\n\u000b\f\r".indexOf(value.charAt(end - 1)) >= 0) {
            end--;
        }
        return value.substring(start, end);
    }

    /** Floor the shrink never goes below - nearer items keep drawing even in a flood. */
    private static final double FACET_MIN_BLOCKS = 4.0;

    /** The tick the running count belongs to; a stale tick resets it. */
    private static long facet$rangeTick = Long.MIN_VALUE;
    /** Items this tick that were already allowed to draw. */
    private static int facet$visibleItems;

    @Inject(method = "func_70112_a", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$itemRenderRange(double distance, CallbackInfoReturnable<Boolean> info) {
        Entity self = (Entity) (Object) this;
        if (!FACET_RANGE || !(self instanceof EntityItem)) {
            return;
        }
        World world = self.world;
        if (world != null && world.getTotalWorldTime() != facet$rangeTick) {
            facet$rangeTick = world.getTotalWorldTime();
            facet$visibleItems = 0;
        }
        double cap = FACET_BASE_BLOCKS;
        if (facet$visibleItems >= FACET_SOFT_CAP) {
            // Over the cap: shrink so the whole set stays near-bounded - sqrt keeps the first few
            // hundred extra items still reachable instead of hard-cutting at the cap.
            cap = FACET_BASE_BLOCKS * Math.sqrt((double) FACET_SOFT_CAP / facet$visibleItems);
            if (cap < FACET_MIN_BLOCKS) cap = FACET_MIN_BLOCKS;
        }
        boolean visible = distance < cap * cap;
        if (visible) facet$visibleItems++;
        info.setReturnValue(visible);
    }
}
