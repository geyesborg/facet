package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contracts for the #1541 / #1542 / #1545 cluster.
 */
class Issue1541ClusterContractTest {

    @Test
    void frameCoordinatorClosesConverterRenderingBeforeHiZAndCommandBufferEnd() throws IOException {
        String src = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java");

        int finishStart = src.indexOf("void facet$finishFrameBuffer(");
        assertTrue(finishStart >= 0, "facet$finishFrameBuffer must exist");
        String finishWindow = src.substring(finishStart, Math.min(src.length(), finishStart + 3500));
        int closeInFinish = finishWindow.indexOf("DirectGlFrameBridge.closeConverterRendering(this.commandBuffer);");
        int hizInFinish = finishWindow.indexOf("this.facet$recordHiZBuild();");
        assertTrue(closeInFinish >= 0 && hizInFinish > closeInFinish,
                "#1541: facet$finishFrameBuffer must close Lane 3 dynamic rendering before Hi-Z and present fold");

        int worldHiZStart = src.indexOf("void facet$recordWorldPassHiZBuild()");
        assertTrue(worldHiZStart >= 0, "facet$recordWorldPassHiZBuild must exist");
        String worldHiZWindow = src.substring(worldHiZStart, Math.min(src.length(), worldHiZStart + 2500));
        int closeInWorldHiZ = worldHiZWindow.indexOf("DirectGlFrameBridge.closeConverterRendering(this.commandBuffer);");
        int dischargeInWorldHiZ = worldHiZWindow.indexOf("gllessTarget.dischargeDeferredRelease(this.commandBuffer);");
        assertTrue(closeInWorldHiZ >= 0 && dischargeInWorldHiZ > closeInWorldHiZ,
                "#1541: facet$recordWorldPassHiZBuild must close Lane 3 dynamic rendering before Hi-Z barriers");
    }

    @Test
    void frameCoordinatorTracksHeldLane3Entries() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        assertFalse(coordinator.hasHeldLane3Entries(), "empty queue has no held Lane 3 entries");

        coordinator.holdEntry(new FrameCoordinator.HeldEntry() {
            @Override
            public FrameCoordinator.HeldKind kind() {
                return FrameCoordinator.HeldKind.LANE2;
            }

            @Override
            public void onPackSuccess() {
            }

            @Override
            public void onPackFailure() {
            }
        });
        assertFalse(coordinator.hasHeldLane3Entries(), "LANE2 entry must not trigger Lane 3 depth copy");

