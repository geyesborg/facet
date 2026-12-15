package org.soutalab.facet.forge.light;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.DynamicLightService;
import org.soutalab.facet.impl.FacetLightCache;

/**
 * The Minecraft-backed {@link DynamicLightService}: every frame it walks the loaded entities and
 * collects the ones that carry or emit light, with the level rules of VulkanMod-Next's gather
 * (LGPL-3.0-or-later; the mechanism and its constants, reimplemented here):
 * <ul>
 *   <li>a burning entity is a level-15 source;</li>
 *   <li>an ignited creeper is level 10;</li>
 *   <li>a dropped item is a source at its stack's light;</li>
 *   <li>a living entity is a source at the brighter of its two held stacks.</li>
 * </ul>
 * A stack's light is its block's own light value, so a modded glowing block works unlisted; the two
 * non-block items that glow in vanilla are named (lava bucket 15, blaze rod 10). Positions are
 * interpolated with the frame's render partial ticks and lifted to roughly the carrier's hands
 * (eye height &times; 0.75; a dropped item 0.2).
 * <p>
 * {@code -Dfacet.dynamicLights=false} turns the gather off entirely - the terrain then shades
 * exactly as vanilla does, which is also the A/B control the fixture proof leg uses. The same
 * switch governs the CPU mirror (item 430): the gather's surviving sources are kept as a
 * world-space snapshot that {@link FacetLightCache} raises entity, particle and held-item
 * brightness from, so an empty gather - disabled, or no world - mirrors nothing.
 */
public final class MinecraftDynamicLightService implements DynamicLightService {

    public static final MinecraftDynamicLightService INSTANCE = new MinecraftDynamicLightService();

    /**
     * Optional system-property override for A/B fixture legs ({@code -Dfacet.dynamicLights=true|false}).
     * When unset, defers to {@code FacetMod.options().lighting.enableDynamicLights} (default ON).
     */
    private static final String SYSTEM_OVERRIDE = System.getProperty("facet.dynamicLights");

    private static boolean isEnabled() {
        if (SYSTEM_OVERRIDE != null) {
            return DebugProps.parse(SYSTEM_OVERRIDE, false);
        }
        return org.soutalab.facet.FacetMod.options().lighting.enableDynamicLights;
    }

    private final DynamicLightAccumulator accumulator = new DynamicLightAccumulator();

    /**
     * The last gather's surviving sources in world space (xyz + level per source), with the world
     * they were gathered in. Written by {@link #gatherLights} on the client main thread and read
     * by {@link FacetLightCache} on the same thread; the world identity is part of the snapshot
     * so one world's sources can never raise another world's answers after a world switch.
     */
    private final float[] snapshot = new float[DynamicLightService.MAX_LIGHTS * 4];
    private int snapshotCount;
    private WorldClient snapshotWorld;

    // Gather/snapshot telemetry (item 430): the funnel's own counters can only see the combined-light
    // cache, so a leg that reads them cannot tell a gather that never ran from a snapshot the funnel
    // never matched. These counters split the ways snapshotSources can answer 0 - no gather yet, a
    // different world, a matching world with an empty snapshot - and whether gatherLights runs at all.
    // Written and read on the client main thread (the gather and the funnel both live there).
    private static long gatherCalls;
    private static long gatherDisabledReturns;
    private static long gatherNoWorldReturns;
    private static long gatherLastSources;
    private static long gatherMaxSources;
    private static long snapshotQueries;
    private static long snapshotNoSnapshot;
    private static long snapshotWorldMismatches;
    private static long snapshotEmpty;
    private static boolean gatherFirstPrinted;

    private MinecraftDynamicLightService() {
    }

    /**
     * Copies the last gather's world-space sources into {@code out} and returns how many there
     * are - or 0 when the snapshot belongs to a different world than {@code world} (or to no
     * gather at all), so a stale snapshot raises nothing.
     */
    public static int snapshotSources(World world, float[] out) {
        MinecraftDynamicLightService service = INSTANCE;
        snapshotQueries++;
        if (service.snapshotWorld == null) {
            snapshotNoSnapshot++;
            return 0;
        }
        if (service.snapshotWorld != world) {
            snapshotWorldMismatches++;
            return 0;
        }
        if (service.snapshotCount == 0) {
            snapshotEmpty++;
            return 0;
        }
        System.arraycopy(service.snapshot, 0, out, 0, service.snapshotCount * 4);
        return service.snapshotCount;
    }

