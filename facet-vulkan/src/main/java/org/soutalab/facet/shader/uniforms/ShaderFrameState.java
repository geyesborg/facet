/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 * Pure Java frame-state snapshot supplying built-in shader pack uniforms with zero GLSM or
 * Minecraft class dependencies inside :facet-vulkan.
 */
package org.soutalab.facet.shader.uniforms;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector2i;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/**
 * Mutable per-frame state container populated by the host (Forge/Minecraft side in S5-b) or by
 * tests, and consumed by {@link Std140UniformPacker} to fill the single std140 pack uniform block
 * once per frame.
 */
public final class ShaderFrameState {

    public int viewWidth = 1280;
    public int viewHeight = 720;

    /**
     * The block atlas's pixel extent - the terrain atlas the frame's terrain
     * pass samples (the game's block TextureMap, mirrored into Vulkan at
     * exactly this size) - filled by the host feeder each frame from the
     * atlas's own recorded allocation. Zero while no atlas allocation is known
     * (before the first stitch, or in a driver that runs no feeder): the packs'
     * {@code atlasSize} then reads (0, 0), the defined no-atlas value.
     */
    public int atlasWidth = 0;
    public int atlasHeight = 0;

    public long worldTime = 6000L;
    public int worldDay = 0;
    public int moonPhase = 0;
    /**
     * The smoothed day time in ticks, in [0, 24000): the value the packs'
     * {@code worldTimeSmooth} uniform reads (Euphoria S2 supply, 2026-12-16).
     * The feeder eases it toward the live day time along the shortest circular
     * path (see {@link #smoothDayTimeTicks}), so a {@code /time set} jump or the
     * midnight wrap does not snap the packs' time-of-day derivations the way
     * the raw {@code worldTime % 24000} does. NaN until the feeder's first fill;
     * the pack writers fall back to the raw day time while it is NaN, so a
     * state no feeder ever touched still supplies the unsmoothed value.
     */
    public float worldTimeSmooth = Float.NaN;
    /**
     * The smoothed total world age in ticks: the packs' {@code worldAgeSmooth}
     * uniform (Euphoria S2 supply, 2026-12-16). Eased toward
     * {@code worldTime + partialTicks} by {@link #smoothAgeTicks} with no wrap;
     * a discontinuity larger than a full day (a world switch, a large
     * {@code /time add}) snaps instead of easing across the gap. NaN until the
     * feeder's first fill, with the same raw-value fallback as
     * {@link #worldTimeSmooth}.
     */
    public float worldAgeSmooth = Float.NaN;

    /** Ticks in one Minecraft day; the wrap of the day-time cycle. */
    public static final double DAY_TICKS = 24000.0;
    /**
     * The smoothing rate of the two smooth time supplies, per second: the
     * eased value closes {@code 1 - exp(-rate * dt)} of the remaining gap per
     * frame, a time constant of about a third of a second, so a time jump
     * settles in roughly a second without a visible snap.
     */
    public static final double SMOOTH_TIME_RATE_PER_SECOND = 3.0;

    /** The day time in [0, 24000): a negative world time wraps, as the smooth step wraps its target. */
    public int worldTimeOfDay() {
        return (int) Math.floorMod(worldTime, 24000L);
    }

    /** The day time the {@code worldTimeSmooth} writer supplies: the eased value, or the raw day time while unfilled. */
    public float worldTimeSmoothOrRaw() {
        return Float.isNaN(worldTimeSmooth) ? (float) worldTimeOfDay() : worldTimeSmooth;
    }

    /** The world age the {@code worldAgeSmooth} writer supplies: the eased value, or the raw total time while unfilled. */
    public float worldAgeSmoothOrRaw() {
        return Float.isNaN(worldAgeSmooth) ? (float) worldTime : worldAgeSmooth;
    }

