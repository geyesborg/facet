package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1602 backend half of the wiring contract: the forge driver can only push the
 * Minecraft-backed service through {@link FacetBackend#facet$setDynamicLightService}; Lane 1
 * gathers nothing unless the Vulkan backend actually keeps that reference. The adapter needs a
 * live device for a real frame, so this executes the production setter on an unconstructed
 * instance and judges the field it owns rather than re-opening the device-dependent prepare path.
 */
class DynamicLightServiceBackendContractTest {

    @Test
    void backendKeepsThePushedServiceAndDropsItAgain() throws Exception {
        VulkanBackendAdapter adapter = TestInstances.allocate(VulkanBackendAdapter.class);
        DynamicLightService service = (out, cameraX, cameraY, cameraZ) -> 0;

        adapter.facet$setDynamicLightService(service);
        assertSame(service, serviceField().get(adapter),
                "the backend Lane 1 prepares from the service the world boundary pushed");

        adapter.facet$setDynamicLightService(null);
        assertNull(serviceField().get(adapter),
                "clearing the seat leaves no gather behind after the world leaves");
    }

    private static Field serviceField() throws NoSuchFieldException {
        Field field = VulkanBackendAdapter.class.getDeclaredField("dynamicLightService");
        field.setAccessible(true);
        return field;
    }
}
