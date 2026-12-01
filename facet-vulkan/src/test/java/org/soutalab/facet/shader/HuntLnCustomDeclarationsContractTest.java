package org.soutalab.facet.shader;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.PackStageSlice;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;
import org.soutalab.facet.shader.uniforms.custom.cached.Float2MatrixCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Float3MatrixCachedUniform;
import org.soutalab.facet.shader.uniforms.custom.cached.Int4VectorCachedUniform;
import org.soutalab.facet.core.shader.PackExecutionPlan;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The L-N bundle's contracts (ledger R-211: hunt H3-05 / H1-07 / H4-04).
 * Custom declarations a pack makes - {@code texture.*} sampler renames,
 * {@code uniform.<type>.*} stareval uniforms - must be interpreted with the
 * types and stages the pack declared, and stareval evaluation is a
 * per-frame act, not a per-slice one.
 */
class HuntLnCustomDeclarationsContractTest {

    // ------------------------------------------------------------ H4-04

    @Test
    void ivecCustomUniformsAreDeclaredAndWritten() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("ivec2", "pair", "ivec2(3, 4)", true);
        builder.addVariable("ivec3", "triple", "ivec3(5, 6, 7)", true);
        builder.addVariable("ivec4", "quad", "ivec4(8, 9, 10, 11)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        // Before the fix, parseType returned null for every ivec* type and the
        // declarations were dropped with only a log line: no field existed.
        PackUniformLayout.UniformField pair = layout.fieldNamed("pair").orElseThrow();
        PackUniformLayout.UniformField triple = layout.fieldNamed("triple").orElseThrow();
        PackUniformLayout.UniformField quad = layout.fieldNamed("quad").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(3, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, pair.offsetBytes()));
            assertEquals(4, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, pair.offsetBytes() + 4));
            assertEquals(5, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes()));
            assertEquals(6, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes() + 4));
            assertEquals(7, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes() + 8));
            assertEquals(8, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes()));
            assertEquals(9, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 4));
            assertEquals(10, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 8));
            assertEquals(11, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 12));
        }
    }

    @Test
    void mat4CustomUniformCopiesTheBuiltinMatrix() {
        ShaderFrameState state = new ShaderFrameState();
        state.gbufferModelView.set(new org.joml.Matrix4f().translation(3.0f, 4.0f, 5.0f));
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("mat4", "viewCopy", "gbufferModelView", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField field = layout.fieldNamed("viewCopy").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(3.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, field.offsetBytes() + 12 * 4), 1e-5f);
            assertEquals(4.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, field.offsetBytes() + 13 * 4), 1e-5f);
            assertEquals(5.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, field.offsetBytes() + 14 * 4), 1e-5f);
        }
    }

    @Test
    void mat3CustomUniformTruncatesTheBuiltinMatrix() {
        ShaderFrameState state = new ShaderFrameState();
        state.gbufferModelView.set(new org.joml.Matrix4f().translation(3.0f, 4.0f, 5.0f));
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("mat3", "viewRot", "mat3(gbufferModelView)", true);
        builder.addVariable("mat2", "unit", "mat2(1.0)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField rot = layout.fieldNamed("viewRot").orElseThrow();
        PackUniformLayout.UniformField unit = layout.fieldNamed("unit").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            // The truncated rotation of a pure translation is the identity.
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, rot.offsetBytes()), 1e-5f);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, rot.offsetBytes() + 16 + 4), 1e-5f);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, rot.offsetBytes() + 32 + 8), 1e-5f);
            // The diagonal mat2: ones on the diagonal, at column stride 16.
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, unit.offsetBytes()), 1e-5f);
            assertEquals(0.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, unit.offsetBytes() + 4), 1e-5f);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, unit.offsetBytes() + 16 + 4), 1e-5f);
        }
    }

    @Test
    void mat2AndMat3DeclarationsSurviveParsingAndWriteWithColumnStride() {
        // parseType acceptance: the builder keeps the declarations instead of
        // dropping them as unknown types.
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("mat2", "m2", "gbufferModelView", true);
        builder.addVariable("mat3", "m3", "gbufferModelView", true);
        assertEquals(2, builder.variableCount(),
                "mat2/mat3 declarations must survive parseType");

        // The std140 writers: each matrix column sits on a 16-byte stride.
        Matrix2f two = new Matrix2f();
        two.m00 = 1.0f;
        two.m01 = 2.0f;
        two.m10 = 3.0f;
        two.m11 = 4.0f;
        Float2MatrixCachedUniform cached2 = new Float2MatrixCachedUniform(
                "m2", org.soutalab.facet.shader.model.UniformUpdateFrequency.CUSTOM, () -> two);
        assertEquals(PackExecutionPlan.PackUniformLayout.UniformType.MAT2, cached2.coreUniformType());
        cached2.update();

        Matrix3f three = new Matrix3f();
        three.m00 = 1.0f;
        three.m01 = 2.0f;
        three.m02 = 3.0f;
        three.m10 = 4.0f;
        three.m11 = 5.0f;
        three.m12 = 6.0f;
        three.m20 = 7.0f;
        three.m21 = 8.0f;
        three.m22 = 9.0f;
        Float3MatrixCachedUniform cached3 = new Float3MatrixCachedUniform(
                "m3", org.soutalab.facet.shader.model.UniformUpdateFrequency.CUSTOM, () -> three);
        assertEquals(PackExecutionPlan.PackUniformLayout.UniformType.MAT3, cached3.coreUniformType());
        cached3.update();

        Int4VectorCachedUniform cachedI = new Int4VectorCachedUniform(
                "q", org.soutalab.facet.shader.model.UniformUpdateFrequency.CUSTOM,
                () -> new org.joml.Vector4i(8, 9, 10, 11));
        assertEquals(PackExecutionPlan.PackUniformLayout.UniformType.IVEC4, cachedI.coreUniformType());
        cachedI.update();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(256);
            cached2.writeStd140(segment, 0);
            assertEquals(1.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 0), 1e-6f);
            assertEquals(2.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 4), 1e-6f);
            assertEquals(3.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 16), 1e-6f);
            assertEquals(4.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 20), 1e-6f);

            cached3.writeStd140(segment, 64);
            assertEquals(1.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64), 1e-6f);
            assertEquals(3.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64 + 8), 1e-6f);
            assertEquals(4.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64 + 16), 1e-6f);
            assertEquals(6.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64 + 24), 1e-6f);
            assertEquals(7.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64 + 32), 1e-6f);
            assertEquals(9.0f, segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 64 + 40), 1e-6f);

            cachedI.writeStd140(segment, 128);
            assertEquals(8, segment.get(ValueLayout.JAVA_INT_UNALIGNED, 128));
            assertEquals(11, segment.get(ValueLayout.JAVA_INT_UNALIGNED, 128 + 12));
        }
    }

    // ------------------------------------------------------------ H1-07

    @Test
    void customUniformsEvaluateOncePerFrameAcrossSlices() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // random() re-rolls on every evaluation: if the three slice writes of
        // one frame each re-evaluated, the slices would (with probability
        // ~1 - 2^-24) carry different probe values for the same frame.
        builder.addVariable("float", "probe", "random()", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField probe = layout.fieldNamed("probe").orElseThrow();
        FrameContext ctx = new FrameContext(7L, 100, 0.5f);

        try (Arena arena = Arena.ofConfined()) {
            float[] values = new float[PackStageSlice.values().length];
            int i = 0;
            for (PackStageSlice slice : PackStageSlice.values()) {
                MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
                packer.writeFrame(ubo, ctx, state, slice);
                values[i++] = ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, probe.offsetBytes());
            }
            for (int j = 1; j < values.length; j++) {
                assertEquals(values[0], values[j], 0.0f,
                        "every slice of one frame must read the same custom uniform evaluation");
            }
        }
    }

    // ------------------------------------------------------------ H3-05 evidence 1

    private static final String SIMPLE_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
                texcoord = gl_MultiTexCoord0.xy;
            }
            """;

    private static final String SIMPLE_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    @Test
    void catalogPatchRenamesCustomTextureSamplersOnlyWithTheTextureMap() {
        Object2ObjectOpenHashMap<Tri<String, TextureType, TextureStage>, String> textureMap =
                new Object2ObjectOpenHashMap<>();
        textureMap.put(new Tri<>("colortex0", TextureType.TEXTURE_2D,
                TextureStage.GBUFFERS_AND_SHADOW), "customtex0");

        Map<PatchShaderType, String> withMap = TransformPatcher.patchAttributes(
                SIMPLE_VSH, null, SIMPLE_FSH, InputAvailability.ALL, textureMap);
        assertNotNull(withMap);
        String patched = withMap.get(PatchShaderType.FRAGMENT);
        assertNotNull(patched);
        assertTrue(patched.contains("customtex0"),
                "the catalog patch must rename the sampler to the custom texture's name:\n" + patched);
        assertFalse(patched.contains("uniform sampler2D colortex0;"),
                "the original sampler declaration must be renamed away:\n" + patched);

        Map<PatchShaderType, String> withoutMap = TransformPatcher.patchAttributes(
                SIMPLE_VSH, null, SIMPLE_FSH, InputAvailability.ALL);
        assertNotNull(withoutMap);
        String unpatched = withoutMap.get(PatchShaderType.FRAGMENT);
        assertNotNull(unpatched);
        assertFalse(unpatched.contains("customtex0"),
                "without the map there is nothing to rename to:\n" + unpatched);
    }
}