    /**
     * One smoothing step of the day time toward {@code targetTicks} (any real
     * tick count; it is wrapped into the day first), along the shortest
     * circular path: from 23990 toward 10 the value advances through the
     * midnight wrap instead of sweeping backwards across the whole day. A NaN
     * current value (never filled) or a non-positive dt snaps to the target.
     */
    public static float smoothDayTimeTicks(float current, double targetTicks, float dtSeconds) {
        if (!Double.isFinite(targetTicks)) {
            return Float.isFinite(current) ? current : 0.0f;
        }
        double target = ((targetTicks % DAY_TICKS) + DAY_TICKS) % DAY_TICKS;
        // !(dt > 0) also catches a NaN dt, which dt <= 0 let through to a
        // NaN smoothing alpha and a NaN result outside [0, 24000); a
        // non-finite current (not only NaN) snaps the same way.
        if (!Float.isFinite(current) || !(dtSeconds > 0.0f)) {
            return (float) target;
        }
        double diff = target - current;
        diff -= DAY_TICKS * Math.floor(diff / DAY_TICKS + 0.5);
        double next = current + diff * smoothingAlpha(dtSeconds);
        return (float) (((next % DAY_TICKS) + DAY_TICKS) % DAY_TICKS);
    }

    /**
     * One smoothing step of the total world age toward {@code targetTicks},
     * with no wrap. A gap larger than a full day is a discontinuity (a world
     * switch or a large time jump), not a passage of time, and snaps.
     */
    public static float smoothAgeTicks(float current, double targetTicks, float dtSeconds) {
        if (!Double.isFinite(targetTicks)) {
            return Float.isFinite(current) ? current : 0.0f;
        }
        if (!Float.isFinite(current) || !(dtSeconds > 0.0f)) {
            return (float) targetTicks;
        }
        double diff = targetTicks - current;
        if (Math.abs(diff) > DAY_TICKS) {
            return (float) targetTicks;
        }
        return (float) (current + diff * smoothingAlpha(dtSeconds));
    }

    private static double smoothingAlpha(float dtSeconds) {
        return 1.0 - Math.exp(-SMOOTH_TIME_RATE_PER_SECOND * dtSeconds);
    }
    /**
     * Numeric Minecraft dimension id of the live world (0 = overworld, -1 = nether, 1 = end,
     * modded ids). Not a pack uniform; carried so frame-level caches (e.g. S-4 shadow map
     * reuse) invalidate even across dimensions that share the same shaderpack folder.
     */
    public int dimensionId = 0;
    public float sunAngle = 0.25f;
    public float shadowAngle = 0.25f;
    public float skyAngle = 0.25f;

    /**
     * The frame's raw celestial angle exactly as the world reported it (0 at
     * noon, 0.5 at midnight), carried beside the pack scalar angles above.
     * Those run a quarter cycle ahead of the game angle (the packs' time
     * derivations read 0.25 at noon); the host-side shadow camera
     * construction contracts on this raw angle instead - the same angle the
     * feeder built the shader-side shadow matrices from. Not a pack uniform:
     * no member of the pack uniform block reads it. Zero - noon, the mate of
     * sunAngle's 0.25 default - until the feeder reads a frame.
     */
    public float celestialAngle = 0.0f;

    public float frameTime = 1.0f / 60.0f;
    public float frameTimeCounter = 0.0f;
    public int frameCounter = 0;

    public float rainStrength = 0.0f;
    public float wetness = 0.0f;
    public float thunderStrength = 0.0f;

    public int isEyeInWater = 0;
    public int eyeBrightnessBlock = 0;
    public int eyeBrightnessSky = 240;
    public float eyeBrightnessSmoothBlock = 0.0f;
    public float eyeBrightnessSmoothSky = 240.0f;
    public float centerDepthSmooth = 0.5f;

    public float nightVision = 0.0f;
    public float blindness = 0.0f;
    public float darknessFactor = 0.0f;
    public float darknessLightFactor = 0.0f;
    public float screenBrightness = 0.5f;

    public float nearPlane = 0.05f;
    public float farPlane = 192.0f;

    /**
     * The active pack's sun path rotation in degrees (its {@code sunPathRotation}
     * directive), refreshed by the host access seat each frame the pack is active.
     * The feeder tilts the celestial vectors and the shadow camera by it. Zero -
     * the directive's own default - while no pack supplies one.
     */
    public float sunPathRotation = 0.0f;

