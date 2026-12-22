package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stareval input parity: every built-in name the program block supplies
 * must also resolve as a stareval input, so a pack custom uniform reading
 * the name sees the same live value a program uniform reads. Before this,
 * {@code isRightHanded} and {@code playerLookVector} had block writers and
 * feeder supply but no stareval registration, so a custom uniform naming
 * either dropped.
 *
 * <p>The only block names allowed to lack a stareval input are the
 * explicit allowlist below: the internal {@code iris_*} fixed-function
 * aliases and weather params (not stareval-legal pack names), the
 * fixed-function matrix/up aliases ({@code normalMatrix},
 * {@code textureMatrix}, {@code cameraUp}), and {@code renderStage},
 * whose stareval exposure is a separate design decision and is
 * deliberately not added here. A future built-in that lands in the block
 * without a stareval input fails this test until it is registered or
 * allowlisted with a reason; a stale allowlist entry fails it too.</p>
 */
class StarevalInputParityContractTest {

    private static final Set<String> BLOCK_ONLY_ALLOWLIST = Set.of(
            // Internal fixed-function aliases / weather params.
            "iris_ColorModulator",
            "iris_FogColor",
            "iris_FogDensity",
            "iris_FogEnd",
            "iris_FogStart",
            "iris_LightmapTextureMatrix",
            "iris_ModelViewMatrix",
            "iris_ModelViewMatrixInverse",
            "iris_NormalMatrix",
            "iris_ProjectionMatrix",
            "iris_ProjectionMatrixInverse",
            "iris_TextureMatrix",
            "iris_WeatherParams0",
            "iris_WeatherParams1",
            "iris_WeatherParams2",
            "iris_WeatherParams3",
            // Fixed-function aliases with no stareval form.
            "cameraUp",
            "normalMatrix",
            "textureMatrix",
            // Design decision pending; not added speculatively.
            "renderStage");

    private static int readInt(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    private static float readFloat(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    @Test
    void everyBlockBuiltinResolvesInStarevalExceptTheAllowlist() {
        ShaderFrameState state = new ShaderFrameState();
        Std140UniformPacker packer =
                Std140UniformPacker.buildStandard(new CustomUniforms.Builder(), state);
        CustomUniforms custom = packer.customUniforms();
        assertNotNull(custom);

        Set<String> blockOnly = new TreeSet<>();
        for (PackUniformLayout.UniformField field : packer.layout().fields()) {
            if (!custom.hasVariable(field.name())) {
                blockOnly.add(field.name());
            }
        }
        assertEquals(new TreeSet<>(BLOCK_ONLY_ALLOWLIST), blockOnly,
                "block builtins without a stareval input must be exactly the allowlist");
        assertTrue(custom.hasVariable("isRightHanded"));
        assertTrue(custom.hasVariable("playerLookVector"));
        assertFalse(custom.hasVariable("renderStage"),
                "renderStage stareval exposure is a separate design decision");
    }

    @Test
    void customUniformsReadTheLiveHandednessAndLookVector() {
        ShaderFrameState state = new ShaderFrameState();
        state.isRightHanded = false;
        state.playerLookVector.set(0.25f, -0.5f, 0.75f);
        // Neighbour inputs that already resolved must keep resolving.
        state.isSpectator = true;
        state.sunPosition.set(1.0f, 2.0f, 3.0f);

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bool", "rightHanded", "isRightHanded", true);
        builder.addVariable("vec3", "lookCopy", "playerLookVector", true);
        builder.addVariable("float", "lookY", "playerLookVector.y", true);
        builder.addVariable("bool", "spectatorCopy", "isSpectator", true);
        builder.addVariable("float", "sunY", "sunPosition.y", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        assertTrue(packer.customUniforms().getDroppedVariableNames().isEmpty(),
                () -> "dropped: " + packer.customUniforms().getDroppedVariableNames());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(0, readInt(ubo, layout, "rightHanded"));
            assertEquals(0, readInt(ubo, layout, "isRightHanded"),
                    "stareval and block must agree");
            int lookOffset = layout.fieldNamed("lookCopy").orElseThrow().offsetBytes();
            assertEquals(0.25f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, lookOffset), 1e-6f);
            assertEquals(-0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, lookOffset + 4), 1e-6f);
            assertEquals(0.75f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, lookOffset + 8), 1e-6f);
            assertEquals(-0.5f, readFloat(ubo, layout, "lookY"), 1e-6f);
            assertEquals(1, readInt(ubo, layout, "spectatorCopy"));
            assertEquals(2.0f, readFloat(ubo, layout, "sunY"), 1e-6f);

            // Toggling the feeder values moves both seats on the next frame.
            state.isRightHanded = true;
            state.playerLookVector.set(-1.0f, 0.0f, 0.0f);
            packer.writeFrame(ubo, new FrameContext(2L, 1, 0.5f), state);
            assertEquals(1, readInt(ubo, layout, "rightHanded"));
            assertEquals(1, readInt(ubo, layout, "isRightHanded"));
            assertEquals(-1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, lookOffset), 1e-6f);
            assertEquals(0.0f, readFloat(ubo, layout, "lookY"), 1e-6f);
        }
    }

    @Test
    void skyAngleIsSuppliedToTheBlockAndStareval() {
        // The feeder stores the pack scalar angle as skyAngle beside
        // sunAngle/shadowAngle, but no writer or stareval input supplied
        // the name: a declaring pack read the harvest's zero and a custom
        // uniform reading skyAngle dropped. The unfilled default also
        // disagreed with the noon defaults beside it (sun/shadowAngle
        // 0.25, celestialAngle 0).
        ShaderFrameState state = new ShaderFrameState();
        assertEquals(0.25f, state.skyAngle, 0.0f,
                "skyAngle default must match the noon sunAngle default");
        state.skyAngle = 0.75f;
        state.sunAngle = 0.75f;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "skyCopy", "skyAngle", true);
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        assertTrue(packer.customUniforms().hasVariable("skyAngle"));
        assertTrue(packer.customUniforms().getDroppedVariableNames().isEmpty(),
                () -> "dropped: " + packer.customUniforms().getDroppedVariableNames());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(0.75f, readFloat(ubo, layout, "skyAngle"), 1e-6f);
            assertEquals(0.75f, readFloat(ubo, layout, "skyCopy"), 1e-6f);
            state.skyAngle = 0.1f;
            packer.writeFrame(ubo, new FrameContext(2L, 1, 0.5f), state);
            assertEquals(0.1f, readFloat(ubo, layout, "skyAngle"), 1e-6f);
            assertEquals(0.1f, readFloat(ubo, layout, "skyCopy"), 1e-6f);
        }
    }

}
