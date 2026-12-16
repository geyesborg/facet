package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_FILL;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_LINE;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_POINT;

/**
 * #1822: Lane2 never honoured {@code glPolygonMode} - every immediate family and the model
 * pipeline hardcoded {@code VK_POLYGON_MODE_FILL} and the group state carried no mode, so a
 * wireframe/point overlay batch rendered filled. These cases pin the seats the fix stands on:
 * the raster ledger the capture reads (front/back apart, versioned), the encoding the state
 * slot carries (front governs, Lane 3's rule; FILL is 0 so existing keys hold), the
 * {@code fillModeNonSolid} gate the pipelines bake through, and the signature-to-state mapping
 * that splits groups and pipeline keys on a mode change.
 */
class Lane2PolygonModeContractTest {

    @AfterEach
    void restorePolygonMode() {
        NativeRasterState.current().polygonMode(VulkanPolygonModeState.GL_FRONT_AND_BACK,
                VulkanPolygonModeState.GL_FILL);
    }

    @Test
    void ledgerStartsAtGlInitialAndRoutesByFace() {
        NativeRasterState raster = new NativeRasterState();
        assertEquals(VulkanPolygonModeState.GL_FILL, raster.polygonModeFront());
        assertEquals(VulkanPolygonModeState.GL_FILL, raster.polygonModeBack());

        long version = raster.version();
        raster.polygonMode(VulkanPolygonModeState.GL_FRONT, VulkanPolygonModeState.GL_LINE);
        assertEquals(VulkanPolygonModeState.GL_LINE, raster.polygonModeFront());
        assertEquals(VulkanPolygonModeState.GL_FILL, raster.polygonModeBack(),
                "a front-only write leaves the back mode alone");
        assertTrue(raster.version() > version, "a moved mode bumps the capture version");

        raster.polygonMode(VulkanPolygonModeState.GL_BACK, VulkanPolygonModeState.GL_POINT);
        assertEquals(VulkanPolygonModeState.GL_LINE, raster.polygonModeFront());
        assertEquals(VulkanPolygonModeState.GL_POINT, raster.polygonModeBack());

        raster.polygonMode(VulkanPolygonModeState.GL_FRONT_AND_BACK, VulkanPolygonModeState.GL_FILL);
        assertEquals(VulkanPolygonModeState.GL_FILL, raster.polygonModeFront());
        assertEquals(VulkanPolygonModeState.GL_FILL, raster.polygonModeBack());

        long settled = raster.version();
        raster.polygonMode(VulkanPolygonModeState.GL_FRONT_AND_BACK, VulkanPolygonModeState.GL_FILL);
        assertEquals(settled, raster.version(), "an unchanged mode is not a state change");
    }

    @Test
    void encodingKeepsFillAtZeroAndMapsEveryMode() {
        assertEquals(VulkanPolygonModeState.FILL, VulkanPolygonModeState.encode(VulkanPolygonModeState.GL_FILL),
                "the encoded default is 0, so a scene that never calls glPolygonMode keeps its keys");
        assertEquals(VulkanPolygonModeState.FILL, VulkanPolygonModeState.encode(0),
                "the standard signature's zeroed slot is fill");
        assertEquals(VulkanPolygonModeState.FILL, VulkanPolygonModeState.encode(0x9999),
                "an unknown mode is fill, as GL keeps the previous mode on GL_INVALID_ENUM");
        assertEquals(VulkanPolygonModeState.LINE, VulkanPolygonModeState.encode(VulkanPolygonModeState.GL_LINE));
        assertEquals(VulkanPolygonModeState.POINT, VulkanPolygonModeState.encode(VulkanPolygonModeState.GL_POINT));
    }

    @Test
    void vkModeIsGatedOnFillModeNonSolid() {
        assertEquals(VK_POLYGON_MODE_FILL, VulkanPolygonModeState.vkPolygonMode(VulkanPolygonModeState.FILL, true));
        assertEquals(VK_POLYGON_MODE_LINE, VulkanPolygonModeState.vkPolygonMode(VulkanPolygonModeState.LINE, true));
        assertEquals(VK_POLYGON_MODE_POINT, VulkanPolygonModeState.vkPolygonMode(VulkanPolygonModeState.POINT, true));
        assertEquals(VK_POLYGON_MODE_FILL, VulkanPolygonModeState.vkPolygonMode(VulkanPolygonModeState.LINE, false),
                "without the device feature the mode degrades to fill, Lane 3's gate");
        assertEquals(VK_POLYGON_MODE_FILL, VulkanPolygonModeState.vkPolygonMode(VulkanPolygonModeState.POINT, false));
    }

    @Test
    void signatureModeReachesTheStateSlotAndSplitsKeys() {
        int[] signature = new int[ModelReplayFastPath.SIGNATURE];
        signature[Lane2ImmediateRecorder.SIGNATURE_COLOR_MASK] = VulkanColorBlendState.allChannels();
        signature[Lane2ImmediateRecorder.SIGNATURE_CULL_FACE] = 0x0405;
        signature[Lane2ImmediateRecorder.SIGNATURE_FRONT_FACE] = 0x0901;
        signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_FUNC] = 515;
        signature[Lane2ImmediateRecorder.SIGNATURE_POLYGON_MODE] = VulkanPolygonModeState.GL_FILL;
        int[] fill = new int[17];
        Lane2ImmediateRecorder.facet$stateFromSignature(signature, fill);
        assertEquals(VulkanPolygonModeState.FILL, fill[16]);

        signature[Lane2ImmediateRecorder.SIGNATURE_POLYGON_MODE] = VulkanPolygonModeState.GL_LINE;
        int[] line = new int[17];
        Lane2ImmediateRecorder.facet$stateFromSignature(signature, line);
        assertEquals(VulkanPolygonModeState.LINE, line[16]);

        assertNotEquals(
                Lane2ImmediateRecorder.facet$stateKey(VulkanImmediateFormats.POSITION_TEX_COLOR, fill),
                Lane2ImmediateRecorder.facet$stateKey(VulkanImmediateFormats.POSITION_TEX_COLOR, line),
                "a mode change keys a different group and pipeline");
        assertNotEquals(VulkanModelInstances.facet$pipelineStateKey(fill),
                VulkanModelInstances.facet$pipelineStateKey(line),
                "the model pipeline identity discriminates the mode too");
        assertEquals(VulkanPolygonModeState.LINE, Lane2ImmediateRecorder.facet$polygonMode(line));
        assertEquals(VulkanPolygonModeState.FILL, Lane2ImmediateRecorder.facet$polygonMode(new int[16]),
                "a pre-slot state array reads as fill");
    }

    @Test
    void standardStateIsFill() {
        int[] standard = Lane2ImmediateRecorder.facet$immediateStandardState(1, true, false, false, false);
        assertEquals(18, standard.length, "seventeen slots plus the #1822 logic-op slot");
        assertEquals(VulkanPolygonModeState.FILL, standard[16],
                "the prewarmed standard set stays the filled pipelines it always warmed");
    }
}