    /**
     * The active pack's shadow map extent in blocks (its shadow directives'
     * distance), refreshed by the host access seat each frame the pack is active;
     * the feeder builds the shadow camera pair and the environment's shadow pose
     * and frustum from it. 160 - the pre-directive hardcoded extent - while no
     * pack supplies one.
     */
    public float shadowDistance = 160.0f;

    /**
     * The active pack's shadow camera field of view in degrees (its
     * {@code shadow.fov} directive), refreshed by the host access seat with
     * {@link #shadowDistance}. {@code null} - the directive's own unset value -
     * keeps the orthographic shadow camera; a value switches the feeder's
     * shadow projection to a perspective one with a square aspect.
     */
    public Float shadowFov = null;

    /**
     * The active pack's shadow camera near plane (its {@code shadow.nearPlane}
     * directive), refreshed with {@link #shadowDistance}. 0.05 - the directive's
     * own default - while no pack supplies one.
     */
    public float shadowNearPlane = 0.05f;

    /**
     * The active pack's shadow camera far plane (its {@code shadow.farPlane}
     * directive), refreshed with {@link #shadowDistance}. 256 - the directive's
     * own default - while no pack supplies one. (The pre-directive feeder built
     * the far plane as twice the shadow distance; the directive form replaces
     * that approximation.)
     */
    public float shadowFarPlane = 256.0f;

    /**
     * The active pack's shadow texel snapping interval in blocks (its
     * {@code shadowIntervalSize} directive), refreshed with
     * {@link #shadowDistance}. The feeder snaps the shadow camera centre to
     * this grid in shadow view space so the shadow map does not swim as the
     * camera moves. 2.0 - the directive's own default - while no pack supplies
     * one; a non-positive value disables snapping.
     */
    public float shadowIntervalSize = 2.0f;

    /**
     * The Y the current dimension's own cloud plane renders at - the value
     * the packs' {@code cloudHeight} reads as the base of their volumetric
     * cloud slab - filled by the host feeder each frame from the world
     * provider's cloud height. 128 - the surface provider's own value in
     * this game - while no feeder has read a frame.
     */
    public float cloudHeight = 128.0f;

    public final Vector3d cameraPosition = new Vector3d(0.0, 64.0, 0.0);
    public final Vector3d previousCameraPosition = new Vector3d(0.0, 64.0, 0.0);
    public final Vector3f skyColor = new Vector3f(0.47f, 0.65f, 1.0f);
    public final Vector3f fogColor = new Vector3f(0.75f, 0.85f, 1.0f);
    public float fogDensity = 0.0f;
    public float fogStart = 144.0f;
    public float fogEnd = 192.0f;
    /**
     * The host's GL fog mode as the packs declare it ({@code uniform int fogMode}):
     * the GL constant itself - GL_LINEAR 9729, GL_EXP 2048 or GL_EXP2 2049 - read
     * by the feeder from the live GL state after the host's fog setup (hunt H1-09;
     * until this field carried the value, the name fell to the harvest's zero
     * writer). GL_EXP is GL's own initial fog mode, so it is the honest value
     * until a feeder reads a frame.
     */
    public int fogMode = 2048;
    public int fogShape = 0;
    /**
     * The alpha of the frame's fog colour (the fourth component of the host's
     * GL_FOG_COLOR): the transformer-injected {@code iris_FogColor} is a vec4,
     * and its alpha is this value, not a constant - a host that fades its fog
     * colour's alpha (dimension transitions do) must reach the packs. One -
     * opaque fog - until the feeder reads a frame.
     */
    public float fogColorAlpha = 1.0f;

    /**
     * The frame's colour modulator (the transformer-injected
     * {@code iris_ColorModulator}): the host's current colour for a draw that
     * carries no vertex colour of its own. White - the GL initial colour -
     * at frame level; the Lane 2 windows patch the captured per-draw colour
     * over it for each entity-side draw.
     */
    public final Vector4f colorModulator = new Vector4f(1.0f, 1.0f, 1.0f, 1.0f);

