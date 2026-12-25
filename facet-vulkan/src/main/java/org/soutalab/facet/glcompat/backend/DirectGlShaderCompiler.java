package org.soutalab.facet.glcompat.backend;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Objects;

import org.soutalab.facet.core.shader.SpirvModuleBundle;
import static org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason.*;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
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
            boolean compute,
            DirectGlRefusalCensus.Reason refusalReason) {

        public CompiledProgram {
            // The program store caches this record and answers GL queries
            // (active uniforms/attributes, sampler units, block bindings)
            // from its tables for the program's whole life, so the layout
            // must not move after construction: freeze every table instead
            // of retaining the caller's list and handing it back out live.
            attributes = List.copyOf(Objects.requireNonNull(attributes, "attributes"));
            uniforms = List.copyOf(Objects.requireNonNull(uniforms, "uniforms"));
            samplers = List.copyOf(Objects.requireNonNull(samplers, "samplers"));
            blocks = List.copyOf(Objects.requireNonNull(blocks, "blocks"));
        }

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
                    blocks, failure, false, null);
        }

        public boolean ok() {
            return failure == null && bundle != null;
        }

        static CompiledProgram refused(String failure) {
            return new CompiledProgram(null, List.of(), List.of(), 0, List.of(), 0, List.of(), failure);
        }

        static CompiledProgram refused(DirectGlRefusalCensus.Reason reason, String failure) {
            return new CompiledProgram(null, List.of(), List.of(), 0, List.of(), 0, List.of(),
                    failure, false, reason);
        }
    }

    /** Translates and compiles one vertex+fragment program pair. */
    public static CompiledProgram compileProgram(String vertexSource, String fragmentSource) {
        return compileProgram(vertexSource, fragmentSource, null);
    }

    /**
     * Translates and compiles one graphics program, with its geometry stage when the
     * guest declared one ({@code geometrySource} null is the pair form above, on the
     * identical path). The geometry stage lowers through the translator's direct-route
     * geometry form and compiles into the bundle's third module; the sink adds it to
     * the program's pipelines as the geometry stage of the same program.
     * <p>
     * The device gate sits here, before any translation: Vulkan's geometryShader
     * feature is not universal, and a program whose geometry stage the device cannot
     * run must fail as a counted, named refusal - never as a pair program with the
     * stage silently dropped. The fact read is the created device's published
     * capabilities (the seat compile-time callers without a device handle read);
     * the sink re-checks its own device fact when the bundle arrives, so a stale
     * publication can at worst refuse a runnable program, never run an unrunnable
     * one.
     */
    public static CompiledProgram compileProgram(String vertexSource, String fragmentSource,
                                                 String geometrySource) {
        if (fragmentSource == null) {
            return refuse(COMPILE_FAILED, "missing fragment shader source");
        }
        if (geometrySource != null
                && !PackCompilerCapabilities.deviceOrDefault().supportsGeometryShader()) {
            return refuse(UNSUPPORTED_STAGE,
                    "geometry shader stage unsupported: this device reports no geometryShader feature");
        }
        ModGlslTranslator.Result translated;
        try {
            translated = geometrySource == null
                    ? ModGlslTranslator.translateDirect(vertexSource, fragmentSource)
                    : ModGlslTranslator.translateDirect(vertexSource, fragmentSource, geometrySource);
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "translation threw: " + failure.getMessage());
        }
        if (!translated.ok()) {
            return refuse(COMPILE_FAILED, translated.failure());
        }
        if (!translated.images().isEmpty()) {
            return refuse(COMPILE_FAILED, "storage images are unsupported by the Lane 3 pipeline layout");
        }
        if (geometrySource != null && translated.geometry() == null) {
            // The lowering accepted the program but produced no geometry module:
            // handing the sink a pair bundle here would drop the stage silently.
            return refuse(COMPILE_FAILED, "the geometry stage was not lowered");
        }
        // Per-stage compilation, reviving the 0.3 practice (S2-017): shaderc's
        // message does not name the stage (both stages enter under the same
        // input name), so a failure is prefixed with the stage that produced
        // it and the refusal can be told apart at a glance.
        int[] vertexWords;
        try {
            vertexWords = toWords(ModShaderCompiler.compile(translated.vertex(), true));
        } catch (ModShaderCompiler.ShadercTimeoutException timeout) {
            return refuse(COMPILE_TIMEOUT, "vertex stage: " + timeout.getMessage());
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "vertex stage: " + failure.getMessage());
        }
        int[] fragmentWords;
        try {
            fragmentWords = toWords(ModShaderCompiler.compile(translated.fragment(), false));
        } catch (ModShaderCompiler.ShadercTimeoutException timeout) {
            return refuse(COMPILE_TIMEOUT, "fragment stage: " + timeout.getMessage());
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "fragment stage: " + failure.getMessage());
        }
        int[] geometryWords = null;
        if (translated.geometry() != null) {
            try {
                geometryWords = toWords(ModShaderCompiler.compileGeometry(translated.geometry()));
            } catch (ModShaderCompiler.ShadercTimeoutException timeout) {
                return refuse(COMPILE_TIMEOUT, "geometry stage: " + timeout.getMessage());
            } catch (RuntimeException | LinkageError failure) {
                return refuse(COMPILE_FAILED, "geometry stage: " + failure.getMessage());
            }
        }
        SpirvModuleBundle bundle = geometryWords == null
                ? SpirvModuleBundle.of(vertexWords, fragmentWords)
                : new SpirvModuleBundle(vertexWords, fragmentWords, geometryWords);
        return new CompiledProgram(
                bundle,
                consumedAttributes(translated.attributes(), vertexWords),
                translated.uniforms(), translated.uniformBlockSize(),
                translated.samplers(), translated.fragOutputCount(), translated.blocks(), null);
    }

    /**
     * The translator's attribute table, reduced to the attributes the compiled
     * vertex module actually consumes. The translator registers every attribute
     * the source mentions - a legacy shader can mention gl_Normal in dead code,
     * and the fixed-function generator declares it for states whose generated
     * main never reads it - but shaderc's optimizer drops an input the entry
     * point never loads from the module's interface, so the registered table
     * named an attribute the pipeline must not describe (the validation
     * layer's WARNING-Shader-OutputNotConsumed, location 4 in the E2EE census
     * runs; the sink-side intersection in PR #3102 could not drop it because
     * the program's own table still carried it). GL's own definition agrees:
     * an attribute the program does not use is not active, and
     * glGetActiveAttrib / glGetAttribLocation answer accordingly. Reflection
     * reads the entry point's interface list, which the optimizer has already
     * pruned to consumed inputs; if reflection itself fails, the translator's
     * table stands unchanged rather than risk dropping a live attribute.
     */
    static List<ModGlslTranslator.Attribute> consumedAttributes(
            List<ModGlslTranslator.Attribute> declared, int[] vertexWords) {
        java.util.Set<Integer> consumed = new java.util.HashSet<>();
        try {
            for (org.soutalab.facet.vulkan.pack.SpirvReflection.InterfaceVariable input
                    : org.soutalab.facet.vulkan.pack.SpirvReflection.reflect(vertexWords).inputs()) {
                if (input.location() >= 0) {
                    consumed.add(input.location());
                }
            }
        } catch (RuntimeException failure) {
            return declared;
        }
        List<ModGlslTranslator.Attribute> kept = new java.util.ArrayList<>(declared.size());
        for (ModGlslTranslator.Attribute attribute : declared) {
            if (consumed.contains(attribute.location())) {
                kept.add(attribute);
            }
        }
        return List.copyOf(kept);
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
                    translated.samplers(), 0, translated.blocks(), null, true, null);
        } catch (ModShaderCompiler.ShadercTimeoutException timeout) {
            return refuse(COMPILE_TIMEOUT, "compilation timed out: " + timeout.getMessage());
        } catch (RuntimeException | LinkageError failure) {
            return refuse(COMPILE_FAILED, "compilation failed: " + failure.getMessage());
        }
    }

    static CompiledProgram refuse(DirectGlRefusalCensus.Reason reason, String detail) {
        DirectGlRefusalCensus.note(reason, detail);
        return CompiledProgram.refused(reason, detail);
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
