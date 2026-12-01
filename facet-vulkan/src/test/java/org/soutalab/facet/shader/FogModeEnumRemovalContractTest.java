package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Legacy-zero follow-up to hunt H1-09 (bundle L-T): the frame state's fog
 * mode is supplied as the host's GL fog-mode constant itself
 * ({@code GL_LINEAR} 9729 / {@code GL_EXP} 2048 / {@code GL_EXP2} 2049), so
 * the state field is a primitive int and the old
 * {@code shader.model.FogMode} enum - a dead field's type that no feeder
 * ever wrote and no reader ever consumed - is deleted. The deletion was
 * left to this lane by the L-T record; it is stacked on the L-T branch
 * because on main the enum is still the field's declared type.
 *
 * <p>The pins keep the supply int-only: the field must stay primitive int,
 * and the enum type must not resolve on the classpath again. The supply
 * itself (default, packer registration, stareval evaluation) is pinned by
 * {@link FogModeUniformSupplyTest}.
 */
class FogModeEnumRemovalContractTest {

    @Test
    void theFrameStatesFogModeFieldIsAPrimitiveInt() throws Exception {
        Field field = ShaderFrameState.class.getField("fogMode");
        assertEquals(int.class, field.getType(),
                "fogMode must stay the raw GL constant (int), not an enum type");
    }

    @Test
    void theFogModeEnumTypeNoLongerResolves() {
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("org.soutalab.facet.shader.model.FogMode"),
                "the FogMode enum was deleted with the int supply of H1-09 and must not return");
    }
}