    /**
     * The render stage ordinal (the packs' {@code renderStage}, valued by the
     * MC_RENDER_STAGE_* defines) of the draw the frame block is being written
     * for. Zero (NONE) at frame level: terrain programs bake their stage as a
     * compile-time constant per pass kind, and the Lane 2 windows patch the
     * captured input's stage over this value per draw, so the field is the
     * fallback a stage-less consumer reads, never a terrain value.
     */
    public int renderStage = 0;

    public final Matrix4f gbufferModelView = new Matrix4f().identity();
    public final Matrix4f gbufferModelViewInverse = new Matrix4f().identity();
    public final Matrix4f gbufferPreviousModelView = new Matrix4f().identity();
    public final Matrix4f gbufferProjection = new Matrix4f().identity();
    public final Matrix4f gbufferProjectionInverse = new Matrix4f().identity();
    public final Matrix4f gbufferPreviousProjection = new Matrix4f().identity();
    public final Matrix4f shadowModelView = new Matrix4f().identity();
    public final Matrix4f shadowModelViewInverse = new Matrix4f().identity();
    public final Matrix4f shadowProjection = new Matrix4f().identity();
    public final Matrix4f shadowProjectionInverse = new Matrix4f().identity();

    public final Vector3f sunPosition = new Vector3f(0.0f, 100.0f, 0.0f);
    public final Vector3f moonPosition = new Vector3f(0.0f, -100.0f, 0.0f);
    public final Vector3f shadowLightPosition = new Vector3f(0.0f, 100.0f, 0.0f);
    public final Vector3f upPosition = new Vector3f(0.0f, 100.0f, 0.0f);

    /**
     * The player-space position of a lightning bolt currently being rendered
     * (the packs' {@code lightningBoltPosition}): xyz is the bolt's world
     * position relative to this frame's camera position - the same player
     * space the packs reconstruct world positions in - and w is 1 while a
     * bolt is being rendered. All zero while no bolt renders, the value the
     * packs test against. Filled by the host feeder each frame from the
     * world's live lightning entities.
     */
    public final Vector4f lightningBoltPosition = new Vector4f(0.0f, 0.0f, 0.0f, 0.0f);

    /**
     * The stareval {@code BIOME_*} constants of the host's biome registry:
     * define name ({@code BIOME_<registry path, upper case>}) to the biome's
     * registry id - the same id the {@code biome} uniform carries - built
     * once by the host feeder from the registry itself and registered by the
     * packer as constant stareval inputs, so a pack's custom uniform can
     * compare {@code biome == BIOME_PLAINS} the way it does under Iris.
     * Empty until the feeder's first fill (and in drivers that run no
     * feeder): no BIOME_* constants are registered then.
     */
    public final java.util.Map<String, Integer> biomeIdsByDefine =
            new java.util.LinkedHashMap<>();

    /**
     * The weather feed's per-frame parameters (the weather contract's iris_WeatherParams0..3),
     * filled by the host feeder each frame; the executor's weather feed writes the same values
     * into the frame's uniform slot. Component layout: params0 = translate.xyz + inverse
     * radius; params1 = cameraFrac.xz + partialTicks + age; params2 = vanilla tick (mod 1024)
     * + provider tick (mod 1024) + rain strength + provider age; params3 = provider inverse
     * radius in x (yzw reserved, zero).
     */
    public final Vector4f weatherParams0 = new Vector4f();
    public final Vector4f weatherParams1 = new Vector4f();
    public final Vector4f weatherParams2 = new Vector4f();
    public final Vector4f weatherParams3 = new Vector4f();

    public int heldItemId = -1;
    public int heldBlockLightValue = 0;
    public int heldItemId2 = -1;
    public int heldBlockLightValue2 = 0;
    public int entityId = -1;
    public int blockEntityId = -1;
    public int currentRenderedItemId = -1;
    public final Vector4f entityColor = new Vector4f(0.0f, 0.0f, 0.0f, 0.0f);

    public int biomeId = 1;
    public int biomeCategory = 0;
    public int biomePrecipitation = 1;
    public float biomeTemperature = 0.8f;
    public float biomeRainfall = 0.4f;

