/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.jetbrains.annotations.Nullable;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.ShaderStage;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/**
 * Compiles transformed GLSL sources into Vulkan SPIR-V {@link SpirvModuleBundle}s and derives
 * their {@link DescriptorBindingPlan}.
 */
public interface PackSpirvCompiler {

    record CompiledProgram(SpirvModuleBundle spirv, DescriptorBindingPlan bindings,
                           java.util.List<NamedDescriptorBinding> namedBindings) {
        public CompiledProgram {
            Objects.requireNonNull(spirv, "spirv");
            Objects.requireNonNull(bindings, "bindings");
            namedBindings = namedBindings == null ? java.util.List.of() : java.util.List.copyOf(namedBindings);
        }

        public CompiledProgram(SpirvModuleBundle spirv, DescriptorBindingPlan bindings) {
            this(spirv, bindings, java.util.List.of());
        }
    }

    CompiledProgram compileGraphics(
            String programName,
            String vertexGlsl,
            String fragmentGlsl,
            @Nullable String geometryGlsl);

    /**
     * As {@link #compileGraphics(String, String, String, String)}, with the pack
     * plan's uniform layout the lowered block must agree with (see
     * {@code ModGlslTranslator.translatePack} with a layout). Compilers that do not
     * lower through the translator ignore the layout.
     */
    default CompiledProgram compileGraphics(
            String programName,
            String vertexGlsl,
            String fragmentGlsl,
            @Nullable String geometryGlsl,
            @Nullable PackUniformLayout uniformLayout) {
        return compileGraphics(programName, vertexGlsl, fragmentGlsl, geometryGlsl);
    }

    @Nullable
    default CompiledProgram compileCompute(String programName, String computeGlsl) {
        return null;
    }

    /**
     * As {@link #compileCompute(String, String)}, with the pack plan's uniform
     * layout: a compute source's loose (block-less) uniforms are the pack
     * uniforms, and lowering them into a block matching the layout is what
     * makes the source compilable as GLSL for Vulkan at all. Compilers that
     * do not lower ignore the layout.
     */
    @Nullable
    default CompiledProgram compileCompute(String programName, String computeGlsl,
                                           @Nullable PackUniformLayout uniformLayout) {
        return compileCompute(programName, computeGlsl);
    }

    /** One loose (block-less, non-opaque) uniform declaration of a shader source. */
    record LooseUniform(String name, String glslType, int arrayLength) {
    }

    /** The loose uniform declarations of a source, in source order. */
    static List<LooseUniform> scanLooseUniforms(String glsl) {
        List<LooseUniform> found = new ArrayList<>();
        java.util.regex.Matcher matcher = LOOSE_UNIFORM_PATTERN.matcher(glsl);
        while (matcher.find()) {
            String array = matcher.group(3);
            found.add(new LooseUniform(matcher.group(2), matcher.group(1),
                    array == null ? 1 : Integer.parseInt(array)));
        }
        return List.copyOf(found);
    }

    /**
     * Loose uniform declarations: a built-in non-opaque type, an optional
     * precision qualifier, an optional array size and an optional
     * initializer. Block declarations never match (their type is a user
     * identifier), and neither do opaque types (samplers, images, textures).
     */
    java.util.regex.Pattern LOOSE_UNIFORM_PATTERN = java.util.regex.Pattern.compile(
            "(?:layout\\s*\\([^)]*\\)\\s*)?uniform\\s+(?:(?:lowp|mediump|highp)\\s+)?"
                    + "(float|int|uint|bool|vec[234]|ivec[234]|uvec[234]|bvec[234]|mat[234])"
                    + "\\s+(\\w+)\\s*(?:\\[\\s*(\\d+)\\s*\\])?\\s*(?:=[^;]*)?;");

    /** The compute module words of a program returned by {@link #compileCompute}. */
    static int[] computeWords(CompiledProgram compiled) {
        return compiled.spirv().vertexWords();
    }

