package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The declared-type carriage contract (shadow hunt bundle L-J): bindings
 * built without a GLSL type spelling - the reflection-only routes - carry a
 * null declared type, and the executor reads null as "no shape knowledge"
 * (the default placeholder), never as a spelling.
 */
class NamedDescriptorBindingContractTest {

    @Test
    void convenienceConstructorsLeaveTheDeclaredTypeNull() {
        NamedDescriptorBinding four = new NamedDescriptorBinding(
                "colortex0", 3, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, false);
        assertNull(four.declaredType());
        assertEquals("colortex0", four.name());
        assertEquals(3, four.binding());

        NamedDescriptorBinding three = new NamedDescriptorBinding(
                "colortex0", 3, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER);
        assertNull(three.declaredType());
    }

    @Test
    void fullConstructorCarriesTheDeclaredType() {
        NamedDescriptorBinding binding = new NamedDescriptorBinding(
                "voxelimg", 5, DescriptorBindingPlan.Kind.STORAGE_IMAGE, false, "image3D");
        assertEquals("image3D", binding.declaredType());
    }
}