    public boolean hideGUI = false;
    public boolean firstPersonCamera = true;
    public boolean isSneaking = false;
    public boolean isSprinting = false;
    public boolean isOnGround = true;
    /**
     * Whether the player is actively flying (creative flight, elytra flight, or spectator).
     * Not a pack uniform; carried so the S-4 shadow map reuse controller can apply the
     * fly-mode reuse policy ({@code maxReuseFrames = 2}).
     */
    /**
     * Normalized armor the player has equipped (the packs' Iris-exclusive
     * {@code currentPlayerArmor}): {@code getTotalArmorValue()/50}, filled by
     * the host feeder per tick-side fill; 0 until a feed or with no armor.
     */
    public float currentPlayerArmor = 0.0f;

    /**
     * Denominator of the armor gauge (the packs' {@code maxPlayerArmor}):
     * 1.12.2 armor caps at 20 points but Iris fixes the gauge at 50 (the
     * maximum getArmorValue can report), so the pair reads
     * {@code currentPlayerArmor = armorValue/maxPlayerArmor}.
     */
    public float maxPlayerArmor = 50.0f;
     /**
     * The device's wall-clock date and time as the Iris-exclusive packs read
     * them: {@code currentDate} = (year, month, day-of-month),
     * {@code currentTime} = (hour, minute, second),
     * {@code currentYearTime} = (seconds elapsed in the year, seconds
     * remaining in the year) - the same components IrisTimeUniforms composes
     * from LocalDateTime. Filled by the host feeder per frame; all zeros
     * until the first fill.
     */
    public final Vector3i currentDate = new Vector3i();
    public final Vector3i currentTime = new Vector3i();
    public final Vector2i currentYearTime = new Vector2i();
    /**
     * The alpha-test reference value the host's fixed-function state carries
     * (the packs' {@code alphaTestRef}): the recommended discard threshold,
     * filled by the host feeder each frame from the lane-2 state mirror's
     * alpha reference. 0 until a feed.
     */
    public float alphaTestRef = 0.0f;
    /**
     * The Iris-exclusive outlined-block pair: {@code currentSelectedBlockId}
     * is the crosshair target's id resolved through the active pack's
     * block.properties (0 when nothing is targeted or the block is
     * unmapped); {@code currentSelectedBlockPos} is the target block center
     * in player space (all -256 with no target, per Iris). Filled by the
     * host feeder each frame.
     */
    public int currentSelectedBlockId = 0;
    public final Vector3f currentSelectedBlockPos = new Vector3f(-256.0f, -256.0f, -256.0f);

    public boolean isFlying = false;
    /**
     * Whether the player is gliding with an elytra (the packs' Iris-exclusive
     * {@code isElytraFlying}), filled by the host feeder each frame from the
     * player's {@code isElytraFlying}. 1.12.2 has no vanilla elytra by
     * default but modded packs (and Forge's own backport hooks) fly through
     * the same entity flag.
     */
    public boolean isElytraFlying = false;
    public boolean isSpectator = false;
    public boolean isHurt = false;
    public boolean isInvisible = false;
    public boolean isBurning = false;

    /**
     * Whether the player's main hand is the right hand (the packs'
     * {@code isRightHanded}), filled by the host feeder each frame from the
     * game settings' main hand (R-218). True - the game's own default main
     * hand - until a feeder reads a frame.
     */
    public boolean isRightHanded = true;

    /**
     * The player entity's own look direction (the packs'
     * {@code playerLookVector}), filled by the host feeder each frame from
     * the player's look vector (R-218). NOT the camera forward: the two
     * coincide only in first person, and the camera vector must not be
     * substituted. (0, 0, -1) - the game's north-facing spawn look - until
     * a feeder reads a frame; the feeder keeps the last value while no
     * player exists.
     */
    public final Vector3f playerLookVector = new Vector3f(0.0f, 0.0f, -1.0f);
    public float playerMood = 0.0f;
    public float currentPlayerHealth = 1.0f;
    public float maxPlayerHealth = 20.0f;
    public float currentPlayerHunger = 1.0f;
    public float maxPlayerHunger = 20.0f;
    public float currentPlayerAir = 1.0f;
    public float maxPlayerAir = 300.0f;