    /**
     * Default production compiler backed by Facet's {@link ModGlslTranslator} (Vulkan GLSL 450
     * lowering + fractional pow NaN guard + std140 UBO packing) and {@link ModShaderCompiler}
     * (LWJGL shaderc + SpirvDiskCache).
     */
    PackSpirvCompiler SHADERC = new PackSpirvCompiler() {
        @Override
        public CompiledProgram compileGraphics(
                String programName,
                String vertexGlsl,
                String fragmentGlsl,
                @Nullable String geometryGlsl) {
            return compileGraphics(programName, vertexGlsl, fragmentGlsl, geometryGlsl, null);
        }

        @Override
        public CompiledProgram compileGraphics(
                String programName,
                String vertexGlsl,
                String fragmentGlsl,
                @Nullable String geometryGlsl,
                @Nullable PackUniformLayout uniformLayout) {
            // translatePack, not translate: the descriptor plan below declares exactly the
            // samplers, the images and the one uniform block, and the pack executor writes
            // exactly those. The GLSM stage-1 extraction would add two more bindings to the
            // SPIR-V that neither side carries (PACK-DEVLOST-DIAGNOSIS-2026-11-30, F1).
            ModGlslTranslator.Result lowered = uniformLayout != null
                    ? ModGlslTranslator.translatePack(vertexGlsl, fragmentGlsl, geometryGlsl, uniformLayout)
                    : ModGlslTranslator.translatePack(vertexGlsl, fragmentGlsl, geometryGlsl);
            if (!lowered.ok()) {
                throw new IllegalStateException(
                        "Failed to lower shader program '" + programName + "' to Vulkan GLSL 450: " + lowered.failure());
            }
            if (geometryGlsl != null && lowered.geometry() == null) {
                // The lowering succeeded but produced no geometry module for a
                // program that declares one: a compiler bug, refused here
                // instead of silently dropping the stage the pack asked for.
                throw new IllegalStateException("Failed to lower shader program '" + programName
                        + "' to Vulkan GLSL 450: the geometry stage was not lowered");
            }
            byte[] vertBytes = ModShaderCompiler.compile(lowered.vertex(), true);
            byte[] fragBytes = ModShaderCompiler.compile(lowered.fragment(), false);
            int[] vertWords = bytesToWords(vertBytes);
            int[] fragWords = bytesToWords(fragBytes);
            int[] geomWords = lowered.geometry() == null ? null
                    : bytesToWords(ModShaderCompiler.compileGeometry(lowered.geometry()));

            SpirvModuleBundle bundle = geomWords == null
                    ? SpirvModuleBundle.of(vertWords, fragWords)
                    : new SpirvModuleBundle(vertWords, fragWords, geomWords);
            DescriptorBindingPlan plan = buildDescriptorPlan(lowered, geometryGlsl != null);
            return new CompiledProgram(bundle, plan, namedBindings(lowered));
        }

        @Override
        public CompiledProgram compileCompute(String programName, String computeGlsl) {
            return compileCompute(programName, computeGlsl, null);
        }

        @Override
        public CompiledProgram compileCompute(String programName, String computeGlsl,
                                              @Nullable PackUniformLayout uniformLayout) {
            String lowered = lowerComputeSource(computeGlsl, uniformLayout);
            byte[] bytes = ModShaderCompiler.compileCompute(lowered);
            int[] words = bytesToWords(bytes);
            if (words.length == 0 || words[0] != SpirvModuleBundle.SPIRV_MAGIC) {
                throw new IllegalStateException("compute compile of '" + programName
                        + "' did not produce SPIR-V");
            }
            // The graphics-shaped bundle cannot carry a compute module; the caller
            // (FacetPackCompiler) takes the module words from computeWords() instead.
            // The name table is scanned from the un-lowered source: lowering
            // changes layout qualifications, never declaration order or names.
            return new CompiledProgram(
                    new SpirvModuleBundle(words, words, null),
                    DescriptorBindingPlan.empty(),
                    computeNamedBindings(computeGlsl, words));
        }

        /** One descriptor declaration of a compute source, with the spans lowering rewrites. */
        private record DeclSpan(int start, int layoutClose, Integer explicitBinding) {
        }

        /** One text edit of the lowering: replace [start, end) with text. */
        private record Edit(int start, int end, String text) {
        }

        /** One loose uniform declaration's span and name. */
        private record LooseSpan(int start, int end, String name) {
        }

        /**
         * Lowers a patched compute source into the shape GLSL for Vulkan
         * accepts. The transform injects the environment uniforms (the fog
         * family) as loose declarations and leaves pack descriptors without
         * {@code layout(binding = ...)}; both are hard errors for glslang's
         * Vulkan rules, so before this lowering no compute source compiled
         * at all. The lowering is the compute counterpart of the graphics
         * translator's work:
         *
         * <ul>
         *   <li>every descriptor declaration takes an explicit binding -
         *       its own when the source wrote one, otherwise the next free
         *       number in declaration order;</li>
         *   <li>loose uniforms that are members of the pack layout are
         *       folded into one anonymous block declaring the layout's full
         *       field list in order, so the block's std140 offsets are the
         *       layout's own and the executor's pack-UBO write lands on the
         *       members the shader reads. The block takes the next free
         *       binding at the first folded uniform's position in the
         *       declaration stream.</li>
         * </ul>
         *
         * When the layout's packing cannot be reproduced from its field
         * types (an array field is flattened into it), or a loose uniform is
         * not a layout member, the source is returned unchanged: shaderc
         * then refuses the program and the caller skips it, instead of the
         * lowering inventing offsets or values.
         */
        private static String lowerComputeSource(String glsl,
                                                 @Nullable PackUniformLayout layout) {
            String shimmed = stripUnusedFogShim(glsl);
            if (shimmed != null) {
                glsl = shimmed;
            }
            List<DeclSpan> descriptors = scanDescriptorSpans(glsl);
            boolean allBound = descriptors.stream().allMatch(d -> d.explicitBinding() != null);
            List<LooseSpan> looseMatches = new ArrayList<>();
            java.util.regex.Matcher looseMatcher = LOOSE_UNIFORM_PATTERN.matcher(glsl);
            while (looseMatcher.find()) {
                looseMatches.add(new LooseSpan(
                        looseMatcher.start(), looseMatcher.end(), looseMatcher.group(2)));
            }
            if (layout == null || layout.fields().isEmpty()) {
                // Without a layout there is nothing to fold uniforms into;
                // only the binding assignment can still apply.
                if (allBound) {
                    return glsl;
                }
                return assignDescriptorBindings(glsl, descriptors, null, List.of());
            }
            java.util.Set<String> fieldNames = new java.util.HashSet<>();
            for (PackUniformLayout.UniformField field : layout.fields()) {
                fieldNames.add(field.name());
            }
            List<LooseSpan> foldable = new ArrayList<>();
            for (LooseSpan match : looseMatches) {
                if (fieldNames.contains(match.name())) {
                    foldable.add(match);
                }
            }
            if (foldable.isEmpty()) {
                return allBound ? glsl : assignDescriptorBindings(glsl, descriptors, null, List.of());
            }
            if (!layoutReproducible(layout)) {
                return glsl;
            }
            return assignDescriptorBindings(glsl, descriptors, layout, foldable);
        }

        /**
         * The transform injects its fog environment into every source: four
         * loose uniforms, the {@code iris_FogParameters} struct and the
         * {@code iris_Fog} global built from them. In the graphics path the
         * translator maps that shim onto the layout's fog members; a compute
         * source that never references fog carries it as dead code, and dead
         * loose uniforms are still a hard error for GLSL for Vulkan - so an
         * unreferenced shim is removed here. A source that does reference
         * fog keeps the shim and stays unlowerable for now (null): its
         * compile is refused and the program skipped, rather than fog being
         * silently dropped or misread.
         */
        private static String stripUnusedFogShim(String glsl) {
            String stripped = glsl.replaceAll(
                    "uniform\\s+(?:vec4\\s+iris_FogColor|float\\s+iris_Fog(?:End|Start|Density))\\s*;", "");
            stripped = stripped.replaceAll(
                    "struct\\s+iris_FogParameters\\s*\\{[^}]*\\};", "");
            stripped = stripped.replaceAll(
                    "iris_FogParameters\\s+iris_Fog\\s*=\\s*iris_FogParameters\\([^;]*\\);", "");
            if (stripped.equals(glsl)) {
                return null;
            }
            if (stripped.contains("iris_Fog")) {
                return null;
            }
            return stripped;
        }

        /**
         * Whether re-emitting the layout's fields as a std140 block in
         * order reproduces the layout's own offsets: simulate the packing
         * from the field types and compare every offset.
         */
        private static boolean layoutReproducible(PackUniformLayout layout) {
            int cursor = 0;
            for (PackUniformLayout.UniformField field : layout.fields()) {
                int[] geometry = ModGlslTranslator.std140(glslTypeOf(field.type()), 1);
                int offset = (cursor + geometry[0] - 1) / geometry[0] * geometry[0];
                if (offset != field.offsetBytes() || geometry[1] != field.sizeBytes()) {
                    return false;
                }
                cursor = offset + geometry[1];
            }
            return true;
        }

        private static String glslTypeOf(PackUniformLayout.UniformType type) {
            return switch (type) {
                case FLOAT -> "float";
                case INT -> "int";
                case UINT -> "uint";
                case VEC2 -> "vec2";
                case VEC3 -> "vec3";
                case VEC4 -> "vec4";
                case IVEC2 -> "ivec2";
                case IVEC3 -> "ivec3";
                case IVEC4 -> "ivec4";
                case MAT2 -> "mat2";
                case MAT3 -> "mat3";
                case MAT4 -> "mat4";
            };
        }

        /**
         * Applies the binding assignment and the uniform fold to a compute
         * source. {@code uboLayout} is null when no fold happens; otherwise
         * {@code foldable} holds the loose-uniform matches to remove.
         */
        private static String assignDescriptorBindings(
                String glsl, List<DeclSpan> descriptors,
                @Nullable PackUniformLayout uboLayout,
                List<LooseSpan> foldable) {
            java.util.Set<Integer> used = new java.util.HashSet<>();
            for (DeclSpan descriptor : descriptors) {
                if (descriptor.explicitBinding() != null) {
                    used.add(descriptor.explicitBinding());
                }
            }
            // The assignment stream: descriptor declarations in source
            // order, with the uniform block entering at the first folded
            // uniform's position.
            List<int[]> stream = new ArrayList<>();
            for (int i = 0; i < descriptors.size(); i++) {
                stream.add(new int[]{descriptors.get(i).start(), i});
            }
            int uboStreamIndex = -1;
            if (uboLayout != null) {
                int uboPosition = foldable.get(0).start();
                uboStreamIndex = 0;
                while (uboStreamIndex < stream.size()
                        && stream.get(uboStreamIndex)[0] < uboPosition) {
                    uboStreamIndex++;
                }
                stream.add(uboStreamIndex, new int[]{uboPosition, -1});
            }
            List<Edit> edits = new ArrayList<>();
            int uboBinding = -1;
            int next = 0;
            for (int[] event : stream) {
                while (used.contains(next)) {
                    next++;
                }
                if (event[1] < 0) {
                    uboBinding = next;
                    used.add(next);
                    continue;
                }
                DeclSpan descriptor = descriptors.get(event[1]);
                if (descriptor.explicitBinding() != null) {
                    continue;
                }
                used.add(next);
                if (descriptor.layoutClose() >= 0) {
                    edits.add(new Edit(descriptor.layoutClose(), descriptor.layoutClose(),
                            ", binding = " + next));
                } else {
                    edits.add(new Edit(descriptor.start(), descriptor.start(),
                            "layout(set = 0, binding = " + next + ") "));
                }
            }
            if (uboLayout != null) {
                for (LooseSpan match : foldable) {
                    edits.add(new Edit(match.start(), match.end(), ""));
                }
                StringBuilder block = new StringBuilder();
                block.append("\nlayout(set = 0, binding = ").append(uboBinding)
                        .append(") uniform FacetPackUniforms {\n");
                for (PackUniformLayout.UniformField field : uboLayout.fields()) {
                    block.append(glslTypeOf(field.type())).append(' ')
                            .append(field.name()).append(";\n");
                }
                block.append("};\n");
                int insertAt = glsl.indexOf('\n');
                insertAt = insertAt < 0 ? 0 : insertAt;
                edits.add(new Edit(insertAt, insertAt, block.toString()));
            }
            edits.sort((a, b) -> Integer.compare(b.start(), a.start()));
            StringBuilder out = new StringBuilder(glsl);
            for (Edit edit : edits) {
                out.replace(edit.start(), edit.end(), edit.text());
            }
            return out.toString();
        }

        /** Descriptor declarations (samplers, images, buffers) with their layout spans. */
        private static List<DeclSpan> scanDescriptorSpans(String glsl) {
            List<DeclSpan> spans = new ArrayList<>();
            java.util.regex.Matcher uniformMatcher = java.util.regex.Pattern.compile(
                    "(?:layout\\s*\\(([^)]*)\\)\\s*)?uniform\\s+(?:(?:lowp|mediump|highp)\\s+)?"
                            + "(?:(?:writeonly|readonly|coherent|volatile|restrict)\\s+)*"
                            + "(?:sampler\\w+|texture\\w+|image\\w+)\\s+\\w+\\s*;").matcher(glsl);
            while (uniformMatcher.find()) {
                spans.add(declSpanOf(uniformMatcher));
            }
            java.util.regex.Matcher bufferMatcher = java.util.regex.Pattern.compile(
                    "(?:layout\\s*\\(([^)]*)\\)\\s*)?buffer\\s+\\w+\\s*\\{[^}]*\\}\\s*\\w+\\s*;")
                    .matcher(glsl);
            while (bufferMatcher.find()) {
                spans.add(declSpanOf(bufferMatcher));
            }
            spans.sort(java.util.Comparator.comparingInt(DeclSpan::start));
            return spans;
        }

        private static DeclSpan declSpanOf(java.util.regex.Matcher matcher) {
            String layout = matcher.group(1);
            if (layout == null) {
                return new DeclSpan(matcher.start(), -1, null);
            }
            Integer binding = null;
            java.util.regex.Matcher bindingMatcher = java.util.regex.Pattern
                    .compile("binding\\s*=\\s*(\\d+)").matcher(layout);
            if (bindingMatcher.find()) {
                binding = Integer.valueOf(bindingMatcher.group(1));
            }
            int layoutClose = matcher.start() + matcher.group(0).indexOf(')');
            return new DeclSpan(matcher.start(), layoutClose, binding);
        }

        /**
         * Names a compute module's descriptors from its own SPIR-V reflection.
         *
         * <p>The executor lays compute descriptors out by the reflected
         * {@code layout(binding = N)} numbers, so the name table must carry those
         * same numbers. The previous scan renumbered declarations from 0 grouped
         * by category (samplers, then images, then buffers), which agrees with
         * the reflected numbering only when the source declares its descriptors
         * in exactly that grouped order - interleaved declarations or explicit
         * {@code layout(binding = ...)} qualifications silently re-pointed names
         * at other descriptors (the VUID-00344 family). Here the reflected
         * descriptors, sorted by binding, are paired with the declarations in
         * source order - glslang assigns unqualified bindings in declaration
         * order, and qualified declarations keep source order in every pack
         * audited - and each pair takes the reflected binding and kind. When the
         * counts disagree the pairing falls back to per-kind order and drops
         * the unmatched tail with a warning instead of guessing.
         */
        private static java.util.List<NamedDescriptorBinding> computeNamedBindings(
                String glsl, int[] words) {
            List<DeclaredName> declared = scanComputeDeclarations(glsl);
            List<org.soutalab.facet.vulkan.pack.SpirvReflection.DescriptorVariable> reflected =
                    new ArrayList<>(org.soutalab.facet.vulkan.pack.SpirvReflection
                            .reflect(words).descriptors());
            reflected.sort(java.util.Comparator.comparingInt(
                    org.soutalab.facet.vulkan.pack.SpirvReflection.DescriptorVariable::binding));
            List<NamedDescriptorBinding> named = new ArrayList<>();
            if (declared.size() == reflected.size()) {
                for (int i = 0; i < declared.size(); i++) {
                    var variable = reflected.get(i);
                    named.add(new NamedDescriptorBinding(
                            declared.get(i).name(), variable.binding(),
                            kindOf(variable.kind()), declared.get(i).shadowSampler()));
                }
                return List.copyOf(named);
            }
            org.soutalab.facet.shader.ShaderLogger.LOGGER.warn(
                    "Compute descriptor census mismatch: {} declarations in source,"
                            + " {} descriptors in reflection; pairing per kind",
                    declared.size(), reflected.size());
            java.util.Map<DescriptorBindingPlan.Kind, List<DeclaredName>> declaredByKind =
                    new java.util.EnumMap<>(DescriptorBindingPlan.Kind.class);
            for (DeclaredName declaration : declared) {
                declaredByKind.computeIfAbsent(declaration.kind(), kind -> new ArrayList<>())
                        .add(declaration);
            }
            java.util.Map<DescriptorBindingPlan.Kind, Integer> consumed =
                    new java.util.EnumMap<>(DescriptorBindingPlan.Kind.class);
            for (var variable : reflected) {
                DescriptorBindingPlan.Kind kind = kindOf(variable.kind());
                List<DeclaredName> candidates = declaredByKind.getOrDefault(kind, List.of());
                int index = consumed.getOrDefault(kind, 0);
                if (index < candidates.size()) {
                    named.add(new NamedDescriptorBinding(
                            candidates.get(index).name(), variable.binding(), kind,
                            candidates.get(index).shadowSampler()));
                    consumed.put(kind, index + 1);
                }
            }
            return List.copyOf(named);
        }

        private static DescriptorBindingPlan.Kind kindOf(
                org.soutalab.facet.vulkan.pack.SpirvReflection.DescriptorKind kind) {
            return switch (kind) {
                case UNIFORM_BUFFER -> DescriptorBindingPlan.Kind.UNIFORM_BUFFER;
                case STORAGE_BUFFER -> DescriptorBindingPlan.Kind.STORAGE_BUFFER;
                case COMBINED_IMAGE_SAMPLER -> DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER;
                case SAMPLED_IMAGE -> DescriptorBindingPlan.Kind.SAMPLED_IMAGE;
                case STORAGE_IMAGE -> DescriptorBindingPlan.Kind.STORAGE_IMAGE;
                case SAMPLER -> DescriptorBindingPlan.Kind.SAMPLER;
            };
        }

        /** One descriptor declaration of a compute source, in source order. */
        private record DeclaredName(String name, DescriptorBindingPlan.Kind kind,
                                    boolean shadowSampler) {
        }

        /**
         * Scans a compute source's descriptor declarations in source order: plain
         * {@code uniform} samplers / images / blocks and {@code buffer} blocks.
         * Only the names and flavours are kept; the binding numbers come from
         * reflection (see {@link #computeNamedBindings}).
         */
        private static List<DeclaredName> scanComputeDeclarations(String glsl) {
            // One pass in true source order over both descriptor declaration
            // forms: the pairing in computeNamedBindings is positional, so a
            // buffer block declared between two samplers must sit between
            // them here too - collecting the forms in separate passes would
            // re-point every name after the first interleaved buffer.
            // Memory qualifiers (writeonly / readonly / ...) ride between the
            // uniform keyword and the type in real pack sources.
            List<DeclaredName> declared = new ArrayList<>();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "(?:layout\\s*\\([^)]*\\)\\s*)?uniform\\s+(?:(?:lowp|mediump|highp)\\s+)?"
                            + "(?:(?:writeonly|readonly|coherent|volatile|restrict)\\s+)*"
                            + "(\\w+)\\s+(\\w+)\\s*;"
                            + "|(?:layout\\s*\\([^)]*\\)\\s*)?buffer\\s+\\w+\\s*"
                            + "\\{[^}]*\\}\\s*(\\w+)\\s*;").matcher(glsl);
            while (matcher.find()) {
                if (matcher.group(3) != null) {
                    declared.add(new DeclaredName(matcher.group(3),
                            DescriptorBindingPlan.Kind.STORAGE_BUFFER, false));
                    continue;
                }
                String type = matcher.group(1);
                String name = matcher.group(2);
                if (type.startsWith("sampler") || type.startsWith("texture")) {
                    declared.add(new DeclaredName(name,
                            DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                            type.contains("Shadow")));
                } else if (type.startsWith("image")) {
                    declared.add(new DeclaredName(name,
                            DescriptorBindingPlan.Kind.STORAGE_IMAGE, false));
                }
            }
            return declared;
        }

