package org.soutalab.facet.glcompat.backend;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.soutalab.facet.core.shader.SpirvModuleBundle;
import static org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason.*;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

/**
 * The converter's SPIR-V compiler (the plan's {@code SpirvCompiler}): a mod program's GLSL pair
 * goes through the measured translation corpus of the old {@code ModGlslTranslator} - which
 * rewrites GL-style shaders into the Vulkan conventions facet's pipelines use and reports the
 * program's attributes, its uniform block layout (member offsets and total size) and its sampler
 * bindings - and then through {@code ModShaderCompiler}, whose disk cache
 * ({@code SpirvDiskCache}) serves repeat compiles and whose shaderc binding does the rest. The
 * sink's persistent {@code VkPipelineCache} (inside {@code VulkanContext}) is the third cache
 * layer, at pipeline granularity.
 * <p>
 * A refusal is data, not an exception: translation and compilation failures land in the
 * {@link CompiledProgram#failure()} field and the executor marks the program failed (its draws
 * are dropped and counted by the sink), which is the old path's honest-degradation shape.
 * Compute programs compile through the translator's single-stage compute lowering
 * ({@link ModGlslTranslator#translateComputeDirect}) and {@code ModShaderCompiler}'s compute
 * kind, under the same layout conventions as a graphics pair - so a compute program's blocks
 * and loose uniforms reach the sink in the same table shapes and the executor's supply
 * machinery serves both.
 */
public final class DirectGlShaderCompiler {

    private DirectGlShaderCompiler() {
    }

    /** One compiled (or refused) converter program, with the layout the executor packs against. */
    public record CompiledProgram(
            SpirvModuleBundle bundle,
            List<ModGlslTranslator.Attribute> attributes,
            List<ModGlslTranslator.UniformMember> uniforms,
            int uniformBlockSize,
            List<ModGlslTranslator.SamplerBinding> samplers,
            int fragmentOutputs,
            List<ModGlslTranslator.BlockBinding> blocks,
            String failure,
            boolean compute) {

        /** The graphics form: every field of the pair shape, not a compute program. */
        public CompiledProgram(SpirvModuleBundle bundle,
                               List<ModGlslTranslator.Attribute> attributes,
                               List<ModGlslTranslator.UniformMember> uniforms,
                               int uniformBlockSize,
                               List<ModGlslTranslator.SamplerBinding> samplers,
                               int fragmentOutputs,
                               List<ModGlslTranslator.BlockBinding> blocks,
                               String failure) {
            this(bundle, attributes, uniforms, uniformBlockSize, samplers, fragmentOutputs,
                    blocks, failure, false);
        }

        public boolean ok() {
            return failure == null && bundle != null;
        }

        static CompiledProgram refused(String failure) {
            return new CompiledProgram(null, List.of(), List.of(), 0, List.of(), 0, List.of(), failure);
        }
    }

    /** Translates and compiles one vertex+fragment program pair. */
    public static CompiledProgram compileProgram(String vertexSource, String fragmentSource) {
        if (fragmentSource == null) {
            return refuse(COMPILE_FAILED, "missing fragment shader source");
        }
        ModGlslTranslator.Result translated;
        try {
            translated = ModGlslTranslator.translateDirect(vertexSource, fragmentSource);
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "translation threw: " + failure.getMessage());
        }
        if (!translated.ok()) {
            return refuse(COMPILE_FAILED, translated.failure());
        }
        if (!translated.images().isEmpty()) {
            return refuse(COMPILE_FAILED, "storage images are unsupported by the Lane 3 pipeline layout");
        }
        try {
            int[] vertexWords = toWords(ModShaderCompiler.compile(translated.vertex(), true));
            int[] fragmentWords = toWords(ModShaderCompiler.compile(translated.fragment(), false));
            return new CompiledProgram(
                    SpirvModuleBundle.of(vertexWords, fragmentWords),
                    translated.attributes(), translated.uniforms(), translated.uniformBlockSize(),
                    translated.samplers(), translated.fragOutputCount(), translated.blocks(), null);
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "compilation failed: " + failure.getMessage());
        }
    }

    /** Translates and compiles one compute program. */
    public static CompiledProgram compileCompute(String computeSource) {
        if (computeSource == null) {
            return refuse(COMPILE_FAILED, "missing compute shader source");
        }
        ModGlslTranslator.Result translated;
        try {
            translated = ModGlslTranslator.translateComputeDirect(computeSource);
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "translation threw: " + failure.getMessage());
        }
        if (!translated.ok()) {
            return refuse(COMPILE_FAILED, translated.failure());
        }
        if (!translated.images().isEmpty()) {
            return refuse(COMPILE_FAILED, "storage images are unsupported by the Lane 3 pipeline layout");
        }
        try {
            int[] computeWords = toWords(ModShaderCompiler.compileCompute(translated.vertex()));
            return new CompiledProgram(
                    SpirvModuleBundle.compute(computeWords),
                    List.of(), translated.uniforms(), translated.uniformBlockSize(),
                    translated.samplers(), 0, translated.blocks(), null, true);
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "compilation failed: " + failure.getMessage());
        }
    }

    static CompiledProgram refuse(DirectGlRefusalCensus.Reason reason, String detail) {
        DirectGlRefusalCensus.note(reason, detail);
        return CompiledProgram.refused(detail);
    }

    private static int[] toWords(byte[] bytes) {
        if (bytes == null || bytes.length % Integer.BYTES != 0) {
            throw new IllegalStateException("compiler returned a non-word-aligned module");
        }
        int[] words = new int[bytes.length / Integer.BYTES];
        ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asIntBuffer().get(words);
        return words;
    }
}
