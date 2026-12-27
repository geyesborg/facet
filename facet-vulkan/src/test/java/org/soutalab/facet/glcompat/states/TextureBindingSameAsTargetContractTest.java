package org.soutalab.facet.glcompat.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code set}/{@code copy} freeze both the binding name and its target, so
 * {@code sameAs} must compare both: {@code TextureBindingStack.slotChanged}
 * is {@code !sameAs(stack[slot])}, and a target-blind comparison reports a
 * slot unchanged (skipping its restore) when only the target moved.
 */
class TextureBindingSameAsTargetContractTest {

    private static TextureBinding binding(int name, int target) {
        TextureBinding binding = new TextureBinding();
        binding.setBinding(name, target);
        return binding;
    }

    @Test
    void sameNameAndTargetIsSame() {
        assertTrue(binding(7, GL11.GL_TEXTURE_2D).sameAs(binding(7, GL11.GL_TEXTURE_2D)));
    }

    @Test
    void sameNameDifferentTargetIsNotSame() {
        assertFalse(binding(7, GL11.GL_TEXTURE_2D).sameAs(binding(7, GL13.GL_TEXTURE_CUBE_MAP)));
    }

    @Test
    void unboundOnATargetIsNotTheClearedState() {
        // clearTextureBindings records setBinding(0), i.e. target 0; a unit
        // explicitly unbound on GL_TEXTURE_2D is a different frozen state.
        TextureBinding cleared = new TextureBinding();
        cleared.setBinding(0);
        assertFalse(binding(0, GL11.GL_TEXTURE_2D).sameAs(cleared));
        assertFalse(cleared.sameAs(binding(0, GL11.GL_TEXTURE_2D)));
    }

    @Test
    void differentNameSameTargetIsNotSame() {
        assertFalse(binding(7, GL11.GL_TEXTURE_2D).sameAs(binding(8, GL11.GL_TEXTURE_2D)));
    }

    @Test
    void copyIsSameAsSource() {
        TextureBinding source = binding(7, GL13.GL_TEXTURE_CUBE_MAP);
        assertTrue(source.sameAs(source.copy()));
        assertTrue(source.copy().sameAs(source));
    }

    @Test
    void nullAndForeignTypesAreNotSame() {
        TextureBinding source = binding(7, GL11.GL_TEXTURE_2D);
        assertFalse(source.sameAs(null));
        assertFalse(source.sameAs("7"));
        assertTrue(source.sameAs(source));
    }
}