    /**
     * Returns a deep copy frozen at this frame boundary: every scalar is copied by value and
     * every vector, matrix and the biome define map is copied into fresh storage owned by the
     * copy, so later mutation of this live instance (the next frame's feeder fill, the shadow
     * rebase swap, the centre-depth smoothing write) never leaks into the copy. Stage 1
     * pipelining carries this copy on the worker packet so the pack worker reads only its own
     * frame's state while the main thread already fills the next frame.
     */
    /**
     * Copies every field of this state into {@code target}, reusing the target's own
     * vector, matrix and map storage: no new storage is allocated, and the target's biome
     * define map is cleared first so no stale entry from a previous copy carries over.
     * The packet path ({@code ShaderPackRuntime}) copies the live state into a per-slot
     * frozen instance it already owns instead of paying {@link #deepCopy()}'s fresh
     * instance (26 JOML objects plus the map) every frame.
     */
    public void copyInto(ShaderFrameState target) {
        target.viewWidth = viewWidth; target.viewHeight = viewHeight;
        target.atlasWidth = atlasWidth; target.atlasHeight = atlasHeight;
        target.worldTime = worldTime; target.worldDay = worldDay; target.moonPhase = moonPhase;
        target.worldTimeSmooth = worldTimeSmooth; target.worldAgeSmooth = worldAgeSmooth;
        target.dimensionId = dimensionId;
        target.sunAngle = sunAngle; target.shadowAngle = shadowAngle; target.skyAngle = skyAngle;
        target.celestialAngle = celestialAngle;
        target.frameTime = frameTime; target.frameTimeCounter = frameTimeCounter; target.frameCounter = frameCounter;
        target.rainStrength = rainStrength; target.wetness = wetness; target.thunderStrength = thunderStrength;
        target.isEyeInWater = isEyeInWater; target.eyeBrightnessBlock = eyeBrightnessBlock;
        target.eyeBrightnessSky = eyeBrightnessSky;
        target.eyeBrightnessSmoothBlock = eyeBrightnessSmoothBlock;
        target.eyeBrightnessSmoothSky = eyeBrightnessSmoothSky;
        target.centerDepthSmooth = centerDepthSmooth;
        target.nightVision = nightVision; target.blindness = blindness;
        target.darknessFactor = darknessFactor; target.darknessLightFactor = darknessLightFactor;
        target.screenBrightness = screenBrightness;
        target.nearPlane = nearPlane; target.farPlane = farPlane;
        target.sunPathRotation = sunPathRotation; target.shadowDistance = shadowDistance;
        target.shadowFov = shadowFov; target.shadowNearPlane = shadowNearPlane;
        target.shadowFarPlane = shadowFarPlane; target.shadowIntervalSize = shadowIntervalSize;
        target.cloudHeight = cloudHeight;
        target.cameraPosition.set(cameraPosition); target.previousCameraPosition.set(previousCameraPosition);
        target.skyColor.set(skyColor); target.fogColor.set(fogColor);
        target.fogDensity = fogDensity; target.fogStart = fogStart; target.fogEnd = fogEnd;
        target.fogMode = fogMode; target.fogShape = fogShape; target.fogColorAlpha = fogColorAlpha;
        target.colorModulator.set(colorModulator); target.renderStage = renderStage;
        target.gbufferModelView.set(gbufferModelView); target.gbufferModelViewInverse.set(gbufferModelViewInverse);
        target.gbufferPreviousModelView.set(gbufferPreviousModelView);
        target.gbufferProjection.set(gbufferProjection); target.gbufferProjectionInverse.set(gbufferProjectionInverse);
        target.gbufferPreviousProjection.set(gbufferPreviousProjection);
        target.shadowModelView.set(shadowModelView); target.shadowModelViewInverse.set(shadowModelViewInverse);
        target.shadowProjection.set(shadowProjection); target.shadowProjectionInverse.set(shadowProjectionInverse);
        target.sunPosition.set(sunPosition); target.moonPosition.set(moonPosition);
        target.shadowLightPosition.set(shadowLightPosition); target.upPosition.set(upPosition);
        target.lightningBoltPosition.set(lightningBoltPosition);
        target.biomeIdsByDefine.clear();
        target.biomeIdsByDefine.putAll(biomeIdsByDefine);
        target.weatherParams0.set(weatherParams0); target.weatherParams1.set(weatherParams1);
        target.weatherParams2.set(weatherParams2); target.weatherParams3.set(weatherParams3);
        target.heldItemId = heldItemId; target.heldBlockLightValue = heldBlockLightValue;
        target.heldItemId2 = heldItemId2; target.heldBlockLightValue2 = heldBlockLightValue2;
        target.entityId = entityId; target.blockEntityId = blockEntityId;
        target.currentRenderedItemId = currentRenderedItemId; target.entityColor.set(entityColor);
        target.biomeId = biomeId; target.biomeCategory = biomeCategory; target.biomePrecipitation = biomePrecipitation;
        target.biomeTemperature = biomeTemperature; target.biomeRainfall = biomeRainfall;
        target.hideGUI = hideGUI; target.firstPersonCamera = firstPersonCamera;
        target.isSneaking = isSneaking; target.isSprinting = isSprinting; target.isOnGround = isOnGround;
        target.alphaTestRef = alphaTestRef;
        target.currentSelectedBlockId = currentSelectedBlockId;
        target.currentSelectedBlockPos.set(currentSelectedBlockPos);
        target.isFlying = isFlying; target.isElytraFlying = isElytraFlying; target.isSpectator = isSpectator; target.isHurt = isHurt;
        target.isInvisible = isInvisible; target.isBurning = isBurning; target.isRightHanded = isRightHanded;
        target.playerLookVector.set(playerLookVector);
        target.playerMood = playerMood; target.currentPlayerHealth = currentPlayerHealth;
        target.maxPlayerHealth = maxPlayerHealth; target.currentPlayerHunger = currentPlayerHunger;
        target.maxPlayerHunger = maxPlayerHunger; target.currentPlayerAir = currentPlayerAir;
        target.maxPlayerAir = maxPlayerAir;
        target.currentPlayerArmor = currentPlayerArmor; target.maxPlayerArmor = maxPlayerArmor;
        target.currentDate.set(currentDate); target.currentTime.set(currentTime);
        target.currentYearTime.set(currentYearTime);
    }

