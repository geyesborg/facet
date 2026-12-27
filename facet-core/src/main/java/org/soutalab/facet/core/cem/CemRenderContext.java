package org.soutalab.facet.core.cem;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Per-entity evaluation context for G5 CEM expressions. Carries the exact 18 float and 14 bool
 * G5 render parameters plus {@code totalWorldTime}, injectable clock ({@code nowSeconds}), and
 * injectable random source ({@code randomSource}). Holds no global state references.
 *
 * <p>A context produced by {@link Builder#build()} is a value snapshot: later builder calls do
 * not touch it and it compares by value, as the former record did. The hot render path instead
 * reuses one context per render nesting depth through {@link Builder#buildReusable()}, whose
 * fields the builder rewrites in place. A reusable context is valid only for the synchronous
 * evaluation that owns it and must not be retained past that evaluation (issue #6821).</p>
 */
public final class CemRenderContext {

    private static final DoubleSupplier DEFAULT_RANDOM_SOURCE = Math::random;

    private float limbSwing;
    private float limbSpeed;
    private float age;
    private float headYaw;
    private float headPitch;
    private float scale;
    private float health;
    private float hurtTime;
    private float idleTime;
    private float maxHealth;
    private float moveForward;
    private float moveStrafing;
    private float partialTicks;
    private float posX;
    private float posY;
    private float posZ;
    private float revengeTime;
    private float swingProgress;
    private boolean isAlive;
    private boolean isBurning;
    private boolean isChild;
    private boolean isGlowing;
    private boolean isHurt;
    private boolean isInLava;
    private boolean isInWater;
    private boolean isInvisible;
    private boolean isOnGround;
    private boolean isRidden;
    private boolean isRiding;
    private boolean isSneaking;
    private boolean isSprinting;
    private boolean isWet;
    private long totalWorldTime;
    private double nowSeconds;
    private DoubleSupplier randomSource;

    public CemRenderContext(
            float limbSwing,
            float limbSpeed,
            float age,
            float headYaw,
            float headPitch,
            float scale,
            float health,
            float hurtTime,
            float idleTime,
            float maxHealth,
            float moveForward,
            float moveStrafing,
            float partialTicks,
            float posX,
            float posY,
            float posZ,
            float revengeTime,
            float swingProgress,
            boolean isAlive,
            boolean isBurning,
            boolean isChild,
            boolean isGlowing,
            boolean isHurt,
            boolean isInLava,
            boolean isInWater,
            boolean isInvisible,
            boolean isOnGround,
            boolean isRidden,
            boolean isRiding,
            boolean isSneaking,
            boolean isSprinting,
            boolean isWet,
            long totalWorldTime,
            double nowSeconds,
            DoubleSupplier randomSource) {
        this.limbSwing = limbSwing;
        this.limbSpeed = limbSpeed;
        this.age = age;
        this.headYaw = headYaw;
        this.headPitch = headPitch;
        this.scale = scale;
        this.health = health;
        this.hurtTime = hurtTime;
        this.idleTime = idleTime;
        this.maxHealth = maxHealth;
        this.moveForward = moveForward;
        this.moveStrafing = moveStrafing;
        this.partialTicks = partialTicks;
        this.posX = posX;
        this.posY = posY;
        this.posZ = posZ;
        this.revengeTime = revengeTime;
        this.swingProgress = swingProgress;
        this.isAlive = isAlive;
        this.isBurning = isBurning;
        this.isChild = isChild;
        this.isGlowing = isGlowing;
        this.isHurt = isHurt;
        this.isInLava = isInLava;
        this.isInWater = isInWater;
        this.isInvisible = isInvisible;
        this.isOnGround = isOnGround;
        this.isRidden = isRidden;
        this.isRiding = isRiding;
        this.isSneaking = isSneaking;
        this.isSprinting = isSprinting;
        this.isWet = isWet;
        this.totalWorldTime = totalWorldTime;
        this.nowSeconds = nowSeconds;
        this.randomSource = Objects.requireNonNull(randomSource, "randomSource");
    }

    private CemRenderContext() {
        resetDefaults();
    }

    /** Restores the builder-target defaults. */
    private void resetDefaults() {
        limbSwing = 0.0f;
        limbSpeed = 0.0f;
        age = 0.0f;
        headYaw = 0.0f;
        headPitch = 0.0f;
        scale = 0.0625f;
        health = 0.0f;
        hurtTime = 0.0f;
        idleTime = 0.0f;
        maxHealth = 0.0f;
        moveForward = 0.0f;
        moveStrafing = 0.0f;
        partialTicks = 0.0f;
        posX = 0.0f;
        posY = 0.0f;
        posZ = 0.0f;
        revengeTime = 0.0f;
        swingProgress = 0.0f;
        isAlive = true;
        isBurning = false;
        isChild = false;
        isGlowing = false;
        isHurt = false;
        isInLava = false;
        isInWater = false;
        isInvisible = false;
        isOnGround = false;
        isRidden = false;
        isRiding = false;
        isSneaking = false;
        isSprinting = false;
        isWet = false;
        totalWorldTime = 0L;
        nowSeconds = 0.0d;
        randomSource = DEFAULT_RANDOM_SOURCE;
    }

    public float limbSwing() { return limbSwing; }
    public float limbSpeed() { return limbSpeed; }
    public float age() { return age; }
    public float headYaw() { return headYaw; }
    public float headPitch() { return headPitch; }
    public float scale() { return scale; }
    public float health() { return health; }
    public float hurtTime() { return hurtTime; }
    public float idleTime() { return idleTime; }
    public float maxHealth() { return maxHealth; }
    public float moveForward() { return moveForward; }
    public float moveStrafing() { return moveStrafing; }
    public float partialTicks() { return partialTicks; }
    public float posX() { return posX; }
    public float posY() { return posY; }
    public float posZ() { return posZ; }
    public float revengeTime() { return revengeTime; }
    public float swingProgress() { return swingProgress; }
    public boolean isAlive() { return isAlive; }
    public boolean isBurning() { return isBurning; }
    public boolean isChild() { return isChild; }
    public boolean isGlowing() { return isGlowing; }
    public boolean isHurt() { return isHurt; }
    public boolean isInLava() { return isInLava; }
    public boolean isInWater() { return isInWater; }
    public boolean isInvisible() { return isInvisible; }
    public boolean isOnGround() { return isOnGround; }
    public boolean isRidden() { return isRidden; }
    public boolean isRiding() { return isRiding; }
    public boolean isSneaking() { return isSneaking; }
    public boolean isSprinting() { return isSprinting; }
    public boolean isWet() { return isWet; }
    public long totalWorldTime() { return totalWorldTime; }
    public double nowSeconds() { return nowSeconds; }
    public DoubleSupplier randomSource() { return randomSource; }

    /** G5 {@code time}: day time in ticks, {@code (totalWorldTime % 24000) + partialTicks}. */
    public float dayTime() {
        return (float) (Math.floorMod(totalWorldTime, 24000L) + partialTicks);
    }

    public float nextRandom() {
        return (float) randomSource.getAsDouble();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof CemRenderContext other)) {
            return false;
        }
        return Float.compare(limbSwing, other.limbSwing) == 0
                && Float.compare(limbSpeed, other.limbSpeed) == 0
                && Float.compare(age, other.age) == 0
                && Float.compare(headYaw, other.headYaw) == 0
                && Float.compare(headPitch, other.headPitch) == 0
                && Float.compare(scale, other.scale) == 0
                && Float.compare(health, other.health) == 0
                && Float.compare(hurtTime, other.hurtTime) == 0
                && Float.compare(idleTime, other.idleTime) == 0
                && Float.compare(maxHealth, other.maxHealth) == 0
                && Float.compare(moveForward, other.moveForward) == 0
                && Float.compare(moveStrafing, other.moveStrafing) == 0
                && Float.compare(partialTicks, other.partialTicks) == 0
                && Float.compare(posX, other.posX) == 0
                && Float.compare(posY, other.posY) == 0
                && Float.compare(posZ, other.posZ) == 0
                && Float.compare(revengeTime, other.revengeTime) == 0
                && Float.compare(swingProgress, other.swingProgress) == 0
                && isAlive == other.isAlive
                && isBurning == other.isBurning
                && isChild == other.isChild
                && isGlowing == other.isGlowing
                && isHurt == other.isHurt
                && isInLava == other.isInLava
                && isInWater == other.isInWater
                && isInvisible == other.isInvisible
                && isOnGround == other.isOnGround
                && isRidden == other.isRidden
                && isRiding == other.isRiding
                && isSneaking == other.isSneaking
                && isSprinting == other.isSprinting
                && isWet == other.isWet
                && totalWorldTime == other.totalWorldTime
                && Double.compare(nowSeconds, other.nowSeconds) == 0
                && Objects.equals(randomSource, other.randomSource);
    }

    @Override
    public int hashCode() {
        int h = Float.hashCode(limbSwing);
        h = 31 * h + Float.hashCode(limbSpeed);
        h = 31 * h + Float.hashCode(age);
        h = 31 * h + Float.hashCode(headYaw);
        h = 31 * h + Float.hashCode(headPitch);
        h = 31 * h + Float.hashCode(scale);
        h = 31 * h + Float.hashCode(health);
        h = 31 * h + Float.hashCode(hurtTime);
        h = 31 * h + Float.hashCode(idleTime);
        h = 31 * h + Float.hashCode(maxHealth);
        h = 31 * h + Float.hashCode(moveForward);
        h = 31 * h + Float.hashCode(moveStrafing);
        h = 31 * h + Float.hashCode(partialTicks);
        h = 31 * h + Float.hashCode(posX);
        h = 31 * h + Float.hashCode(posY);
        h = 31 * h + Float.hashCode(posZ);
        h = 31 * h + Float.hashCode(revengeTime);
        h = 31 * h + Float.hashCode(swingProgress);
        h = 31 * h + Boolean.hashCode(isAlive);
        h = 31 * h + Boolean.hashCode(isBurning);
        h = 31 * h + Boolean.hashCode(isChild);
        h = 31 * h + Boolean.hashCode(isGlowing);
        h = 31 * h + Boolean.hashCode(isHurt);
        h = 31 * h + Boolean.hashCode(isInLava);
        h = 31 * h + Boolean.hashCode(isInWater);
        h = 31 * h + Boolean.hashCode(isInvisible);
        h = 31 * h + Boolean.hashCode(isOnGround);
        h = 31 * h + Boolean.hashCode(isRidden);
        h = 31 * h + Boolean.hashCode(isRiding);
        h = 31 * h + Boolean.hashCode(isSneaking);
        h = 31 * h + Boolean.hashCode(isSprinting);
        h = 31 * h + Boolean.hashCode(isWet);
        h = 31 * h + Long.hashCode(totalWorldTime);
        h = 31 * h + Double.hashCode(nowSeconds);
        return 31 * h + Objects.hashCode(randomSource);
    }

    @Override
    public String toString() {
        return "CemRenderContext[limbSwing=" + limbSwing
                + ", limbSpeed=" + limbSpeed
                + ", age=" + age
                + ", headYaw=" + headYaw
                + ", headPitch=" + headPitch
                + ", scale=" + scale
                + ", health=" + health
                + ", hurtTime=" + hurtTime
                + ", idleTime=" + idleTime
                + ", maxHealth=" + maxHealth
                + ", moveForward=" + moveForward
                + ", moveStrafing=" + moveStrafing
                + ", partialTicks=" + partialTicks
                + ", posX=" + posX
                + ", posY=" + posY
                + ", posZ=" + posZ
                + ", revengeTime=" + revengeTime
                + ", swingProgress=" + swingProgress
                + ", isAlive=" + isAlive
                + ", isBurning=" + isBurning
                + ", isChild=" + isChild
                + ", isGlowing=" + isGlowing
                + ", isHurt=" + isHurt
                + ", isInLava=" + isInLava
                + ", isInWater=" + isInWater
                + ", isInvisible=" + isInvisible
                + ", isOnGround=" + isOnGround
                + ", isRidden=" + isRidden
                + ", isRiding=" + isRiding
                + ", isSneaking=" + isSneaking
                + ", isSprinting=" + isSprinting
                + ", isWet=" + isWet
                + ", totalWorldTime=" + totalWorldTime
                + ", nowSeconds=" + nowSeconds
                + ", randomSource=" + randomSource + "]";
    }

    public static Builder builder() {
        return new Builder();
    }

    public static CemRenderContext defaults() {
        return new Builder().build();
    }

    public enum FloatParam {
        LIMB_SWING("limb_swing"),
        LIMB_SPEED("limb_speed"),
        AGE("age"),
        HEAD_YAW("head_yaw"),
        HEAD_PITCH("head_pitch"),
        SCALE("scale"),
        HEALTH("health"),
        HURT_TIME("hurt_time"),
        IDLE_TIME("idle_time"),
        MAX_HEALTH("max_health"),
        MOVE_FORWARD("move_forward"),
        MOVE_STRAFING("move_strafing"),
        PARTIAL_TICKS("partial_ticks"),
        POS_X("pos_x"),
        POS_Y("pos_y"),
        POS_Z("pos_z"),
        REVENGE_TIME("revenge_time"),
        SWING_PROGRESS("swing_progress");

        private final String key;

        FloatParam(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public float read(CemRenderContext ctx) {
            return switch (this) {
                case LIMB_SWING -> ctx.limbSwing();
                case LIMB_SPEED -> ctx.limbSpeed();
                case AGE -> ctx.age();
                case HEAD_YAW -> ctx.headYaw();
                case HEAD_PITCH -> ctx.headPitch();
                case SCALE -> ctx.scale();
                case HEALTH -> ctx.health();
                case HURT_TIME -> ctx.hurtTime();
                case IDLE_TIME -> ctx.idleTime();
                case MAX_HEALTH -> ctx.maxHealth();
                case MOVE_FORWARD -> ctx.moveForward();
                case MOVE_STRAFING -> ctx.moveStrafing();
                case PARTIAL_TICKS -> ctx.partialTicks();
                case POS_X -> ctx.posX();
                case POS_Y -> ctx.posY();
                case POS_Z -> ctx.posZ();
                case REVENGE_TIME -> ctx.revengeTime();
                case SWING_PROGRESS -> ctx.swingProgress();
            };
        }

        public static FloatParam parse(String name) {
            if (name == null) {
                return null;
            }
            return switch (name) {
                case "limb_swing" -> LIMB_SWING;
                case "limb_speed" -> LIMB_SPEED;
                case "age" -> AGE;
                case "head_yaw" -> HEAD_YAW;
                case "head_pitch" -> HEAD_PITCH;
                case "scale" -> SCALE;
                case "health" -> HEALTH;
                case "hurt_time" -> HURT_TIME;
                case "idle_time" -> IDLE_TIME;
                case "max_health" -> MAX_HEALTH;
                case "move_forward" -> MOVE_FORWARD;
                case "move_strafing" -> MOVE_STRAFING;
                case "partial_ticks" -> PARTIAL_TICKS;
                case "pos_x" -> POS_X;
                case "pos_y" -> POS_Y;
                case "pos_z" -> POS_Z;
                case "revenge_time" -> REVENGE_TIME;
                case "swing_progress" -> SWING_PROGRESS;
                default -> null;
            };
        }
    }

    public enum BoolParam {
        IS_ALIVE("is_alive"),
        IS_BURNING("is_burning"),
        IS_CHILD("is_child"),
        IS_GLOWING("is_glowing"),
        IS_HURT("is_hurt"),
        IS_IN_LAVA("is_in_lava"),
        IS_IN_WATER("is_in_water"),
        IS_INVISIBLE("is_invisible"),
        IS_ON_GROUND("is_on_ground"),
        IS_RIDDEN("is_ridden"),
        IS_RIDING("is_riding"),
        IS_SNEAKING("is_sneaking"),
        IS_SPRINTING("is_sprinting"),
        IS_WET("is_wet");

        private final String key;

        BoolParam(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public boolean read(CemRenderContext ctx) {
            return switch (this) {
                case IS_ALIVE -> ctx.isAlive();
                case IS_BURNING -> ctx.isBurning();
                case IS_CHILD -> ctx.isChild();
                case IS_GLOWING -> ctx.isGlowing();
                case IS_HURT -> ctx.isHurt();
                case IS_IN_LAVA -> ctx.isInLava();
                case IS_IN_WATER -> ctx.isInWater();
                case IS_INVISIBLE -> ctx.isInvisible();
                case IS_ON_GROUND -> ctx.isOnGround();
                case IS_RIDDEN -> ctx.isRidden();
                case IS_RIDING -> ctx.isRiding();
                case IS_SNEAKING -> ctx.isSneaking();
                case IS_SPRINTING -> ctx.isSprinting();
                case IS_WET -> ctx.isWet();
            };
        }

        public static BoolParam parse(String name) {
            if (name == null) {
                return null;
            }
            return switch (name) {
                case "is_alive" -> IS_ALIVE;
                case "is_burning" -> IS_BURNING;
                case "is_child" -> IS_CHILD;
                case "is_glowing" -> IS_GLOWING;
                case "is_hurt" -> IS_HURT;
                case "is_in_lava" -> IS_IN_LAVA;
                case "is_in_water" -> IS_IN_WATER;
                case "is_invisible" -> IS_INVISIBLE;
                case "is_on_ground" -> IS_ON_GROUND;
                case "is_ridden" -> IS_RIDDEN;
                case "is_riding" -> IS_RIDING;
                case "is_sneaking" -> IS_SNEAKING;
                case "is_sprinting" -> IS_SPRINTING;
                case "is_wet" -> IS_WET;
                default -> null;
            };
        }
    }

    public static final class Builder {
        /**
         * The single target context this builder fills in place. {@link #build()} copies it into
         * an independent snapshot; {@link #buildReusable()} returns it for the hot render path.
         */
        private final CemRenderContext target = new CemRenderContext();

        /** Restores every field to its default value, ready for a fresh fill. */
        public Builder reset() {
            target.resetDefaults();
            return this;
        }

        public Builder limbSwing(float v) { target.limbSwing = v; return this; }
        public Builder limbSpeed(float v) { target.limbSpeed = v; return this; }
        public Builder age(float v) { target.age = v; return this; }
        public Builder headYaw(float v) { target.headYaw = v; return this; }
        public Builder headPitch(float v) { target.headPitch = v; return this; }
        public Builder scale(float v) { target.scale = v; return this; }
        public Builder health(float v) { target.health = v; return this; }
        public Builder hurtTime(float v) { target.hurtTime = v; return this; }
        public Builder idleTime(float v) { target.idleTime = v; return this; }
        public Builder maxHealth(float v) { target.maxHealth = v; return this; }
        public Builder moveForward(float v) { target.moveForward = v; return this; }
        public Builder moveStrafing(float v) { target.moveStrafing = v; return this; }
        public Builder partialTicks(float v) { target.partialTicks = v; return this; }
        public Builder posX(float v) { target.posX = v; return this; }
        public Builder posY(float v) { target.posY = v; return this; }
        public Builder posZ(float v) { target.posZ = v; return this; }
        public Builder revengeTime(float v) { target.revengeTime = v; return this; }
        public Builder swingProgress(float v) { target.swingProgress = v; return this; }
        public Builder isAlive(boolean v) { target.isAlive = v; return this; }
        public Builder isBurning(boolean v) { target.isBurning = v; return this; }
        public Builder isChild(boolean v) { target.isChild = v; return this; }
        public Builder isGlowing(boolean v) { target.isGlowing = v; return this; }
        public Builder isHurt(boolean v) { target.isHurt = v; return this; }
        public Builder isInLava(boolean v) { target.isInLava = v; return this; }
        public Builder isInWater(boolean v) { target.isInWater = v; return this; }
        public Builder isInvisible(boolean v) { target.isInvisible = v; return this; }
        public Builder isOnGround(boolean v) { target.isOnGround = v; return this; }
        public Builder isRidden(boolean v) { target.isRidden = v; return this; }
        public Builder isRiding(boolean v) { target.isRiding = v; return this; }
        public Builder isSneaking(boolean v) { target.isSneaking = v; return this; }
        public Builder isSprinting(boolean v) { target.isSprinting = v; return this; }
        public Builder isWet(boolean v) { target.isWet = v; return this; }
        public Builder totalWorldTime(long v) { target.totalWorldTime = v; return this; }
        public Builder nowSeconds(double v) { target.nowSeconds = v; return this; }
        public Builder randomSource(DoubleSupplier v) {
            target.randomSource = Objects.requireNonNull(v);
            return this;
        }

        /** A fresh value snapshot of the fields accumulated so far. */
        public CemRenderContext build() {
            CemRenderContext t = target;
            return new CemRenderContext(
                    t.limbSwing, t.limbSpeed, t.age, t.headYaw, t.headPitch, t.scale,
                    t.health, t.hurtTime, t.idleTime, t.maxHealth, t.moveForward, t.moveStrafing,
                    t.partialTicks, t.posX, t.posY, t.posZ, t.revengeTime, t.swingProgress,
                    t.isAlive, t.isBurning, t.isChild, t.isGlowing, t.isHurt, t.isInLava,
                    t.isInWater, t.isInvisible, t.isOnGround, t.isRidden, t.isRiding, t.isSneaking,
                    t.isSprinting, t.isWet,
                    t.totalWorldTime, t.nowSeconds, t.randomSource);
        }

        /**
         * This builder's single reusable target, updated in place by further builder calls
         * instead of allocating a fresh context. Not thread-safe and not a snapshot: callers
         * must not retain the returned context across another use of this builder.
         */
        public CemRenderContext buildReusable() {
            return target;
        }
    }
}
