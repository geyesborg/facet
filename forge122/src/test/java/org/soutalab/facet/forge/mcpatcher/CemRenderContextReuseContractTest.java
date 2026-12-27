package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Production-path contract for the reusable CEM render context (issue #6821): the per-model
 * render context is filled into a stack-scoped reusable instance instead of allocating a
 * builder + context every frame, without letting a nested render overwrite the outer context
 * and without carrying any field over from a previous render.
 */
class CemRenderContextReuseContractTest {

    private static final String CEM_DIR = "assets/minecraft/optifine/cem/";
    private static final float EPS = 1e-5f;

    private static final String NESTED_JEM = """
            { "models": [
              { "part": "head", "id": "h", "animations": [
                  { "part.tx": "limb_swing" },
                  { "part.ty": "idle_time" },
                  { "part.tz": "move_forward" },
                  { "part.rx": "health" },
                  { "part.ry": "pos_x" },
                  { "part.rz": "if(is_wet, 1, 0)" }
              ] }
            ] }
            """;

    private static final String ALL_PARAMS_JEM = """
            { "models": [
              { "part": "head", "id": "h", "animations": [
                  { "part.tx": "limb_swing" },
                  { "part.ty": "limb_speed" },
                  { "part.tz": "age" },
                  { "part.ox": "head_yaw" },
                  { "part.oy": "head_pitch" },
                  { "part.oz": "scale" },
                  { "part.rx": "health" },
                  { "part.ry": "hurt_time" },
                  { "part.rz": "idle_time" }
              ] },
              { "part": "body", "id": "b", "animations": [
                  { "part.tx": "max_health" },
                  { "part.ty": "move_forward" },
                  { "part.tz": "move_strafing" },
                  { "part.ox": "partial_ticks" },
                  { "part.oy": "pos_x" },
                  { "part.oz": "pos_y" },
                  { "part.rx": "pos_z" },
                  { "part.ry": "revenge_time" },
                  { "part.rz": "swing_progress" }
              ] },
              { "part": "arm_right", "id": "ar", "animations": [
                  { "part.tx": "time" },
                  { "part.ty": "if(is_alive, 1, 0)" },
                  { "part.tz": "if(is_burning, 1, 0)" },
                  { "part.ox": "if(is_child, 1, 0)" },
                  { "part.oy": "if(is_glowing, 1, 0)" },
                  { "part.oz": "if(is_hurt, 1, 0)" },
                  { "part.rx": "if(is_in_lava, 1, 0)" },
                  { "part.ry": "if(is_in_water, 1, 0)" },
                  { "part.rz": "if(is_invisible, 1, 0)" }
              ] },
              { "part": "arm_left", "id": "al", "animations": [
                  { "part.tx": "if(is_on_ground, 1, 0)" },
                  { "part.ty": "if(is_ridden, 1, 0)" },
                  { "part.tz": "if(is_riding, 1, 0)" },
                  { "part.ox": "if(is_sneaking, 1, 0)" },
                  { "part.oy": "if(is_sprinting, 1, 0)" },
                  { "part.oz": "if(is_wet, 1, 0)" }
              ] }
            ] }
            """;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void resetRuntime() {
        FacetCem.clear();
    }

    private static void install(String jem) {
        FacetCem.reload(PackResourceSource.ofMap(Map.of(
                CEM_DIR + "zombie.jem", jem.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void nestedReentrantRenderKeepsEachDepthContext() {
        install(NESTED_JEM);
        ModelZombie outerModel = new ModelZombie();
        ModelZombie innerModel = new ModelZombie();

        ControlledZombie outer = new ControlledZombie(101);
        outer.setHealthValue(4.0f);
        outer.idleTimeValue = 2;
        outer.moveForward = 3.0f;
        outer.posX = 5.0;
        outer.wet = true;

        ControlledZombie inner = new ControlledZombie(102);
        inner.setMaxHealthValue(40.0f);
        inner.setHealthValue(40.0f);
        inner.idleTimeValue = 20;
        inner.moveForward = 30.0f;
        inner.posX = 50.0;
        inner.wet = false;

        // Entity getters run while the outer context is being filled; a nested render here
        // must use its own context frame instead of overwriting the outer one.
        outer.onWet = () -> CemRenderRuntime.apply(innerModel, inner,
                10.5f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);

        CemRenderRuntime.apply(outerModel, outer,
                1.25f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);

        assertHead(outerModel, 1.25f, 2.0f, 3.0f, 4.0f, 5.0f, 1.0f);
        assertHead(innerModel, 10.5f, 20.0f, 30.0f, 40.0f, 50.0f, 0.0f);
        assertEquals(2, CemRenderRuntime.reusableContextFrameCount(),
                "nested render must allocate a second depth frame, not overwrite the outer one");
    }

    @Test
    void repeatedRenderRewritesEveryContextFieldWithNoStaleState() {
        install(ALL_PARAMS_JEM);
        ModelZombie model = new ModelZombie();
        ControlledZombie entity = new ControlledZombie(201);

        // Render 1: every float and boolean parameter has a distinct nonzero/true value
        // where possible, so any field left over from a previous fill is visible.
        entity.setMaxHealthValue(10.5f);
        entity.setHealthValue(7.5f);
        entity.hurtTime = 8;
        entity.idleTimeValue = 9;
        entity.moveForward = 11.5f;
        entity.moveStrafing = 12.5f;
        entity.posX = 15.5;
        entity.posY = 16.5;
        entity.posZ = 17.5;
        entity.revengeTimerValue = 13;
        entity.swingProgressValue = 14.5f;
        entity.alive = true;
        entity.burning = true;
        entity.child = false;
        entity.glowing = true;
        entity.inLava = false;
        entity.inWater = true;
        entity.invisible = false;
        entity.onGround = true;
        entity.ridden = false;
        entity.riding = true;
        entity.sneaking = false;
        entity.sprinting = true;
        entity.wet = true;

        CemRenderRuntime.apply(model, entity,
                1.5f, 2.5f, 3.5f, 4.5f, 5.5f, 6.5f, 0.25f);

        assertAllParts(model,
                1.5f, 2.5f, 3.5f, 4.5f, 5.5f, 6.5f, 7.5f, 8.0f, 9.0f,
                10.5f, 11.5f, 12.5f, 0.25f, 15.5f, 16.5f, 17.5f, 13.0f, 14.5f,
                0.25f, 1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 0.0f, 1.0f, 0.0f,
                1.0f, 0.0f, 1.0f, 0.0f, 1.0f, 1.0f);
        assertEquals(1, CemRenderRuntime.reusableContextFrameCount(),
                "one top-level render fills one reusable context frame");

        // Render 2: change every input and flip the boolean pattern; hurt_time drops to 0.
        entity.setMaxHealthValue(30.5f);
        entity.setHealthValue(27.5f);
        entity.hurtTime = 0;
        entity.idleTimeValue = 29;
        entity.moveForward = 31.5f;
        entity.moveStrafing = 32.5f;
        entity.posX = 35.5;
        entity.posY = 36.5;
        entity.posZ = 37.5;
        entity.revengeTimerValue = 33;
        entity.swingProgressValue = 34.5f;
        entity.alive = false;
        entity.burning = false;
        entity.child = true;
        entity.glowing = false;
        entity.inLava = true;
        entity.inWater = false;
        entity.invisible = true;
        entity.onGround = false;
        entity.ridden = true;
        entity.riding = false;
        entity.sneaking = true;
        entity.sprinting = false;
        entity.wet = false;

        CemRenderRuntime.apply(model, entity,
                21.5f, 22.5f, 23.5f, 24.5f, 25.5f, 26.5f, 0.75f);

        assertAllParts(model,
                21.5f, 22.5f, 23.5f, 24.5f, 25.5f, 26.5f, 27.5f, 0.0f, 29.0f,
                30.5f, 31.5f, 32.5f, 0.75f, 35.5f, 36.5f, 37.5f, 33.0f, 34.5f,
                0.75f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 1.0f,
                0.0f, 1.0f, 0.0f, 1.0f, 0.0f, 0.0f);

        // Render 3: the same values again must reproduce the same pose with no stale state.
        CemRenderRuntime.apply(model, entity,
                21.5f, 22.5f, 23.5f, 24.5f, 25.5f, 26.5f, 0.75f);

        assertAllParts(model,
                21.5f, 22.5f, 23.5f, 24.5f, 25.5f, 26.5f, 27.5f, 0.0f, 29.0f,
                30.5f, 31.5f, 32.5f, 0.75f, 35.5f, 36.5f, 37.5f, 33.0f, 34.5f,
                0.75f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 1.0f,
                0.0f, 1.0f, 0.0f, 1.0f, 0.0f, 0.0f);
        assertEquals(1, CemRenderRuntime.reusableContextFrameCount(),
                "repeated top-level renders reuse the same context frame");
    }

    private static void assertAllParts(ModelZombie model,
            float htx, float hty, float htz, float hox, float hoy, float hoz,
            float hrx, float hry, float hrz,
            float btx, float bty, float btz, float box, float boy, float boz,
            float brx, float bry, float brz,
            float artx, float arty, float artz, float arox, float aroy, float aroz,
            float arrx, float arry, float arrz,
            float altx, float alty, float altz, float alox, float aloy, float aloz) {
        assertPose(model.bipedHead, "head",
                htx, hty, htz, hox, hoy, hoz, hrx, hry, hrz);
        assertPose(model.bipedBody, "body",
                btx, bty, btz, box, boy, boz, brx, bry, brz);
        assertPose(model.bipedRightArm, "arm_right",
                artx, arty, artz, arox, aroy, aroz, arrx, arry, arrz);
        assertPose(model.bipedLeftArm, "arm_left",
                altx, alty, altz, alox, aloy, aloz, 0.0f, 0.0f, 0.0f);
    }

    private static void assertHead(ModelZombie model,
            float tx, float ty, float tz, float rx, float ry, float rz) {
        ModelRenderer head = model.bipedHead;
        assertEquals(tx, head.rotationPointX, EPS, "head tx");
        assertEquals(ty, head.rotationPointY, EPS, "head ty");
        assertEquals(tz, head.rotationPointZ, EPS, "head tz");
        assertEquals(rx, head.rotateAngleX, EPS, "head rx");
        assertEquals(ry, head.rotateAngleY, EPS, "head ry");
        assertEquals(rz, head.rotateAngleZ, EPS, "head rz");
    }

    private static void assertPose(ModelRenderer renderer, String name,
            float tx, float ty, float tz,
            float ox, float oy, float oz,
            float rx, float ry, float rz) {
        assertEquals(tx, renderer.rotationPointX, EPS, name + " tx");
        assertEquals(ty, renderer.rotationPointY, EPS, name + " ty");
        assertEquals(tz, renderer.rotationPointZ, EPS, name + " tz");
        assertEquals(ox, renderer.offsetX, EPS, name + " ox");
        assertEquals(oy, renderer.offsetY, EPS, name + " oy");
        assertEquals(oz, renderer.offsetZ, EPS, name + " oz");
        assertEquals(rx, renderer.rotateAngleX, EPS, name + " rx");
        assertEquals(ry, renderer.rotateAngleY, EPS, name + " ry");
        assertEquals(rz, renderer.rotateAngleZ, EPS, name + " rz");
    }

    private static final class ControlledZombie extends EntityZombie {
        int idleTimeValue;
        int revengeTimerValue;
        float swingProgressValue;
        boolean alive = true;
        boolean burning;
        boolean child;
        boolean glowing;
        boolean inLava;
        boolean inWater;
        boolean invisible;
        boolean ridden;
        boolean riding;
        boolean sneaking;
        boolean sprinting;
        boolean wet;
        Runnable onWet;

        ControlledZombie(int entityId) {
            super(null);
            setEntityId(entityId);
        }

        void setHealthValue(float health) {
            setHealth(health);
        }

        void setMaxHealthValue(float maxHealth) {
            getEntityAttribute(SharedMonsterAttributes.MAX_HEALTH).setBaseValue(maxHealth);
            if (getHealth() > maxHealth) {
                setHealth(maxHealth);
            }
        }

        @Override
        public int getIdleTime() {
            return idleTimeValue;
        }

        @Override
        public int getRevengeTimer() {
            return revengeTimerValue;
        }

        @Override
        public float getSwingProgress(float partialTicks) {
            return swingProgressValue;
        }

        @Override
        public boolean isEntityAlive() {
            return alive;
        }

        @Override
        public boolean isBurning() {
            return burning;
        }

        @Override
        public boolean isChild() {
            return child;
        }

        @Override
        public boolean isGlowing() {
            return glowing;
        }

        @Override
        public boolean isInLava() {
            return inLava;
        }

        @Override
        public boolean isInWater() {
            return inWater;
        }

        @Override
        public boolean isInvisible() {
            return invisible;
        }

        @Override
        public boolean isBeingRidden() {
            return ridden;
        }

        @Override
        public boolean isRiding() {
            return riding;
        }

        @Override
        public boolean isSneaking() {
            return sneaking;
        }

        @Override
        public boolean isSprinting() {
            return sprinting;
        }

        @Override
        public boolean isWet() {
            Runnable callback = onWet;
            if (callback != null) {
                onWet = null;
                callback.run();
            }
            return wet;
        }
    }
}
