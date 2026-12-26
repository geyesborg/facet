package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_NEVER;

/**
 * Core-owned registry of native fullscreen shader passes (Phase 0).
 * <p>
 * Passes registered here compile directly via {@link ModShaderCompiler} and execute through {@link PassExecutor}.
 * Nothing here routes through the legacy GL capture entrance, and its counters stay separate from the
 * capture entrance's program/refusal census.
 */
public final class NativePassRegistry {

    /** Frame execution points where registered native passes may run. */
    public enum PassStage {
        AFTER_SHADOW,
        AFTER_TERRAIN_SOLID,
        AFTER_TERRAIN_TRANSLUCENT,
        BEFORE_PRESENT;

        /** Parses a stage name strictly; rejects null, blank or unknown names. */
        public static PassStage parse(String name) {
            // Name whitespace is ASCII (see asciiTrim below): a
            // Unicode-whitespace/FS-GS-RS-US-only name is a literal
            // invalid stage, not a blank one; String.isBlank also
            // reads those forms as blank.
            if (name == null || asciiTrim(name).isEmpty()) {
                throw new IllegalArgumentException("pass stage must not be blank");
            }
            try {
                return valueOf(asciiUpper(asciiTrim(name)));
            } catch (IllegalArgumentException unknown) {
                throw new IllegalArgumentException("invalid pass stage: " + name, unknown);
            }
        }

        // Name whitespace is ASCII: String.trim would also strip control
        // pads and land a control-padded stage as canonical.
        private static String asciiTrim(String value) {
            int start = 0;
            int end = value.length();
            while (start < end && isAsciiWhitespace(value.charAt(start))) {
                start++;
            }
            while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
                end--;
            }
            return value.substring(start, end);
        }

