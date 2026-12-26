package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A blank name resolves to no render target, and a blank declared type is
 * not the documented null "no spelling" state the executor reads as no
 * shape knowledge. Both must be refused where the binding freezes, while
 * every producer shape (GLSL identifier, null or real type spelling) stays
 * accepted.
 */
class NamedDescriptorBindingBlankContractTest {

    @Test
    void blankNameAndBlankDeclaredTypeAreRefused() {
        IllegalArgumentException emptyName = assertThrows(IllegalArgumentException.class,
                () -> new NamedDescriptorBinding(
                        "", 0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER));
        assertTrue(emptyName.getMessage().contains("name"), emptyName.getMessage());

        IllegalArgumentException blankName = assertThrows(IllegalArgumentException.class,
                () -> new NamedDescriptorBinding(
                        "  ", 0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, false, "sampler2D"));
        assertTrue(blankName.getMessage().contains("name"), blankName.getMessage());

        IllegalArgumentException blankType = assertThrows(IllegalArgumentException.class,
                () -> new NamedDescriptorBinding(
                        "colortex0", 0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, false, ""));
        assertTrue(blankType.getMessage().contains("declaredType"), blankType.getMessage());

        IllegalArgumentException spacedType = assertThrows(IllegalArgumentException.class,
                () -> new NamedDescriptorBinding(
                        "colortex0", 0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, false, " "));
        assertTrue(spacedType.getMessage().contains("declaredType"), spacedType.getMessage());
    }

    @Test
    void producerShapesStayAccepted() {
        NamedDescriptorBinding noSpelling = new NamedDescriptorBinding(
                "colortex0", 3, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER);
        assertNull(noSpelling.declaredType());

        NamedDescriptorBinding spelled = new NamedDescriptorBinding(
                "shadowtex0", 4, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, true,
                "sampler2DShadow");
        assertEquals("sampler2DShadow", spelled.declaredType());
        assertTrue(spelled.shadowSampler());

        NamedDescriptorBinding buffer = new NamedDescriptorBinding(
                "facet_terrain_descs", 0, DescriptorBindingPlan.Kind.STORAGE_BUFFER);
        assertEquals(0, buffer.binding());
    }
}
