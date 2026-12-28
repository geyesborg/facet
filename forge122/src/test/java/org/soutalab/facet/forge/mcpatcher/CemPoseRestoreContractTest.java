package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.entity.monster.EntityHusk;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Executes the production CEM apply / program-change / invalidate paths against real
 * {@link ModelZombie}/{@link ModelBiped} instances: the nine transform fields written onto
 * shared vanilla and layer renderers must return to their pre-CEM values on resource reload
 * (via {@code invalidateAll}/{@link FacetCem#clear()}) and when a model's program changes to
 * one covering fewer parts.
 */
class CemPoseRestoreContractTest {

    private static final String CEM_DIR = "assets/minecraft/optifine/cem/";
    private static final float EPS = 1e-6f;

    private static final String ZOMBIE_JEM = """
            { "models": [
              { "part": "head", "id": "h",
                "animations": [ { "part.tx": "1", "part.ty": "2", "part.tz": "3",
                                  "part.ox": "4", "part.oy": "5", "part.oz": "6",
                                  "part.rx": "0.5", "part.ry": "0.6", "part.rz": "0.7" } ] },
              { "part": "body", "id": "b",
                "animations": [ { "part.tx": "11", "part.ty": "12", "part.tz": "13",
                                  "part.ox": "14", "part.oy": "15", "part.oz": "16",
                                  "part.rx": "1.1", "part.ry": "1.2", "part.rz": "1.3" } ] }
            ] }
            """;

    private static final String HUSK_JEM = """
            { "models": [
              { "part": "head", "id": "h",
                "animations": [ { "part.tx": "21", "part.ty": "22", "part.tz": "23",
                                  "part.ox": "24", "part.oy": "25", "part.oz": "26",
                                  "part.rx": "2.1", "part.ry": "2.2", "part.rz": "2.3" } ] }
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

    private static void installZombie() {
        FacetCem.reload(PackResourceSource.ofMap(Map.of(
                CEM_DIR + "zombie.jem", ZOMBIE_JEM.getBytes(StandardCharsets.UTF_8))));
    }

    private static void installZombieAndHusk() {
        FacetCem.reload(PackResourceSource.ofMap(Map.of(
                CEM_DIR + "zombie.jem", ZOMBIE_JEM.getBytes(StandardCharsets.UTF_8),
                CEM_DIR + "husk.jem", HUSK_JEM.getBytes(StandardCharsets.UTF_8))));
    }

    /**
     * The vanilla entity constructors are world-less here; these methods touch the world
     * when called, so the harmless render-seat answers are overridden.
     */
    private static final class HeadlessZombie extends EntityZombie {
        HeadlessZombie() {
            super(null);
            setEntityId(1);
        }

        @Override
        public boolean isWet() {
            return false;
        }

        @Override
        public boolean isInLava() {
            return false;
        }

        @Override
        public boolean isGlowing() {
            return false;
        }
    }

    private static final class HeadlessHusk extends EntityHusk {
        HeadlessHusk() {
            super(null);
            setEntityId(2);
        }

        @Override
        public boolean isWet() {
            return false;
        }

        @Override
        public boolean isInLava() {
            return false;
        }

        @Override
        public boolean isGlowing() {
            return false;
        }
    }

    private static void setPose(ModelRenderer renderer,
            float rotationPointX, float rotationPointY, float rotationPointZ,
            float offsetX, float offsetY, float offsetZ,
            float rotateAngleX, float rotateAngleY, float rotateAngleZ) {
        renderer.rotationPointX = rotationPointX;
        renderer.rotationPointY = rotationPointY;
        renderer.rotationPointZ = rotationPointZ;
        renderer.offsetX = offsetX;
        renderer.offsetY = offsetY;
        renderer.offsetZ = offsetZ;
        renderer.rotateAngleX = rotateAngleX;
        renderer.rotateAngleY = rotateAngleY;
        renderer.rotateAngleZ = rotateAngleZ;
    }

    private static void assertPose(ModelRenderer renderer,
            float rotationPointX, float rotationPointY, float rotationPointZ,
            float offsetX, float offsetY, float offsetZ,
            float rotateAngleX, float rotateAngleY, float rotateAngleZ) {
        assertEquals(rotationPointX, renderer.rotationPointX, EPS, "rotationPointX");
        assertEquals(rotationPointY, renderer.rotationPointY, EPS, "rotationPointY");
        assertEquals(rotationPointZ, renderer.rotationPointZ, EPS, "rotationPointZ");
        assertEquals(offsetX, renderer.offsetX, EPS, "offsetX");
        assertEquals(offsetY, renderer.offsetY, EPS, "offsetY");
        assertEquals(offsetZ, renderer.offsetZ, EPS, "offsetZ");
        assertEquals(rotateAngleX, renderer.rotateAngleX, EPS, "rotateAngleX");
        assertEquals(rotateAngleY, renderer.rotateAngleY, EPS, "rotateAngleY");
        assertEquals(rotateAngleZ, renderer.rotateAngleZ, EPS, "rotateAngleZ");
    }

    @Test
    void invalidateAllRestoresVanillaPoseOnReloadAndClear() {
        installZombie();
        ModelZombie model = new ModelZombie();
        ModelRenderer head = model.bipedHead;
        setPose(head, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);

        CemRenderRuntime.apply(model, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertPose(head, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 0.5f, 0.6f, 0.7f);

        CemRenderRuntime.invalidateAll();
        assertPose(head, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);

        CemRenderRuntime.apply(model, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertPose(head, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 0.5f, 0.6f, 0.7f);

        FacetCem.clear();
        assertPose(head, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);
    }

    @Test
    void programChangeRestoresPartsTheNewProgramNoLongerCovers() {
        installZombieAndHusk();
        ModelZombie model = new ModelZombie();
        ModelRenderer head = model.bipedHead;
        ModelRenderer body = model.bipedBody;
        setPose(head, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);
        setPose(body, -0.11f, -0.22f, -0.33f, -0.44f, -0.55f, -0.66f,
                -0.77f, -0.88f, -0.99f);

        CemRenderRuntime.apply(model, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertPose(head, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 0.5f, 0.6f, 0.7f);
        assertPose(body, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f, 1.1f, 1.2f, 1.3f);

        CemRenderRuntime.apply(model, new HeadlessHusk(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertPose(head, 21.0f, 22.0f, 23.0f, 24.0f, 25.0f, 26.0f, 2.1f, 2.2f, 2.3f);
        assertPose(body, -0.11f, -0.22f, -0.33f, -0.44f, -0.55f, -0.66f,
                -0.77f, -0.88f, -0.99f);

        CemRenderRuntime.invalidateAll();
        assertPose(head, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);
        assertPose(body, -0.11f, -0.22f, -0.33f, -0.44f, -0.55f, -0.66f,
                -0.77f, -0.88f, -0.99f);
    }

    @Test
    void layerPropagationSnapshotsAndRestoresTheLayerPartsPose() {
        ModelZombie main = new ModelZombie();
        ModelBiped layer = new ModelBiped();
        setPose(main.bipedHead, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.2f, 0.3f);
        setPose(layer.bipedHead, -1.0f, -2.0f, -3.0f, -4.0f, -5.0f, -6.0f,
                -0.1f, -0.2f, -0.3f);

        int propagated = CemLayerPropagation.propagate(main, layer,
                CemAdapterRegistry.sharedAdapter(main, layer));
        assertTrue(propagated >= 1, "shared biped parts propagated: " + propagated);
        assertPose(layer.bipedHead, 1.0f, 2.0f, 3.0f, -4.0f, -5.0f, -6.0f, 0.1f, 0.2f, 0.3f);

        CemRenderRuntime.invalidateAll();
        assertPose(layer.bipedHead, -1.0f, -2.0f, -3.0f, -4.0f, -5.0f, -6.0f,
                -0.1f, -0.2f, -0.3f);
    }

    @Test
    void runtimeLayerPropagationRestoresBothMainAndLayerOnInvalidate() {
        installZombie();
        ModelZombie main = new ModelZombie();
        ModelBiped layer = new ModelBiped();
        setPose(main.bipedHead, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);
        setPose(layer.bipedHead, -1.0f, -2.0f, -3.0f, -4.0f, -5.0f, -6.0f,
                -0.1f, -0.2f, -0.3f);

        CemRenderRuntime.apply(main, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertTrue(CemRenderRuntime.propagateToLayer(main, layer) >= 1);
        assertPose(layer.bipedHead, 1.0f, 2.0f, 3.0f, -4.0f, -5.0f, -6.0f, 0.5f, 0.6f, 0.7f);

        CemRenderRuntime.invalidateAll();
        assertPose(main.bipedHead, 0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f, 0.77f, 0.88f, 0.99f);
        assertPose(layer.bipedHead, -1.0f, -2.0f, -3.0f, -4.0f, -5.0f, -6.0f,
                -0.1f, -0.2f, -0.3f);
    }

    @Test
    void variablesNoAnimationWritesKeepTheModelsOwnPose() {
        FacetCem.reload(PackResourceSource.ofMap(Map.of(CEM_DIR + "zombie.jem", """
                { "models": [
                    { "part": "head", "id": "h",
                      "boxes": [ { "coordinates": [0, 0, 0, 2, 2, 2], "textureOffset": [0, 0] } ] },
                    { "part": "body", "id": "b", "animations": [ { "part.ry": "0.6" } ] }
                ] }
                """.getBytes(StandardCharsets.UTF_8))));
        ModelZombie model = new ModelZombie();
        setPose(model.bipedHead, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.2f, 0.3f);
        setPose(model.bipedBody, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.2f, 0.3f);

        CemRenderRuntime.apply(model, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);

        assertPose(model.bipedHead, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.2f, 0.3f);
        assertPose(model.bipedBody, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.6f, 0.3f);
    }

    @Test
    void invalidateRestoresOnlyTheFieldsTheProgramWrote() {
        FacetCem.reload(PackResourceSource.ofMap(Map.of(CEM_DIR + "zombie.jem", """
                { "models": [
                    { "part": "body", "id": "b", "animations": [ { "part.ry": "0.6" } ] }
                ] }
                """.getBytes(StandardCharsets.UTF_8))));
        ModelZombie model = new ModelZombie();
        setPose(model.bipedBody, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.2f, 0.3f);

        CemRenderRuntime.apply(model, new HeadlessZombie(),
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f);
        assertPose(model.bipedBody, 1.0f, 4.0f, -8.0f, 4.0f, 5.0f, 6.0f, 0.1f, 0.6f, 0.3f);

        // Vanilla or another mod moves every field CEM did not write. Restoring
        // must give back only rotateAngleY and leave those edits standing.
        setPose(model.bipedBody, 11.0f, 14.0f, -18.0f, 14.0f, 15.0f, 16.0f,
                1.1f, 0.6f, 1.3f);
        CemRenderRuntime.invalidateAll();
        assertPose(model.bipedBody, 11.0f, 14.0f, -18.0f, 14.0f, 15.0f, 16.0f,
                1.1f, 0.2f, 1.3f);
    }
}