        // Stage names are ASCII: String.toUpperCase also folds Unicode
        // case (long s to S, dotless i to I), which would canonicalise a
        // mistyped stage spelling instead of refusing it.
        private static String asciiUpper(String value) {
            StringBuilder out = null;
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c >= 'a' && c <= 'z') {
                    if (out == null) {
                        out = new StringBuilder(value.length()).append(value, 0, i);
                    }
                    out.append((char) (c - ('a' - 'A')));
                } else if (out != null) {
                    out.append(c);
                }
            }
            return out == null ? value : out.toString();
        }

        private static boolean isAsciiWhitespace(char c) {
            return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\u000c';
        }
    }

    /** Pipeline blend, depth and cull state for a native fullscreen pass. */
    public record PassState(
            VulkanColorBlendState colorBlend,
            boolean depthTest,
            boolean depthWrite,
            int depthCompareOp,
            int cull,
            int pushBytes) {
        public PassState {
            if (colorBlend == null) {
                throw new IllegalArgumentException("colorBlend must not be null");
            }
            if (pushBytes < 0) {
                throw new IllegalArgumentException("pushBytes must be >= 0, got " + pushBytes);
            }
            // pushBytes reaches VkPushConstantRange.size raw
            // (FullscreenPassPipeline), where Vulkan requires the size to
            // be a multiple of 4; refuse an unaligned count here, where
            // the state is frozen, instead of at pipeline-layout
            // creation. The size ceiling itself is the selected device's
            // maxPushConstantsSize, so no fixed cap belongs here.
            if ((pushBytes & 3) != 0) {
                throw new IllegalArgumentException(
                        "pushBytes must be a multiple of 4, got " + pushBytes);
            }
            // depthCompareOp reaches VkPipelineDepthStencilStateCreateInfo
            // raw (FullscreenPassPipeline), where only the VkCompareOp
            // range is valid; refuse anything outside it here, where the
            // state is frozen, instead of at pipeline creation.
            if (depthCompareOp < VK_COMPARE_OP_NEVER || depthCompareOp > VK_COMPARE_OP_ALWAYS) {
                throw new IllegalArgumentException(
                        "depthCompareOp must be a VkCompareOp (" + VK_COMPARE_OP_NEVER + ".."
                                + VK_COMPARE_OP_ALWAYS + "), got " + depthCompareOp);
            }
            // cull is a VulkanCullState encoding (mode bits plus the
            // winding bit). vkCullMode/vkFrontFace mask it, so bits
            // outside the encoding would silently alias another state,
            // and the winding bit alone (encode discards the winding
            // when culling is off, so it never produces that value)
            // would key a second pipeline for the culling-off state.
            if (cull < VulkanCullState.NONE
                    || cull > (VulkanCullState.FRONT_AND_BACK | VulkanCullState.FRONT_FACE_CW)
                    || cull == VulkanCullState.FRONT_FACE_CW) {
                throw new IllegalArgumentException(
                        "cull must be a VulkanCullState encoding, got " + cull);
            }
        }

        public static PassState opaqueFullscreen() {
            return new PassState(
                    VulkanColorBlendState.of(false, 0, 0, 0, 0, VK_BLEND_OP_ADD, VK_BLEND_OP_ADD,
                            VulkanColorBlendState.allChannels()),
                    false, false, VK_COMPARE_OP_ALWAYS, VulkanCullState.NONE, 0);
        }

        public static PassState alphaBlendFullscreen() {
            return new PassState(VulkanColorBlendState.legacy(), false, false, VK_COMPARE_OP_ALWAYS,
                    VulkanCullState.NONE, 0);
        }
    }

    /** Declaration of one native pass. */
    public record NativePassSpec(
            String name,
            String vertexGlsl,
            String fragmentGlsl,
            List<String> inputTargets,
            String outputTarget,
            PassState state,
            PassStage stage) {
        public NativePassSpec {
            if (name == null || isAsciiBlank(name)) {
                throw new IllegalArgumentException("pass name must not be blank");
            }
            if (vertexGlsl == null || vertexGlsl.isBlank()) {
                throw new IllegalArgumentException("vertex GLSL must not be blank for pass " + name);
            }
            if (fragmentGlsl == null || fragmentGlsl.isBlank()) {
                throw new IllegalArgumentException("fragment GLSL must not be blank for pass " + name);
            }
            if (inputTargets == null) {
                throw new IllegalArgumentException("inputTargets must not be null for pass " + name);
            }
            for (String input : inputTargets) {
                if (input == null || isAsciiBlank(input)) {
                    throw new IllegalArgumentException("input target name must not be blank for pass " + name);
                }
            }
            inputTargets = List.copyOf(inputTargets);
            if (outputTarget == null || isAsciiBlank(outputTarget)) {
                throw new IllegalArgumentException("outputTarget must not be blank for pass " + name);
            }
            if (state == null) {
                throw new IllegalArgumentException("state must not be null for pass " + name);
            }
            if (stage == null) {
                throw new IllegalArgumentException("invalid pass stage: null");
            }
        }
    }

    // Name whitespace is ASCII: a Unicode-whitespace/FS-GS-RS-US-only
    // pass or target name is a literal name (which then misses its
    // target lookup), not a blank one; String.isBlank also reads those
    // forms as blank. GLSL bodies above keep the String.isBlank seat.
    private static boolean isAsciiBlank(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n' && c != '\u000b' && c != '\u000c') {
                return false;
            }
        }
        return true;
    }

    /** Registered pass along with its SPIR-V compilation outcome. */
    public static final class RegisteredPass {
        private final NativePassSpec spec;
        private final byte[] vertexSpirv;
        private final byte[] fragmentSpirv;
        private final String compileFailure;

        RegisteredPass(NativePassSpec spec, byte[] vertexSpirv, byte[] fragmentSpirv, String compileFailure) {
            this.spec = spec;
            this.vertexSpirv = vertexSpirv;
            this.fragmentSpirv = fragmentSpirv;
            this.compileFailure = compileFailure;
        }

        public NativePassSpec spec() {
            return this.spec;
        }

        public boolean compiled() {
            return this.vertexSpirv != null && this.fragmentSpirv != null;
        }

        public byte[] vertexSpirv() {
            return this.vertexSpirv;
        }

        public byte[] fragmentSpirv() {
            return this.fragmentSpirv;
        }

        public String compileFailure() {
            return this.compileFailure;
        }
    }

    @FunctionalInterface
    interface StageCompiler {
        byte[] compile(String source, boolean vertex);
    }

    private final RenderTargetRegistry targetRegistry;
    private final StageCompiler compiler;
    private final Map<String, RegisteredPass> passes = new LinkedHashMap<>();
    private final Map<PassStage, List<RegisteredPass>> passesByStage = new EnumMap<>(PassStage.class);
    private final Set<String> claimedOutputs = new HashSet<>();

    private int compiledPrograms;
    private int compileRefusals;
    private long executions;
    private long executionRefusals;
    private String lastFailure = "none";

    public NativePassRegistry(RenderTargetRegistry targetRegistry) {
        this(targetRegistry, ModShaderCompiler::compile);
    }

    NativePassRegistry(RenderTargetRegistry targetRegistry, StageCompiler compiler) {
        if (targetRegistry == null) {
            throw new IllegalArgumentException("targetRegistry must not be null");
        }
        this.targetRegistry = targetRegistry;
        this.compiler = compiler != null ? compiler : ModShaderCompiler::compile;
        for (PassStage stage : PassStage.values()) {
            this.passesByStage.put(stage, List.of());
        }
    }

    /**
     * Validates and registers one native pass, compiling its GLSL stages to SPIR-V immediately.
     * <p>
     * Structural errors (undeclared input/output targets, double-written output target, invalid stage, duplicate name)
     * throw {@link IllegalArgumentException}. Shader compilation failures do not throw: the pass is retained as
     * refused, counted under {@link #compileRefusalCount()}, and skipped during execution.
     */
    public RegisteredPass register(NativePassSpec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("pass spec must not be null");
        }
        if (this.passes.containsKey(spec.name())) {
            throw new IllegalArgumentException("duplicate native pass: " + spec.name());
        }
        for (String input : spec.inputTargets()) {
            if (!this.targetRegistry.hasNamedTarget(input)) {
                throw new IllegalArgumentException("undeclared input target '" + input + "' for pass " + spec.name());
            }
            if (input.equals(spec.outputTarget())) {
                throw new IllegalArgumentException(
                        "output target '" + spec.outputTarget() + "' cannot also be an input for pass " + spec.name());
            }
        }
        if (!this.targetRegistry.hasNamedTarget(spec.outputTarget())) {
            throw new IllegalArgumentException(
                    "undeclared output target '" + spec.outputTarget() + "' for pass " + spec.name());
        }
        if (this.claimedOutputs.contains(spec.outputTarget())) {
            throw new IllegalArgumentException(
                    "double write to output target '" + spec.outputTarget() + "' by pass " + spec.name());
        }

        byte[] vertexSpirv = null;
        byte[] fragmentSpirv = null;
        String failure = null;
        try {
            vertexSpirv = this.compiler.compile(spec.vertexGlsl(), true);
            fragmentSpirv = this.compiler.compile(spec.fragmentGlsl(), false);
            if (vertexSpirv == null || vertexSpirv.length == 0 || fragmentSpirv == null || fragmentSpirv.length == 0) {
                vertexSpirv = null;
                fragmentSpirv = null;
                failure = "compiler returned empty SPIR-V";
            }
        } catch (RuntimeException | LinkageError compileError) {
            vertexSpirv = null;
            fragmentSpirv = null;
            failure = compileError.getMessage() == null ? compileError.getClass().getSimpleName()
                    : compileError.getMessage();
        }

        RegisteredPass registered = new RegisteredPass(spec, vertexSpirv, fragmentSpirv, failure);
        this.passes.put(spec.name(), registered);
        // Copy-on-write: the stage table handed to the executor is an
        // immutable snapshot, replaced whole here (register is a cold
        // path) instead of mutated under a reader. passesFor used to
        // return an unmodifiable view of this live list, so a list a
        // caller held grew on the next register and emptied on clear.
        List<RegisteredPass> stagePasses = new ArrayList<>(this.passesByStage.get(spec.stage()));
        stagePasses.add(registered);
        this.passesByStage.put(spec.stage(), List.copyOf(stagePasses));
        this.claimedOutputs.add(spec.outputTarget());

        if (registered.compiled()) {
            this.compiledPrograms++;
        } else {
            this.compileRefusals++;
            this.lastFailure = spec.name() + ": " + failure;
        }
        return registered;
    }

    public boolean hasPasses() {
        return !this.passes.isEmpty();
    }

    public boolean hasPassesFor(PassStage stage) {
        return stage != null && !this.passesByStage.get(stage).isEmpty();
    }

    /**
     * The stage's passes in registration order, as an immutable snapshot:
     * a later {@link #register} or {@link #clear()} replaces the table
     * instead of moving a list a caller already holds, so the executor's
     * per-frame iteration allocates nothing and cannot meet a
     * concurrent modification from the registry's own writes.
     */
    public List<RegisteredPass> passesFor(PassStage stage) {
        if (stage == null) {
            return List.of();
        }
        return this.passesByStage.get(stage);
    }

    public RegisteredPass pass(String name) {
        return name == null ? null : this.passes.get(name);
    }

    public int registeredCount() {
        return this.passes.size();
    }

    public int compiledCount() {
        return this.compiledPrograms;
    }

    public int compileRefusalCount() {
        return this.compileRefusals;
    }

    public long executionCount() {
        return this.executions;
    }

    public long executionRefusalCount() {
        return this.executionRefusals;
    }

    public String lastFailure() {
        return this.lastFailure;
    }

    void noteExecution() {
        this.executions++;
    }

    void noteExecutionRefusal(String passName, String reason) {
        this.executionRefusals++;
        this.lastFailure = passName + ": " + reason;
    }

    /** Emits the native pass census line, completely separate from the capture entrance counters. */
    public String censusLine(String trigger) {
        return "[Facet] FACET_NATIVE_PASS via=" + trigger
                + " registered=" + this.passes.size()
                + " compiled=" + this.compiledPrograms
                + " compileRefusals=" + this.compileRefusals
                + " executed=" + this.executions
                + " execRefusals=" + this.executionRefusals
                + " lastFailure=[" + this.lastFailure + "]";
    }

    public void clear() {
        this.passes.clear();
        for (PassStage stage : PassStage.values()) {
            this.passesByStage.put(stage, List.of());
        }
        this.claimedOutputs.clear();
        this.compiledPrograms = 0;
        this.compileRefusals = 0;
        this.executions = 0L;
        this.executionRefusals = 0L;
        this.lastFailure = "none";
    }
}
