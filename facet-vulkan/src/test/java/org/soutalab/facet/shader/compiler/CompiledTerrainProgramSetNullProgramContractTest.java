package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A pass kind the pack does not define is absent from the program map, never
 * present with a null program: {@code EnumMap.putAll} admits null values, so
 * a null-valued shadow entry used to make {@code hasShadowPass()} claim a
 * shadow stage exists while {@code programFor()} for that kind answered
 * empty. Construction refuses null keys and values instead, so the two
 * answers can never disagree.
 */
class CompiledTerrainProgramSetNullProgramContractTest {

    private static TerrainStageProgram program(TerrainPassKind kind) {
        int[] words = {SpirvModuleBundle.SPIRV_MAGIC};
        return new TerrainStageProgram(
                kind,
                SpirvModuleBundle.of(words, words),
                new AttachmentFormatKey(List.of(44), 0, 0),
                BlendStateSpec.opaque(1),
                0.0f,
                true,
                true,
                DescriptorBindingPlan.empty());
    }

    private static CompiledTerrainProgramSet set(Map<TerrainPassKind, TerrainStageProgram> programs) {
        ShaderFrameState state = new ShaderFrameState();
        return new CompiledTerrainProgramSet(
                programs,
                TerrainVertexRequirements.NONE,
                Std140UniformPacker.buildStandard(null, state),
                state);
    }

    @Test
    void nullShadowProgramIsRefusedInsteadOfClaimingAShadowPass() {
        for (TerrainPassKind shadow : List.of(
                TerrainPassKind.SHADOW_SOLID,
                TerrainPassKind.SHADOW_CUTOUT,
                TerrainPassKind.SHADOW_TRANSLUCENT)) {
            Map<TerrainPassKind, TerrainStageProgram> programs = new EnumMap<>(TerrainPassKind.class);
            programs.put(TerrainPassKind.MAIN_SOLID, program(TerrainPassKind.MAIN_SOLID));
            programs.put(shadow, null);
            NullPointerException refused = assertThrows(NullPointerException.class, () -> set(programs));
            assertEquals("programs[" + shadow + "]", refused.getMessage());
        }
    }

    @Test
    void nullMainProgramAndNullKeyAreRefused() {
        Map<TerrainPassKind, TerrainStageProgram> nullMain = new EnumMap<>(TerrainPassKind.class);
        nullMain.put(TerrainPassKind.MAIN_CUTOUT, null);
        assertThrows(NullPointerException.class, () -> set(nullMain));

        Map<TerrainPassKind, TerrainStageProgram> nullKey = new HashMap<>();
        nullKey.put(null, program(TerrainPassKind.MAIN_SOLID));
        assertThrows(NullPointerException.class, () -> set(nullKey));
    }

    @Test
    void shadowAnswerAgreesWithProgramLookup() {
        TerrainStageProgram shadow = program(TerrainPassKind.SHADOW_CUTOUT);
        CompiledTerrainProgramSet withShadow = set(Map.of(
                TerrainPassKind.MAIN_SOLID, program(TerrainPassKind.MAIN_SOLID),
                TerrainPassKind.SHADOW_CUTOUT, shadow));
        assertTrue(withShadow.hasShadowPass());
        assertSame(shadow, withShadow.programFor(TerrainPassKind.SHADOW_CUTOUT).orElseThrow());
        assertSame(shadow, withShadow.programOrNull(TerrainPassKind.SHADOW_CUTOUT));

        CompiledTerrainProgramSet mainOnly = set(Map.of(
                TerrainPassKind.MAIN_SOLID, program(TerrainPassKind.MAIN_SOLID)));
        assertFalse(mainOnly.hasShadowPass());
        for (TerrainPassKind kind : TerrainPassKind.values()) {
            if (kind.isShadow()) {
                assertTrue(mainOnly.programFor(kind).isEmpty(), kind.name());
            }
        }

        CompiledTerrainProgramSet empty = set(Map.of());
        assertFalse(empty.hasShadowPass());
        for (TerrainPassKind kind : TerrainPassKind.values()) {
            assertTrue(empty.programFor(kind).isEmpty(), kind.name());
        }
    }

    @Test
    void producerMapMutationAfterConstructionDoesNotMoveTheSet() {
        Map<TerrainPassKind, TerrainStageProgram> programs = new EnumMap<>(TerrainPassKind.class);
        TerrainStageProgram main = program(TerrainPassKind.MAIN_SOLID);
        programs.put(TerrainPassKind.MAIN_SOLID, main);
        CompiledTerrainProgramSet set = set(programs);

        programs.remove(TerrainPassKind.MAIN_SOLID);
        programs.put(TerrainPassKind.SHADOW_SOLID, program(TerrainPassKind.SHADOW_SOLID));

        assertSame(main, set.programOrNull(TerrainPassKind.MAIN_SOLID));
        assertFalse(set.hasShadowPass());
        assertTrue(set.programFor(TerrainPassKind.SHADOW_SOLID).isEmpty());
    }
}