    /** Copies {@code source} into this instance; see {@link #copyInto(ShaderFrameState)}. */
    public void copyFrom(ShaderFrameState source) {
        source.copyInto(this);
    }

    public ShaderFrameState deepCopy() {
        ShaderFrameState c = new ShaderFrameState();
        copyInto(c);
        return c;
    }

    public float aspectRatio() {
        return viewHeight > 0 ? (float) viewWidth / (float) viewHeight : 1.0f;
    }

    public Vector3dc cameraPosition() {
        return cameraPosition;
    }

    public Vector3dc previousCameraPosition() {
        return previousCameraPosition;
    }

    public Vector3fc skyColor() {
        return skyColor;
    }

    public Vector3fc fogColor() {
        return fogColor;
    }

    public Vector4fc entityColor() {
        return entityColor;
    }

    public Vector4fc colorModulator() {
        return colorModulator;
    }

    public Matrix4fc gbufferModelView() {
        return gbufferModelView;
    }

    public Matrix4fc gbufferModelViewInverse() {
        return gbufferModelViewInverse;
    }

    public Matrix4fc gbufferPreviousModelView() {
        return gbufferPreviousModelView;
    }

    public Matrix4fc gbufferProjection() {
        return gbufferProjection;
    }

    public Matrix4fc gbufferProjectionInverse() {
        return gbufferProjectionInverse;
    }

    public Matrix4fc gbufferPreviousProjection() {
        return gbufferPreviousProjection;
    }

    public Matrix4fc shadowModelView() {
        return shadowModelView;
    }

    public Matrix4fc shadowModelViewInverse() {
        return shadowModelViewInverse;
    }

    public Matrix4fc shadowProjection() {
        return shadowProjection;
    }

    public Matrix4fc shadowProjectionInverse() {
        return shadowProjectionInverse;
    }
}