    /** {@return a compact summary of gather and snapshot traffic for diagnostics (item 430)}. */
    public static String diagnosticSummary() {
        return "gatherCalls=" + gatherCalls + " gatherDisabled=" + gatherDisabledReturns
                + " gatherNoWorld=" + gatherNoWorldReturns + " gatherLast=" + gatherLastSources
                + " gatherMax=" + gatherMaxSources + " snapshotQueries=" + snapshotQueries
                + " snapshotNoSnapshot=" + snapshotNoSnapshot
                + " snapshotMismatch=" + snapshotWorldMismatches + " snapshotEmpty=" + snapshotEmpty;
    }

    /**
     * Drops the snapshot at a world boundary. The snapshot's world identity already keeps stale
     * sources from raising another world's lighting, but the identity itself is a strong reference;
     * clearing it here keeps an unloaded client world from being pinned until the next gather.
     */
    public static void clearWorldSnapshot() {
        INSTANCE.clearSnapshot();
    }

    private void clearSnapshot() {
        this.snapshotCount = 0;
        this.snapshotWorld = null;
    }

    @Override
    public int gatherLights(float[] out, double cameraX, double cameraY, double cameraZ) {
        gatherCalls++;
        if (!isEnabled()) {
            gatherDisabledReturns++;
            clearSnapshot();
            return 0;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        WorldClient world = minecraft.world;
        if (world == null) {
            gatherNoWorldReturns++;
            clearSnapshot();
            return 0;
        }
        float partialTicks = minecraft.getRenderPartialTicks();
        DynamicLightPolicy policy = currentPolicy();
        // Issue #1752, group 1: the reach follows the render distance, capped at what the
        // light grid covers; the accumulator applies the same volume test and fades levels
        // out at its edge.
        double radius = DynamicLightService.gatherRadiusForRenderDistance(
                minecraft.gameSettings.renderDistanceChunks);
        this.accumulator.begin(cameraX, cameraY, cameraZ, radius);
        for (Entity entity : world.loadedEntityList) {
            double x = entity.prevPosX + (entity.posX - entity.prevPosX) * partialTicks;
            double y = entity.prevPosY + (entity.posY - entity.prevPosY) * partialTicks;
            double z = entity.prevPosZ + (entity.posZ - entity.prevPosZ) * partialTicks;
            double lift = entity instanceof EntityItem ? 0.2D : entity.getEyeHeight() * 0.75D;
            // The accumulator drops out-of-radius sources on the same interpolated,
            // lifted position, so the radius test runs first and the light-level
            // descent (held stacks, block lookups) only runs for entities that can
            // actually contribute. lightLevel is a pure read, so reordering the two
            // tests changes nothing the accumulator sees.
            double dx = x - cameraX;
            double dy = y + lift - cameraY;
            double dz = z - cameraZ;
            if (!DynamicLightService.withinGatherRange(dx, dy, dz, radius)) {
                continue;
            }
            int level = lightLevel(entity, policy, minecraft.player);
            if (level <= 0) {
                continue;
            }
            this.accumulator.offer(x, y + lift, z, (float) level);
        }
        int count = this.accumulator.finish(out);
        this.snapshotCount = this.accumulator.copyWorldSources(this.snapshot);
        this.snapshotWorld = world;
        gatherLastSources = count;
        if (count > gatherMaxSources) {
            gatherMaxSources = count;
        }
        if (count > 0 && !gatherFirstPrinted) {
            gatherFirstPrinted = true;
            // In-run, once: a leg reads this without depending on shutdown-time log capture.
            System.out.println("[Facet] FACET_GATHER_FIRST count=" + count
                    + " snapshot=" + this.snapshotCount);
        }
        return count;
    }

    // The group-3 policy cache: the gather runs every frame, and re-parsing the
    // modpack override lists per frame would tax the frame for a config file's
    // sake. The cache key is the toggle set plus the two lists themselves
    // (List.equals is content equality), so a settings edit rebuilds the policy
    // on the next gather and nothing else does. Gather-thread only, like the
    // rest of this service's state.
    private DynamicLightPolicy cachedPolicy;
    private int cachedPolicyKey;

    private DynamicLightPolicy currentPolicy() {
        org.soutalab.facet.forge.ui.FacetConfig.LightingSettings lighting =
                org.soutalab.facet.FacetMod.options().lighting;
        int key = java.util.Objects.hash(lighting.dynamicLightOwnHand, lighting.dynamicLightOtherPlayers,
                lighting.dynamicLightDroppedItems, lighting.dynamicLightMobs, lighting.dynamicLightBurning,
                lighting.dynamicLightItemOverrides, lighting.dynamicLightEntityOverrides);
        if (this.cachedPolicy == null || key != this.cachedPolicyKey) {
            this.cachedPolicy = DynamicLightPolicy.of(lighting.dynamicLightOwnHand,
                    lighting.dynamicLightOtherPlayers, lighting.dynamicLightDroppedItems,
                    lighting.dynamicLightMobs, lighting.dynamicLightBurning,
                    lighting.dynamicLightItemOverrides, lighting.dynamicLightEntityOverrides);
            this.cachedPolicyKey = key;
        }
        return this.cachedPolicy;
    }

    /** The group-3 category an entity's sources belong to. */
    static DynamicLightPolicy.Category categoryOf(Entity entity, Entity localPlayer) {
        if (entity instanceof EntityItem) {
            return DynamicLightPolicy.Category.DROPPED_ITEMS;
        }
        if (localPlayer != null && entity == localPlayer) {
            return DynamicLightPolicy.Category.OWN_HAND;
        }
        if (entity instanceof EntityPlayer) {
            return DynamicLightPolicy.Category.OTHER_PLAYERS;
        }
        return DynamicLightPolicy.Category.MOBS;
    }

    /** {@return the light level a single entity contributes as a source, or 0 when it is not one}. */
    static int lightLevel(Entity entity) {
        return lightLevel(entity, DynamicLightPolicy.allEnabled(), null);
    }

    /**
     * The group-3 form of {@link #lightLevel(Entity)}: a burning entity is a
     * source only while the burning category is on (it may still glow through
     * another rule when it is off), a modpack entity override wins over the
     * built-in rules for its entity, and every remaining rule is gated by the
     * entity's category toggle.
     */
    static int lightLevel(Entity entity, DynamicLightPolicy policy, Entity localPlayer) {
        if (entity.isBurning() && policy.isEnabled(DynamicLightPolicy.Category.BURNING)) {
            return 15;
        }
        DynamicLightPolicy.Category category = categoryOf(entity, localPlayer);
        int override = policy.entityOverride(entityKey(entity));
        if (override >= 0) {
            return policy.isEnabled(category) ? override : 0;
        }
        if (!policy.isEnabled(category)) {
            return 0;
        }
        if (entity instanceof EntityCreeper && ((EntityCreeper) entity).hasIgnited()) {
            return 10;
        }
        if (entity instanceof EntityItem) {
            return stackLight(((EntityItem) entity).getItem(), policy);
        }
        if (entity instanceof EntityLivingBase) {
            EntityLivingBase living = (EntityLivingBase) entity;
            return Math.max(stackLight(living.getHeldItemMainhand(), policy),
                    stackLight(living.getHeldItemOffhand(), policy));
        }
        return 0;
    }

    /** The registry name an entity override names, or its class name when it has none. */
    static String entityKey(Entity entity) {
        net.minecraft.util.ResourceLocation key = EntityList.getKey(entity);
        if (key == null) {
            return entity.getClass().getSimpleName();
        }
        return key.toString();
    }

    /** {@return the light level of a held or dropped stack, from its block where it has one}. */
    public static int stackLight(ItemStack stack) {
        return stackLight(stack, DynamicLightPolicy.allEnabled());
    }

    /**
     * The group-3 form of {@link #stackLight(ItemStack)}: a modpack item
     * override (meta-specific first, then item-wide) wins over the built-in
     * rules, so a pack can both add glowing items and suppress built-in ones.
     */
    public static int stackLight(ItemStack stack, DynamicLightPolicy policy) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        Item item = stack.getItem();
        if (item.getRegistryName() != null) {
            int override = policy.itemOverride(item.getRegistryName().toString(), stack.getMetadata());
            if (override >= 0) {
                return override;
            }
        }
        if (item == Items.LAVA_BUCKET) {
            return 15;
        }
        if (item == Items.BLAZE_ROD) {
            return 10;
        }
        Block block = Block.getBlockFromItem(item);
        if (block == null || block == Blocks.AIR) {
            return 0;
        }
        return block.getDefaultState().getLightValue();
    }
}