        coordinator.holdEntry(new FrameCoordinator.HeldEntry() {
            @Override
            public FrameCoordinator.HeldKind kind() {
                return FrameCoordinator.HeldKind.LANE3;
            }

            @Override
            public void onPackSuccess() {
            }

            @Override
            public void onPackFailure() {
            }
        });
        assertTrue(coordinator.hasHeldLane3Entries(), "#1542: held LANE3 entry must be detected");
    }

    @Test
    void directGlFrameBridgeMainImagesIsPublicForPackDepthCopy() throws Exception {
        var method = DirectGlFrameBridge.class.getDeclaredMethod("mainImages");
        assertTrue(Modifier.isPublic(method.getModifiers()),
                "#1542: DirectGlFrameBridge.mainImages() must be public for PackFrameExecutor");
    }



    @Test
    void frameCoordinatorResetsFrameLinearSlotAfterSubmissionConfirmed() throws IOException {
        String src = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java");
        int start = src.indexOf("void facet$noteSlotConfirmed(");
        assertTrue(start >= 0, "facet$noteSlotConfirmed must exist");
        String window = src.substring(start, Math.min(src.length(), start + 2200));
        int onConfirmed = window.indexOf("facet$onSubmissionConfirmed();");
        int resetSlot = window.indexOf("this.context.facet$resetFrameLinearSlot(slot);");
        assertTrue(onConfirmed >= 0 && resetSlot > onConfirmed,
                "facet$resetFrameLinearSlot(slot) must run AFTER facet$onSubmissionConfirmed() so retired ring holds are released first");
    }

    @Test
    void lane2ImmediateRecorderGatesRingAllocationsOnOpenFrameBuffer() throws IOException {
        String src = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        int meshStart = src.indexOf("VulkanDynamicMesh facet$newImmediateMesh()");
        assertTrue(meshStart >= 0, "facet$newImmediateMesh must exist");
        String meshWindow = src.substring(meshStart, Math.min(src.length(), meshStart + 800));
        assertTrue(meshWindow.contains("this.targetRegistry.currentIsMain() && this.frame.frameBufferOpen"),
                "facet$newImmediateMesh must gate FrameLinearRing allocation on this.frame.frameBufferOpen");

        int fontStart = src.indexOf("private FontBatch.MappedRun facet$allocateFontSlice(");
        assertTrue(fontStart >= 0, "facet$allocateFontSlice must exist");
        String fontWindow = src.substring(fontStart, Math.min(src.length(), fontStart + 500));
        assertTrue(fontWindow.contains("!this.frame.frameBufferOpen"),
                "facet$allocateFontSlice must gate FrameLinearRing allocation on this.frame.frameBufferOpen");
    }

    @Test
    void directGlStateTrackerBumpsLightingGenerationAndSeedsCurrentColor() throws IOException {
        String tracker = read("facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java");
        assertTrue(tracker.contains("GLStateManager.bumpLightingGeneration();"),
                "syncLightingFromImmediate must bump GLStateManager.lightingGeneration when lighting state changes");
        assertTrue(tracker.contains("GLStateManager.seedCurrentColor("),
                "syncFromRegister must seed GLSM current color from Lane2ImmediateState");

        int lightGenBefore = org.soutalab.facet.glcompat.GLSMLighting.getLightingGeneration();
        org.soutalab.facet.glcompat.GLStateManager.bumpLightingGeneration();
        assertTrue(org.soutalab.facet.glcompat.GLSMLighting.getLightingGeneration() > lightGenBefore,
                "bumpLightingGeneration must increment lightingGeneration");

        int colorGenBefore = org.soutalab.facet.glcompat.GLStateManager.getColorGeneration();
        org.soutalab.facet.glcompat.GLStateManager.seedCurrentColor(0.25f, 0.5f, 0.75f, 0.3f);
        assertTrue(org.soutalab.facet.glcompat.GLStateManager.getColorGeneration() > colorGenBefore,
                "seedCurrentColor must bump colorGeneration when color changes");
        var color = org.soutalab.facet.glcompat.GLStateManager.getColor();
        assertTrue(Math.abs(color.getRed() - 0.25f) < 1e-4f
                && Math.abs(color.getGreen() - 0.5f) < 1e-4f
                && Math.abs(color.getBlue() - 0.75f) < 1e-4f
                && Math.abs(color.getAlpha() - 0.3f) < 1e-4f,
                "seedCurrentColor must store RGBA into GLSM current color");
        // Restore default white so subsequent tests see clean state.
        org.soutalab.facet.glcompat.GLStateManager.seedCurrentColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    @Test
    void facetTerrainDriverExemptsRidingAndLargeEntitiesBeforeResidencyCheck() throws IOException {
        String driver = read("forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        int start = driver.indexOf("public boolean isEntityVisible(");
        assertTrue(start >= 0, "isEntityVisible must exist");
        String body = driver.substring(start, Math.min(driver.length(), start + 2200));
        int ridingExempt = body.indexOf("entity.isRiding()");
        int largeExempt = body.indexOf("entity.width >= 1.5f");
        int residencyCheck = body.indexOf("resident.contains(k)");
        assertTrue(ridingExempt >= 0 && largeExempt > ridingExempt && residencyCheck > largeExempt,
                "#1542: riding and large-entity exemptions must run before single-point section residency check");
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String read(String relative) throws IOException {
        Path direct = Paths.get(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct, StandardCharsets.UTF_8);
        }
        Path parent = Paths.get("..").resolve(relative);
        return Files.readString(parent, StandardCharsets.UTF_8);
    }
}