        private static java.util.List<NamedDescriptorBinding> namedBindings(
                ModGlslTranslator.Result lowered) {
            java.util.List<NamedDescriptorBinding> named = new ArrayList<>();
            for (ModGlslTranslator.SamplerBinding sampler : lowered.samplers()) {
                named.add(new NamedDescriptorBinding(
                        sampler.name(), sampler.binding(),
                        DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                        sampler.type().contains("Shadow")));
            }
            for (ModGlslTranslator.ImageBinding image : lowered.images()) {
                named.add(new NamedDescriptorBinding(
                        image.name(), image.binding(),
                        DescriptorBindingPlan.Kind.STORAGE_IMAGE));
            }
            return named;
        }

        private static int[] bytesToWords(byte[] bytes) {
            if (bytes == null || bytes.length == 0 || (bytes.length & 3) != 0) {
                throw new IllegalStateException("SPIR-V byte output has invalid length: "
                        + (bytes == null ? -1 : bytes.length));
            }
            int[] words = new int[bytes.length >>> 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
            return words;
        }

        private static DescriptorBindingPlan buildDescriptorPlan(
                ModGlslTranslator.Result lowered, boolean hasGeometry) {
            List<DescriptorBindingPlan.Binding> bindings = new ArrayList<>();
            EnumSet<ShaderStage> graphicsStages = hasGeometry
                    ? EnumSet.of(ShaderStage.VERTEX, ShaderStage.GEOMETRY, ShaderStage.FRAGMENT)
                    : EnumSet.of(ShaderStage.VERTEX, ShaderStage.FRAGMENT);

            for (ModGlslTranslator.SamplerBinding sampler : lowered.samplers()) {
                bindings.add(new DescriptorBindingPlan.Binding(
                        sampler.binding(),
                        DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                        graphicsStages,
                        1));
            }
            for (ModGlslTranslator.ImageBinding image : lowered.images()) {
                // The same stage set as the samplers: an image may be declared
                // in any graphics stage (the vertex and geometry stages
                // included), and the lowering's common header declares every
                // image in every stage's text, so the plan carries the full
                // graphics set rather than the fragment-only set the 2D-only
                // lowering assumed.
                bindings.add(new DescriptorBindingPlan.Binding(
                        image.binding(),
                        DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                        graphicsStages,
                        1));
            }
            if (lowered.uniformsViaBuffer() || lowered.uniformBlockSize() > 0) {
                int uboBinding = lowered.samplers().size() + lowered.images().size();
                bindings.add(new DescriptorBindingPlan.Binding(
                        uboBinding,
                        DescriptorBindingPlan.Kind.UNIFORM_BUFFER,
                        graphicsStages,
                        1));
            }
            return new DescriptorBindingPlan(bindings);
        }
    };
}
