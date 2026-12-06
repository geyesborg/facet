package org.soutalab.facet.core.cem;

import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Per-entity evaluation snapshot for G5 CEM expressions. Carries the exact 18 float and 14 bool
 * G5 render parameters plus {@code totalWorldTime}, injectable clock ({@code nowSeconds}), and
 * injectable random source ({@code randomSource}). Holds no global state references.
 */
public record CemRenderContext(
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

    public CemRenderContext {
        Objects.requireNonNull(randomSource, "randomSource");
    }

    /** G5 {@code time}: day time in ticks, {@code (totalWorldTime % 24000) + partialTicks}. */
    public float dayTime() {
        return (float) (Math.floorMod(totalWorldTime, 24000L) + partialTicks);
    }

    public float nextRandom() {
        return (float) randomSource.getAsDouble();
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
        private float limbSwing;
        private float limbSpeed;
        private float age;
        private float headYaw;
        private float headPitch;
        private float scale = 0.0625f;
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
        private boolean isAlive = true;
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
        private DoubleSupplier randomSource = Math::random;

        public Builder limbSwing(float v) { this.limbSwing = v; return this; }
        public Builder limbSpeed(float v) { this.limbSpeed = v; return this; }
        public Builder age(float v) { this.age = v; return this; }
        public Builder headYaw(float v) { this.headYaw = v; return this; }
        public Builder headPitch(float v) { this.headPitch = v; return this; }
        public Builder scale(float v) { this.scale = v; return this; }
        public Builder health(float v) { this.health = v; return this; }
        public Builder hurtTime(float v) { this.hurtTime = v; return this; }
        public Builder idleTime(float v) { this.idleTime = v; return this; }
        public Builder maxHealth(float v) { this.maxHealth = v; return this; }
        public Builder moveForward(float v) { this.moveForward = v; return this; }
        public Builder moveStrafing(float v) { this.moveStrafing = v; return this; }
        public Builder partialTicks(float v) { this.partialTicks = v; return this; }
        public Builder posX(float v) { this.posX = v; return this; }
        public Builder posY(float v) { this.posY = v; return this; }
        public Builder posZ(float v) { this.posZ = v; return this; }
        public Builder revengeTime(float v) { this.revengeTime = v; return this; }
        public Builder swingProgress(float v) { this.swingProgress = v; return this; }
        public Builder isAlive(boolean v) { this.isAlive = v; return this; }
        public Builder isBurning(boolean v) { this.isBurning = v; return this; }
        public Builder isChild(boolean v) { this.isChild = v; return this; }
        public Builder isGlowing(boolean v) { this.isGlowing = v; return this; }
        public Builder isHurt(boolean v) { this.isHurt = v; return this; }
        public Builder isInLava(boolean v) { this.isInLava = v; return this; }
        public Builder isInWater(boolean v) { this.isInWater = v; return this; }
        public Builder isInvisible(boolean v) { this.isInvisible = v; return this; }
        public Builder isOnGround(boolean v) { this.isOnGround = v; return this; }
        public Builder isRidden(boolean v) { this.isRidden = v; return this; }
        public Builder isRiding(boolean v) { this.isRiding = v; return this; }
        public Builder isSneaking(boolean v) { this.isSneaking = v; return this; }
        public Builder isSprinting(boolean v) { this.isSprinting = v; return this; }
        public Builder isWet(boolean v) { this.isWet = v; return this; }
        public Builder totalWorldTime(long v) { this.totalWorldTime = v; return this; }
        public Builder nowSeconds(double v) { this.nowSeconds = v; return this; }
        public Builder randomSource(DoubleSupplier v) { this.randomSource = Objects.requireNonNull(v); return this; }

        public CemRenderContext build() {
            return new CemRenderContext(
                    limbSwing, limbSpeed, age, headYaw, headPitch, scale,
                    health, hurtTime, idleTime, maxHealth, moveForward, moveStrafing,
                    partialTicks, posX, posY, posZ, revengeTime, swingProgress,
                    isAlive, isBurning, isChild, isGlowing, isHurt, isInLava, isInWater,
                    isInvisible, isOnGround, isRidden, isRiding, isSneaking, isSprinting, isWet,
                    totalWorldTime, nowSeconds, randomSource);
        }
    }
}
