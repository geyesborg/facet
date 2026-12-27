/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 * Packs all built-in shader pack uniforms and stareval custom uniforms into a single std140 UBO
 * layout (PackExecutionPlan.PackUniformLayout) and writes them into an FFM MemorySegment once per
 * frame — eliminating per-draw glUniform* calls entirely (V040-FINAL-PLAN section 2.2 P0 & 2.3).
 */
package org.soutalab.facet.shader.uniforms;

import org.joml.Matrix3f;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2i;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.PackStageSlice;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout.UniformField;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout.UniformType;
import org.soutalab.facet.shader.model.FloatSupplier;
import org.soutalab.facet.shader.model.UniformHolder;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.parsing.BiomeCategories;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class Std140UniformPacker {

    @FunctionalInterface
    private interface FieldWriter {
        void write(MemorySegment segment, int offset, FrameContext ctx, ShaderFrameState state,
                   PackStageSlice slice);
    }

    private record BoundField(UniformField field, FieldWriter writer, boolean stageDependent) {
    }

    private final PackUniformLayout layout;
    private final BoundField[] boundFields;
    private final BoundField[] stageDependentFields;
    private final CustomUniforms customUniforms;
    /**
     * The harvested extra members no writer supplies (R-218): neither a
     * builtin, nor a stareval custom, nor a pack-declared constant
     * initializer - they carry the zero writer, and their names are retained
     * here, in harvest order, so a pack compile can report exactly which
     * declared members read defined zeros instead of supplied values.
     */
    private final List<String> unsuppliedUniforms;
    /**
     * The frame the stareval custom uniforms were last evaluated for (hunt H1-07):
     * {@link #writeFrame} runs once per frame (with secondary slices patched via
     * {@link #patchStageSlice}); an unconditional {@code updateAll()} per write would make
     * {@code smooth(...)} converge too fast or hand different {@code smooth()} /
     * {@code random()} values within the same frame. Frame ids are non-negative
     * ({@link FrameContext}), so -1 is "never".
     */
    private long customUniformsFrameId = -1L;

    /**
     * The active-state holder the stareval builtin inputs read through
     * (issue #4290). The inputs are registered once, at pack compile time,
     * against the live {@code ShaderFrameState}; on the default-ON pack
     * worker path {@link #writeFrame} instead records a frozen copy of the
     * frame, so the holder is pointed at the {@code state} handed to
     * {@code writeFrame} for the duration of
     * {@link CustomUniforms#updateAll()} and restored afterwards. Custom
     * uniforms therefore evaluate against exactly the same frame state -
     * frozen built-ins, rebased shadow matrices and the polled
     * {@code centerDepthSmooth} included - as the built-in UBO fields the
     * same {@code writeFrame} writes, instead of racing the main thread's
     * next-frame mutations of the live state.
     */
    static final class ActiveState {
        ShaderFrameState state;
        // Scratch carriers for the derived stareval inputs (camera split forms, eye
        // brightness, atlas extent): the fixed-input holder copies a supplied vector
        // into its own cache immediately and never retains it, so one scratch per
        // shape shared across a frame's updates keeps updateAll allocation-free.
        final Vector3d scratchVec3d = new Vector3d();
        final Vector3f scratchVec3f = new Vector3f();
        final Vector2i scratchVec2i = new Vector2i();
        final Vector3i scratchVec3i = new Vector3i();

        ActiveState(ShaderFrameState initial) {
            this.state = Objects.requireNonNull(initial, "initial state");
        }
    }

    private final ActiveState activeState;

    private Std140UniformPacker(PackUniformLayout layout, List<BoundField> boundFields,
                                CustomUniforms customUniforms, List<String> unsuppliedUniforms) {
        this(layout, boundFields, customUniforms, unsuppliedUniforms, null);
    }

    private Std140UniformPacker(PackUniformLayout layout, List<BoundField> boundFields,
                                CustomUniforms customUniforms, List<String> unsuppliedUniforms,
                                ActiveState activeState) {
        this.layout = layout;
        this.boundFields = boundFields.toArray(new BoundField[0]);
        List<BoundField> sliced = new ArrayList<>();
        for (BoundField bf : boundFields) {
            if (bf.stageDependent) {
                sliced.add(bf);
            }
        }
        this.stageDependentFields = sliced.toArray(new BoundField[0]);
        this.customUniforms = customUniforms;
        this.unsuppliedUniforms = List.copyOf(unsuppliedUniforms);
        this.activeState = activeState;
    }

    public PackUniformLayout layout() {
        return layout;
    }

    /**
     * The names of the harvested extra members that fell to the zero writer
     * unsupplied (see the field's doc), in harvest order. Empty when every
     * harvested member is supplied by a builtin, a custom or an initializer.
     */
    public List<String> unsuppliedUniforms() {
        return unsuppliedUniforms;
    }

    /** The count of {@link #unsuppliedUniforms()}. */
    public int unsuppliedUniformCount() {
        return unsuppliedUniforms.size();
    }

    public CustomUniforms customUniforms() {
        return customUniforms;
    }

    /**
     * Evaluates all stareval custom uniforms and writes every built-in and custom uniform into
     * {@code packUniformUbo} in a single sequential pass, as the gbuffer stage reads them.
     */
    public void writeFrame(MemorySegment packUniformUbo, FrameContext ctx, ShaderFrameState state) {
        writeFrame(packUniformUbo, ctx, state, PackStageSlice.GBUFFER);
    }

    /**
     * As {@link #writeFrame(MemorySegment, FrameContext, ShaderFrameState)}, writing the
     * block as the given stage reads it: the fixed-function matrix aliases
     * ({@code iris_ModelViewMatrix} and family) take the stage's own matrices, while every
     * explicitly named field keeps the same value in every slice (see {@link PackStageSlice}).
     */
    public void writeFrame(MemorySegment packUniformUbo, FrameContext ctx, ShaderFrameState state,
                           PackStageSlice slice) {
        Objects.requireNonNull(packUniformUbo, "packUniformUbo");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(slice, "slice");
        if (packUniformUbo.byteSize() < layout.blockSizeBytes()) {
            throw new IllegalArgumentException("packUniformUbo size " + packUniformUbo.byteSize()
                    + " is smaller than layout blockSizeBytes " + layout.blockSizeBytes());
        }
        if (customUniforms != null && ctx.frameId() != customUniformsFrameId) {
            if (activeState != null) {
                // Issue #4290: evaluate the custom uniforms against the
                // state this write is for (the frozen frame state on the
                // pack worker path), not the live state the inputs were
                // registered against. Restored in finally so a throwing
                // evaluation cannot leave the holder pointing at a stale
                // frozen frame for the next caller.
                ShaderFrameState previous = activeState.state;
                activeState.state = state;
                try {
                    customUniforms.updateAll();
                } finally {
                    activeState.state = previous;
                }
            } else {
                customUniforms.updateAll();
            }
            customUniformsFrameId = ctx.frameId();
        }
        for (BoundField bf : boundFields) {
            bf.writer.write(packUniformUbo, bf.field.offsetBytes(), ctx, state, slice);
        }
    }

    /**
     * Populates {@code targetSliceUbo} for a secondary stage slice ({@link PackStageSlice#SHADOW}
     * or {@link PackStageSlice#FULLSCREEN}) by copying the already-packed
     * {@link PackStageSlice#GBUFFER} block and overwriting only the stage-dependent matrix/vector
     * fields (V040-FINAL-PLAN §2.2 P0: single full uniform pack per frame).
     */
    public void patchStageSlice(MemorySegment targetSliceUbo, MemorySegment baseGbufferUbo,
                                FrameContext ctx, ShaderFrameState state, PackStageSlice slice) {
        Objects.requireNonNull(targetSliceUbo, "targetSliceUbo");
        Objects.requireNonNull(baseGbufferUbo, "baseGbufferUbo");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(slice, "slice");
        int blockSize = layout.blockSizeBytes();
        if (targetSliceUbo.byteSize() < blockSize || baseGbufferUbo.byteSize() < blockSize) {
            throw new IllegalArgumentException("packUniformUbo size smaller than layout blockSizeBytes "
                    + blockSize);
        }
        if (targetSliceUbo != baseGbufferUbo) {
            MemorySegment.copy(baseGbufferUbo, 0L, targetSliceUbo, 0L, blockSize);
        }
        for (BoundField bf : stageDependentFields) {
            bf.writer.write(targetSliceUbo, bf.field.offsetBytes(), ctx, state, slice);
        }
    }

    /** Number of stage-dependent fields patched by {@link #patchStageSlice}. */
    int stageDependentFieldCount() {
        return stageDependentFields.length;
    }

    /**
     * Builds the complete standard Iris/OptiFine built-in uniform set plus all exported stareval
     * custom uniforms from {@code customUniformsBuilder}, packed into one std140 block.
     */
    public static Std140UniformPacker buildStandard(
            CustomUniforms.Builder customUniformsBuilder,
            ShaderFrameState liveStateRef) {
        return buildStandard(customUniformsBuilder, liveStateRef, List.of());
    }

    /**
     * One uniform member a pack program carries that neither the standard set nor the
     * pack's stareval exports cover: harvested from the program by the pack compiler
     * and appended to the layout after the custom uniforms, in harvest order. The
     * executor binds this one layout for every program of the pack, so a member the
     * layout does not carry has no defined bytes at all; a harvested member's writer
     * is the zero writer, the value GL itself presents for a uniform the host never
     * sets (which is exactly a pack-declared uniform with no stareval definition).
     * {@code alignmentBytes} / {@code sizeBytes} are the member's std140 geometry as
     * the lowering computes it (arrays included), which the field type alone cannot
     * express.
     * <p>
     * A member whose declaration carries a constant initializer
     * ({@code uniform float declaredLevel = 192.0;}) is the one exception: GL presents
     * the initializer's value until a host write replaces it, and the host never
     * writes these members, so the initializer IS the member's defined value. Such a
     * member carries it in {@code defaultValue} - the lowering's evaluated components
     * (see {@code ModGlslTranslator}'s uniform defaults), in component order,
     * matrices column by column, one element after another for arrays - and its
     * writer is the constant writer instead of the zero writer. {@code defaultValue}
     * is null when no program of the pack declares an initializer for the name; when
     * several do, the harvest keeps the first, like it keeps the first member.
     */
    public record ExtraUniform(String name, UniformType type, int alignmentBytes, int sizeBytes,
                               int arrayLength, float[] defaultValue) {
        public ExtraUniform {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            if (alignmentBytes <= 0 || sizeBytes <= 0) {
                throw new IllegalArgumentException("extra uniform extent must be positive");
            }
            if (arrayLength < 0) {
                throw new IllegalArgumentException("extra uniform array length must not be negative");
            }
            if (defaultValue != null) {
                int expected = componentsOf(type) * Math.max(arrayLength, 1);
                if (defaultValue.length != expected) {
                    throw new IllegalArgumentException("extra uniform " + name + " carries "
                            + defaultValue.length + " default components for " + type
                            + (arrayLength > 0 ? "[" + arrayLength + "]" : "")
                            + ", which takes " + expected);
                }
                defaultValue = defaultValue.clone();
            }
        }

        /** A member with no declared initializer: the zero writer defines its bytes. */
        public ExtraUniform(String name, UniformType type, int alignmentBytes, int sizeBytes) {
            this(name, type, alignmentBytes, sizeBytes, 0, null);
        }

        @Override
        public float[] defaultValue() {
            return defaultValue == null ? null : defaultValue.clone();
        }

        /** The scalar components one element of {@code type} carries (matrices: all of them). */
        static int componentsOf(UniformType type) {
            return switch (type) {
                case FLOAT, INT, UINT, DOUBLE -> 1;
                case VEC2, IVEC2, DVEC2 -> 2;
                case VEC3, IVEC3, DVEC3 -> 3;
                case VEC4, IVEC4, DVEC4 -> 4;
                case MAT2, DMAT2 -> 4;
                case MAT2X3, MAT3X2, DMAT2X3, DMAT3X2 -> 6;
                case MAT2X4, MAT4X2, DMAT2X4, DMAT4X2 -> 8;
                case MAT3, DMAT3 -> 9;
                case MAT3X4, MAT4X3, DMAT3X4, DMAT4X3 -> 12;
                case MAT4, DMAT4 -> 16;
            };
        }
    }

    /**
     * As {@link #buildStandard(CustomUniforms.Builder, ShaderFrameState)}, with the
     * pack's harvested extra members (see {@link ExtraUniform}) appended after the
     * custom uniforms. An extra whose name a standard or custom field already
     * carries is skipped: the registered writer wins, and the lowering's size check
     * then holds the program's declaration to the registered field's size.
     */
    public static Std140UniformPacker buildStandard(
            CustomUniforms.Builder customUniformsBuilder,
            ShaderFrameState liveStateRef,
            List<ExtraUniform> extraUniforms) {
        Builder b = new Builder();
        registerBuiltins(b);

        CustomUniforms compiledCustom = null;
        ActiveState activeState = null;
        if (customUniformsBuilder != null) {
            activeState = new ActiveState(liveStateRef);
            ActiveState active = activeState;
            compiledCustom = customUniformsBuilder.build(
                    holder -> registerBuiltinInputsForStareval(holder, active));
            for (CachedUniform cu : compiledCustom.getExportedUniforms()) {
                b.addCustom(cu);
            }
        }
        if (extraUniforms != null) {
            List<String> unsupplied = new ArrayList<>();
            for (ExtraUniform extra : extraUniforms) {
                float[] declared = extra.defaultValue();
                if (declared != null) {
                    b.addConstantSized(extra.name(), extra.type(), extra.alignmentBytes(),
                            extra.sizeBytes(), extra.arrayLength(), declared);
                } else {
                    // An extra whose name no builtin or custom registered
                    // falls to the zero writer unsupplied (R-218): retain
                    // the name so the compile can report it. An extra whose
                    // name IS registered keeps the registered writer and is
                    // supplied by definition.
                    if (!b.hasField(extra.name())) {
                        unsupplied.add(extra.name());
                    }
                    b.addZeroSized(extra.name(), extra.type(), extra.alignmentBytes(),
                            extra.sizeBytes(), extra.arrayLength());
                }
            }
            b.unsuppliedUniforms(unsupplied);
        }
        return b.build(compiledCustom, activeState);
    }

    private static void registerBuiltinInputsForStareval(UniformHolder h, ActiveState active) {
        UniformUpdateFrequency perFrame = UniformUpdateFrequency.PER_FRAME;
        h.uniform1f(perFrame, "viewWidth", () -> (float) active.state.viewWidth);
        h.uniform1f(perFrame, "viewHeight", () -> (float) active.state.viewHeight);
        h.uniform1f(perFrame, "aspectRatio", (FloatSupplier) () -> active.state.aspectRatio());
        h.uniform1i(perFrame, "worldTime", (IntSupplier) () -> active.state.worldTimeOfDay());
        h.uniform1f(perFrame, "worldTimeSmooth", (FloatSupplier) () -> active.state.worldTimeSmoothOrRaw());
        h.uniform1f(perFrame, "worldAgeSmooth", (FloatSupplier) () -> active.state.worldAgeSmoothOrRaw());
        h.uniform1i(perFrame, "worldDay", () -> active.state.worldDay);
        // The wall-clock set Iris feeds per tick (IrisTimeUniforms):
        // currentDate/currentTime as ivec3, currentYearTime as ivec2 of
        // (seconds into year, seconds remaining in year). Unsupplied until
        // now - a declaring pack read the harvest's zeros.
        h.uniform3i(perFrame, "currentDate", () -> active.state.currentDate);
        h.uniform3i(perFrame, "currentTime", () -> active.state.currentTime);
        h.uniform2i(perFrame, "currentYearTime", () -> active.state.currentYearTime);
        h.uniform1i(perFrame, "moonPhase", () -> active.state.moonPhase);
        h.uniform1f(perFrame, "sunAngle", () -> active.state.sunAngle);
        h.uniform1f(perFrame, "shadowAngle", () -> active.state.shadowAngle);
        h.uniform1f(perFrame, "skyAngle", () -> active.state.skyAngle);
        h.uniform1f(perFrame, "frameTime", () -> active.state.frameTime);
        h.uniform1f(perFrame, "frameTimeCounter", () -> active.state.frameTimeCounter);
        h.uniform1i(perFrame, "frameCounter", () -> active.state.frameCounter);
        h.uniform1f(perFrame, "rainStrength", () -> active.state.rainStrength);
        h.uniform1f(perFrame, "wetness", () -> active.state.wetness);
        h.uniform1f(perFrame, "thunderStrength", () -> active.state.thunderStrength);
        h.uniform1i(perFrame, "isEyeInWater", () -> active.state.isEyeInWater);
        h.uniform1f(perFrame, "nightVision", () -> active.state.nightVision);
        h.uniform1f(perFrame, "blindness", () -> active.state.blindness);
        h.uniform1f(perFrame, "darknessFactor", () -> active.state.darknessFactor);
        h.uniform1f(perFrame, "screenBrightness", () -> active.state.screenBrightness);
        // The fixed-function alpha-test reference (OptiFine's alphaTestRef /
        // Iris CapturedRenderingState.getCurrentAlphaTest): unsupplied until
        // now, so a declaring pack read the harvest's zeros.
        h.uniform1f(perFrame, "alphaTestRef", () -> active.state.alphaTestRef);
        h.uniform1f(perFrame, "near", () -> active.state.nearPlane);
        h.uniform1f(perFrame, "far", () -> active.state.farPlane);
        h.uniform1f(perFrame, "centerDepthSmooth", () -> active.state.centerDepthSmooth);
        h.uniform1f(perFrame, "cloudHeight", () -> active.state.cloudHeight);
        h.uniform1f(perFrame, "eyeAltitude", () -> (float) active.state.cameraPosition.y);
        h.uniform3d(perFrame, "cameraPosition", () -> active.state.cameraPosition);
        // The eye spellings (Euphoria S2 supply): eyePosition is the eye's
        // absolute world position - in this host the eye is the camera - and
        // relativeEyePosition is that position relative to the integer block
        // origin the frame's relative coordinates hang off (cameraPositionInt),
        // the same split the cameraPositionFract input carries.
        h.uniform3d(perFrame, "eyePosition", () -> active.state.cameraPosition);
        h.uniform3d(perFrame, "relativeEyePosition",
                () -> fractInto(active.scratchVec3d, active.state.cameraPosition));
        h.uniform3d(perFrame, "previousCameraPosition", () -> active.state.previousCameraPosition);
        h.uniform3f(perFrame, "skyColor", (Supplier<Vector3fc>) () -> active.state.skyColor());
        h.uniform3f(perFrame, "fogColor", (Supplier<Vector3fc>) () -> active.state.fogColor());
        h.uniform1f(perFrame, "fogDensity", () -> active.state.fogDensity);
        h.uniform1f(perFrame, "fogStart", () -> active.state.fogStart);
        h.uniform1f(perFrame, "fogEnd", () -> active.state.fogEnd);
        h.uniform1i(perFrame, "fogMode", () -> active.state.fogMode);
        h.uniform1i(perFrame, "heldItemId", () -> active.state.heldItemId);
        h.uniform1i(perFrame, "heldBlockLightValue", () -> active.state.heldBlockLightValue);
        h.uniform1i(perFrame, "heldItemId2", () -> active.state.heldItemId2);
        h.uniform1i(perFrame, "heldBlockLightValue2", () -> active.state.heldBlockLightValue2);
        h.uniform1i(perFrame, "entityId", () -> active.state.entityId);
        h.uniform1i(perFrame, "blockEntityId", () -> active.state.blockEntityId);
        h.uniform1i(perFrame, "biome", () -> active.state.biomeId);
        h.uniform1i(perFrame, "biome_category", () -> active.state.biomeCategory);
        h.uniform1i(perFrame, "biome_precipitation", () -> active.state.biomePrecipitation);
        h.uniform1f(perFrame, "temperature", () -> active.state.biomeTemperature);
        h.uniform1f(perFrame, "rainfall", () -> active.state.biomeRainfall);
        h.uniform1b(perFrame, "hideGUI", () -> active.state.hideGUI);
        h.uniform1b(perFrame, "firstPersonCamera", () -> active.state.firstPersonCamera);
        h.uniform1b(perFrame, "is_sneaking", () -> active.state.isSneaking);
        h.uniform1b(perFrame, "is_sprinting", () -> active.state.isSprinting);
        h.uniform1b(perFrame, "is_on_ground", () -> active.state.isOnGround);
        h.uniform1b(perFrame, "is_spectator", () -> active.state.isSpectator);
        // The Iris-exclusive camelCase spelling of the same flag (the
        // OptiFine name is is_spectator): a pack written against Iris'
        // uniform index declares isSpectator, which no writer supplied and
        // so fell to the harvest's zero writer - always false under Iris
        // parity.
        h.uniform1b(perFrame, "isSpectator", () -> active.state.isSpectator);
        // The Iris-exclusive elytra flag (IrisExclusiveUniforms): the flag
        // feeds the frame state's flying union but no uniform spelled it on
        // its own, so a pack declaring isElytraFlying fell to the zero writer.
        h.uniform1b(perFrame, "isElytraFlying", () -> active.state.isElytraFlying);
        // The main-hand flag and the player entity's look vector: the block
        // writers below supply both to programs, but no stareval input was
        // registered, so a custom uniform reading either name dropped while
        // a program uniform read the live value. Same feeder values, same
        // types the packs declare (bool / vec3).
        h.uniform1b(perFrame, "isRightHanded", () -> active.state.isRightHanded);
        h.uniform3f(perFrame, "playerLookVector", () -> active.state.playerLookVector);
        h.uniform1b(perFrame, "is_hurt", () -> active.state.isHurt);
        h.uniform1b(perFrame, "is_invisible", () -> active.state.isInvisible);
        h.uniform1b(perFrame, "is_burning", () -> active.state.isBurning);
        h.uniform1f(perFrame, "playerMood", () -> active.state.playerMood);
        h.uniform1f(perFrame, "currentPlayerHealth", () -> active.state.currentPlayerHealth);
        h.uniform1f(perFrame, "maxPlayerHealth", () -> active.state.maxPlayerHealth);
        h.uniform2i(perFrame, "eyeBrightness",
                () -> active.scratchVec2i.set(
                        active.state.eyeBrightnessBlock, active.state.eyeBrightnessSky));
        h.uniform2i(perFrame, "eyeBrightnessSmooth",
                () -> active.scratchVec2i.set(
                        (int) active.state.eyeBrightnessSmoothBlock,
                        (int) active.state.eyeBrightnessSmoothSky));
        h.uniformMatrix(perFrame, "gbufferModelView", (Supplier<Matrix4fc>) () -> active.state.gbufferModelView());
        h.uniformMatrix(perFrame, "gbufferModelViewInverse", (Supplier<Matrix4fc>) () -> active.state.gbufferModelViewInverse());
        h.uniformMatrix(perFrame, "gbufferPreviousModelView", (Supplier<Matrix4fc>) () -> active.state.gbufferPreviousModelView());
        h.uniformMatrix(perFrame, "gbufferProjection", (Supplier<Matrix4fc>) () -> active.state.gbufferProjection());
        h.uniformMatrix(perFrame, "gbufferProjectionInverse", (Supplier<Matrix4fc>) () -> active.state.gbufferProjectionInverse());
        h.uniformMatrix(perFrame, "gbufferPreviousProjection", (Supplier<Matrix4fc>) () -> active.state.gbufferPreviousProjection());
        h.uniformMatrix(perFrame, "shadowModelView", (Supplier<Matrix4fc>) () -> active.state.shadowModelView());
        h.uniformMatrix(perFrame, "shadowModelViewInverse", (Supplier<Matrix4fc>) () -> active.state.shadowModelViewInverse());
        h.uniformMatrix(perFrame, "shadowProjection", (Supplier<Matrix4fc>) () -> active.state.shadowProjection());
        h.uniformMatrix(perFrame, "shadowProjectionInverse", (Supplier<Matrix4fc>) () -> active.state.shadowProjectionInverse());
        // The block writers below carried these names without a stareval input
        // (diagnosis T1-2): a pack custom uniform whose expression reads the
        // celestial positions, the entity colour or the atlas extent could not
        // resolve them even though the block supplied them.
        h.uniform3f(perFrame, "sunPosition", () -> active.state.sunPosition);
        h.uniform3f(perFrame, "moonPosition", () -> active.state.moonPosition);
        h.uniform3f(perFrame, "shadowLightPosition", () -> active.state.shadowLightPosition);
        h.uniform3f(perFrame, "upPosition", () -> active.state.upPosition);
        h.uniform4f(perFrame, "entityColor", (Supplier<Vector4fc>) () -> active.state.entityColor());
        h.uniform1f(perFrame, "darknessLightFactor", () -> active.state.darknessLightFactor);
        h.uniform1i(perFrame, "currentRenderedItemId", () -> active.state.currentRenderedItemId);
        // The Iris-exclusive outlined-block pair: id through the pack's
        // block.properties map, position the player-space block center.
        // Unsupplied until now - declaring packs read the harvest's zeros.
        h.uniform1i(perFrame, "currentSelectedBlockId", () -> active.state.currentSelectedBlockId);
        h.uniform3f(perFrame, "currentSelectedBlockPos", () -> active.state.currentSelectedBlockPos);
        h.uniform1i(perFrame, "fogShape", () -> active.state.fogShape);
        h.uniform2i(perFrame, "atlasSize",
                () -> active.scratchVec2i.set(active.state.atlasWidth, active.state.atlasHeight));
        h.uniform1f(perFrame, "currentPlayerHunger", () -> active.state.currentPlayerHunger);
        h.uniform1f(perFrame, "maxPlayerHunger", () -> active.state.maxPlayerHunger);
        h.uniform1f(perFrame, "currentPlayerAir", () -> active.state.currentPlayerAir);
        h.uniform1f(perFrame, "maxPlayerAir", () -> active.state.maxPlayerAir);
        // The Iris-exclusive armor gauge (IrisExclusiveUniforms:
        // currentPlayerArmor = armorValue/50, maxPlayerArmor fixed 50): no
        // writer supplied either name, so declaring packs read zeros.
        h.uniform1f(perFrame, "currentPlayerArmor", () -> active.state.currentPlayerArmor);
        h.uniform1f(perFrame, "maxPlayerArmor", () -> active.state.maxPlayerArmor);
        // The camera position's split forms and the lightning position the
        // block writers below already carried (bundle L-H): a custom uniform
        // reading cameraPositionInt or lightningBoltPosition by name failed
        // to resolve even though the block supplied both.
        h.uniform3i(perFrame, "cameraPositionInt",
                () -> active.scratchVec3i.set(
                        (int) Math.floor(active.state.cameraPosition.x),
                        (int) Math.floor(active.state.cameraPosition.y),
                        (int) Math.floor(active.state.cameraPosition.z)));
        h.uniform3i(perFrame, "previousCameraPositionInt",
                () -> active.scratchVec3i.set(
                        (int) Math.floor(active.state.previousCameraPosition.x),
                        (int) Math.floor(active.state.previousCameraPosition.y),
                        (int) Math.floor(active.state.previousCameraPosition.z)));
        h.uniform3f(perFrame, "cameraPositionFract",
                () -> fractInto(active.scratchVec3f, active.state.cameraPosition));
        h.uniform3f(perFrame, "previousCameraPositionFract",
                () -> fractInto(active.scratchVec3f, active.state.previousCameraPosition));
        h.uniform4f(perFrame, "lightningBoltPosition", () -> active.state.lightningBoltPosition);
        // The biome comparison constants the packs' custom uniforms are
        // written against (Iris ShaderDoc, Biome Uniforms): CAT_* are the
        // BiomeCategories ordinals the biome_category input carries, PPT_*
        // the biome_precipitation encoding, and BIOME_* the host registry's
        // own ids for the biome input. Constants, so they register ONCE.
        UniformUpdateFrequency once = UniformUpdateFrequency.ONCE;
        for (BiomeCategories category : BiomeCategories.values()) {
            int ordinal = category.ordinal();
            h.uniform1i(once, "CAT_" + category.name(), () -> ordinal);
        }
        h.uniform1i(once, "PPT_NONE", () -> 0);
        h.uniform1i(once, "PPT_RAIN", () -> 1);
        h.uniform1i(once, "PPT_SNOW", () -> 2);
        active.state.biomeIdsByDefine.forEach((define, id) -> h.uniform1i(once, define, () -> id));
    }

    private static void registerBuiltins(Builder b) {
        // Matrices (64 B each, 16-byte aligned)
        b.addMat4("gbufferModelView", (c, s) -> s.gbufferModelView());
        b.addMat4("gbufferModelViewInverse", (c, s) -> s.gbufferModelViewInverse());
        b.addMat4("gbufferPreviousModelView", (c, s) -> s.gbufferPreviousModelView());
        b.addMat4("gbufferProjection", (c, s) -> s.gbufferProjection());
        b.addMat4("gbufferProjectionInverse", (c, s) -> s.gbufferProjectionInverse());
        b.addMat4("gbufferPreviousProjection", (c, s) -> s.gbufferPreviousProjection());
        b.addMat4("shadowModelView", (c, s) -> s.shadowModelView());
        b.addMat4("shadowModelViewInverse", (c, s) -> s.shadowModelViewInverse());
        b.addMat4("shadowProjection", (c, s) -> s.shadowProjection());
        b.addMat4("shadowProjectionInverse", (c, s) -> s.shadowProjectionInverse());

        // Vec4 / Vec3 (16-byte aligned)
        b.addVec4("entityColor", (c, s) -> s.entityColor());
        b.addVec3("cameraPosition",
                (c, s) -> (float) s.cameraPosition.x,
                (c, s) -> (float) s.cameraPosition.y,
                (c, s) -> (float) s.cameraPosition.z);
        b.addVec3("previousCameraPosition",
                (c, s) -> (float) s.previousCameraPosition.x,
                (c, s) -> (float) s.previousCameraPosition.y,
                (c, s) -> (float) s.previousCameraPosition.z);
        b.addVec3("sunPosition", (c, s) -> s.sunPosition);
        b.addVec3("moonPosition", (c, s) -> s.moonPosition);
        b.addVec3("shadowLightPosition", (c, s) -> s.shadowLightPosition);
        b.addVec3("upPosition", (c, s) -> s.upPosition);
        b.addVec3("skyColor", (c, s) -> s.skyColor());
        b.addVec3("fogColor", (c, s) -> s.fogColor());

        // The weather feed's per-frame parameters (weather contract ruling, 2026-11-27):
        // registered under their shader-side names so the layout always resolves them.
        b.addVec4("iris_WeatherParams0", (c, s) -> s.weatherParams0);
        b.addVec4("iris_WeatherParams1", (c, s) -> s.weatherParams1);
        b.addVec4("iris_WeatherParams2", (c, s) -> s.weatherParams2);
        b.addVec4("iris_WeatherParams3", (c, s) -> s.weatherParams3);

        // Vec2 / IVec2 (8-byte aligned)
        b.addIVec2("eyeBrightness", (c, s) -> s.eyeBrightnessBlock, (c, s) -> s.eyeBrightnessSky);
        // eyeBrightnessSmooth is an ivec2 of 0..240 light levels in the packs'
        // declarations (BSL declares it ivec2 in every program and reads
        // eyeBrightnessSmooth.y / 240.0), NOT a float pair: registering it as
        // VEC2 wrote float bit patterns where the shader reads integers. The
        // layout match compares sizes only (both are 8 bytes), so the defect
        // was silent. The feeder stores the integral light levels in the
        // state's float fields, so the int supply is exact.
        b.addIVec2("eyeBrightnessSmooth", (c, s) -> (int) s.eyeBrightnessSmoothBlock,
                (c, s) -> (int) s.eyeBrightnessSmoothSky);

        // Scalars (4-byte aligned)
        b.addFloat("viewWidth", (c, s) -> (float) s.viewWidth);
        b.addFloat("viewHeight", (c, s) -> (float) s.viewHeight);
        b.addFloat("aspectRatio", (c, s) -> s.aspectRatio());
        b.addFloat("near", (c, s) -> s.nearPlane);
        b.addFloat("far", (c, s) -> s.farPlane);
        b.addFloat("sunAngle", (c, s) -> s.sunAngle);
        b.addFloat("shadowAngle", (c, s) -> s.shadowAngle);
        b.addFloat("frameTime", (c, s) -> s.frameTime);
        b.addFloat("frameTimeCounter", (c, s) -> s.frameTimeCounter);
        b.addFloat("rainStrength", (c, s) -> s.rainStrength);
        b.addFloat("wetness", (c, s) -> s.wetness);
        b.addFloat("thunderStrength", (c, s) -> s.thunderStrength);
        b.addFloat("nightVision", (c, s) -> s.nightVision);
        b.addFloat("blindness", (c, s) -> s.blindness);
        b.addFloat("darknessFactor", (c, s) -> s.darknessFactor);
        b.addFloat("screenBrightness", (c, s) -> s.screenBrightness);
        // The fixed-function alpha-test reference (see the stareval seat
        // above): the lane-2 mirror's alphaFunc reference, fed per frame.
        b.addFloat("alphaTestRef", (c, s) -> s.alphaTestRef);
        b.addFloat("centerDepthSmooth", (c, s) -> s.centerDepthSmooth);
        b.addFloat("eyeAltitude", (c, s) -> (float) s.cameraPosition.y);
        b.addFloat("fogDensity", (c, s) -> s.fogDensity);
        b.addFloat("fogStart", (c, s) -> s.fogStart);
        b.addFloat("fogEnd", (c, s) -> s.fogEnd);
        b.addFloat("temperature", (c, s) -> s.biomeTemperature);
        b.addFloat("rainfall", (c, s) -> s.biomeRainfall);
        b.addFloat("playerMood", (c, s) -> s.playerMood);
        b.addFloat("currentPlayerHealth", (c, s) -> s.currentPlayerHealth);
        b.addFloat("maxPlayerHealth", (c, s) -> s.maxPlayerHealth);

        b.addInt("worldTime", (c, s) -> s.worldTimeOfDay());
        b.addInt("worldDay", (c, s) -> s.worldDay);
        // The wall-clock set (see the stareval seat above): ivec3 date and
        // time, ivec2 (seconds into year, seconds remaining in year).
        b.addIVec3("currentDate",
                (c, s) -> s.currentDate.x, (c, s) -> s.currentDate.y, (c, s) -> s.currentDate.z);
        b.addIVec3("currentTime",
                (c, s) -> s.currentTime.x, (c, s) -> s.currentTime.y, (c, s) -> s.currentTime.z);
        b.addIVec2("currentYearTime",
                (c, s) -> s.currentYearTime.x, (c, s) -> s.currentYearTime.y);
        b.addInt("moonPhase", (c, s) -> s.moonPhase);
        // One source for both readers (diagnosis T1-2): the feeder advances
        // SystemTimeUniforms.COUNTER once per fed frame and stores it on the
        // state, and the block writer and the stareval input above both read
        // that field. The block used to derive its own count from the engine
        // frame id, so the two readers could disagree within one frame.
        b.addInt("frameCounter", (c, s) -> s.frameCounter);
        b.addInt("isEyeInWater", (c, s) -> s.isEyeInWater);
        b.addInt("heldItemId", (c, s) -> s.heldItemId);
        b.addInt("heldBlockLightValue", (c, s) -> s.heldBlockLightValue);
        b.addInt("heldItemId2", (c, s) -> s.heldItemId2);
        b.addInt("heldBlockLightValue2", (c, s) -> s.heldBlockLightValue2);
        b.addInt("entityId", (c, s) -> s.entityId);
        b.addInt("blockEntityId", (c, s) -> s.blockEntityId);
        b.addInt("currentRenderedItemId", (c, s) -> s.currentRenderedItemId);
        // The Iris-exclusive outlined-block pair (see the stareval seat).
        b.addInt("currentSelectedBlockId", (c, s) -> s.currentSelectedBlockId);
        b.addVec3("currentSelectedBlockPos", (c, s) -> s.currentSelectedBlockPos);
        b.addInt("biome", (c, s) -> s.biomeId);
        b.addInt("biome_category", (c, s) -> s.biomeCategory);
        b.addInt("biome_precipitation", (c, s) -> s.biomePrecipitation);
        b.addInt("fogShape", (c, s) -> s.fogShape);
        b.addInt("hideGUI", (c, s) -> s.hideGUI ? 1 : 0);
        b.addInt("firstPersonCamera", (c, s) -> s.firstPersonCamera ? 1 : 0);

        // The transformer-injected fixed-function names (CoreTransformHelper
        // .injectMatrixUniforms declares them into every patched stage, and the
        // translator's declaration supply can add the bare spellings). They are
        // members of pack programs' blocks, so the plan must carry writers for
        // them - until it did, they read unrelated fields' bytes at
        // declaration-order offsets (G3-FIDELITY-SEAT-HUNT-2026-11-30). The
        // values are stage-relative (diagnosis T0-4b): the names lower from the
        // host's current GL matrices, so a shadow program's pair is the shadow
        // camera's, a gbuffer program's pair is the world camera's, and a
        // fullscreen program's pair is the identity / ortho(0,1,0,1) the host
        // draws its quad under (which is also why the composite patch's
        // iris_ftransform is the identity: the executor's quad is already in
        // NDC). Terrain programs read the pair through the transformer's
        // ftransform expansion (gl_ModelViewProjectionMatrix becomes
        // iris_ProjectionMatrix * iris_ModelViewMatrix) and the
        // vec4(worldpos, 0.0) idiom. The texture matrices are identity in every
        // slice: pack execution tracks no host texture-matrix state, and
        // identity is the state the vanilla passes a pack replaces run under.
        // The one exception is the lightmap texture matrix, which is not host
        // state but Minecraft's fixed light coordinate transform (see
        // LIGHTMAP_TEXTURE_MATRIX).
        b.addMat4Sliced("iris_ModelViewMatrix", (c, s, slice) -> stageModelView(s, slice));
        b.addMat4Sliced("iris_ModelViewMatrixInverse",
                (c, s, slice) -> stageModelViewInverse(s, slice));
        b.addMat4Sliced("iris_ProjectionMatrix", (c, s, slice) -> stageProjection(s, slice));
        b.addMat4Sliced("iris_ProjectionMatrixInverse",
                (c, s, slice) -> stageProjectionInverse(s, slice));
        b.addNormalMatrixSliced("iris_NormalMatrix");
        b.addMat4("iris_LightmapTextureMatrix", (c, s) -> LIGHTMAP_TEXTURE_MATRIX);
        b.addMat4("iris_TextureMatrix", (c, s) -> IDENTITY_MATRIX);
        b.addMat4("textureMatrix", (c, s) -> IDENTITY_MATRIX);
        b.addNormalMatrixSliced("normalMatrix");
        b.addCameraUpSliced("cameraUp");

        // Members the yardstick packs declare that the standard set above did
        // not carry until the full census (SOL2-PACK-UBO-2026-11-30): each has
        // a real writer - a frame-state field, or a value derived from one the
        // state already carries - so they are registered here instead of
        // falling to the harvest's zero writer. Appended last so every
        // pre-existing field keeps its offset.
        b.addFloat("darknessLightFactor", (c, s) -> s.darknessLightFactor);
        b.addVec3("cameraPositionFract",
                (c, s) -> (float) fract(s.cameraPosition.x),
                (c, s) -> (float) fract(s.cameraPosition.y),
                (c, s) -> (float) fract(s.cameraPosition.z));
        b.addVec3("previousCameraPositionFract",
                (c, s) -> (float) fract(s.previousCameraPosition.x),
                (c, s) -> (float) fract(s.previousCameraPosition.y),
                (c, s) -> (float) fract(s.previousCameraPosition.z));
        b.addIVec3("cameraPositionInt",
                (c, s) -> (int) Math.floor(s.cameraPosition.x),
                (c, s) -> (int) Math.floor(s.cameraPosition.y),
                (c, s) -> (int) Math.floor(s.cameraPosition.z));
        b.addIVec3("previousCameraPositionInt",
                (c, s) -> (int) Math.floor(s.previousCameraPosition.x),
                (c, s) -> (int) Math.floor(s.previousCameraPosition.y),
                (c, s) -> (int) Math.floor(s.previousCameraPosition.z));
        // Declared as a GLSL bool by the packs; bool members lower onto INT
        // plan fields (the harvest's type mapping sends bool -> INT, 4 bytes).
        b.addInt("is_invisible", (c, s) -> s.isInvisible ? 1 : 0);
        // The block atlas's extent, fed per frame from the atlas's own
        // recorded allocation (see ShaderFrameState.atlasWidth).
        b.addIVec2("atlasSize", (c, s) -> s.atlasWidth, (c, s) -> s.atlasHeight);

        // The transformer-injected fog set (diagnosis T1-2): CommonTransformer
        // declares iris_FogDensity / iris_FogStart / iris_FogEnd / iris_FogColor
        // into every patched stage and builds the iris_Fog struct from them.
        // They are not aliases of the bare fog* fields - a program carries both
        // spellings as separate members - so they take their own writers over
        // the same state fields, and the vec4's alpha is the host fog colour's
        // own alpha. Until these were registered the members fell to the
        // harvest's zero writer: density / start / end all read 0 (and the
        // struct's scale divided by end - start = 0), and the fog colour read
        // transparent black.
        b.addFloat("iris_FogDensity", (c, s) -> s.fogDensity);
        b.addFloat("iris_FogStart", (c, s) -> s.fogStart);
        b.addFloat("iris_FogEnd", (c, s) -> s.fogEnd);
        b.addVec4("iris_FogColor",
                (c, s) -> s.fogColor.x,
                (c, s) -> s.fogColor.y,
                (c, s) -> s.fogColor.z,
                (c, s) -> s.fogColorAlpha);
        // The fixed-function colour modulator (AttributeTransformer rewrites
        // gl_Color reads of colour-less Lane 2 programs onto it): the frame
        // state's colour - white unless a host seat sets it - with the Lane 2
        // windows patching the captured per-draw colour over it.
        b.addVec4("iris_ColorModulator", (c, s) -> s.colorModulator());
        // The render stage fallback (see ShaderFrameState.renderStage):
        // terrain programs bake their stage as a constant and never read this
        // field; the Lane 2 windows patch the captured input's stage over it
        // per draw. Registered so a program that declares it in a stage with
        // no per-draw patch reads the frame value instead of zeros.
        b.addInt("renderStage", (c, s) -> s.renderStage);
        // The player-state booleans the stareval inputs already carried: the
        // block side registered only is_invisible, so a program declaring any
        // of these in its block read zeros while a custom uniform over the
        // same fact read the live value. Declared as GLSL bools by the packs;
        // bool members lower onto INT plan fields.
        b.addInt("is_sneaking", (c, s) -> s.isSneaking ? 1 : 0);
        b.addInt("is_sprinting", (c, s) -> s.isSprinting ? 1 : 0);
        b.addInt("is_on_ground", (c, s) -> s.isOnGround ? 1 : 0);
        b.addInt("is_spectator", (c, s) -> s.isSpectator ? 1 : 0);
        // The Iris-exclusive camelCase spelling of is_spectator (the two
        // names are the same flag).
        b.addInt("isSpectator", (c, s) -> s.isSpectator ? 1 : 0);
        // The Iris-exclusive elytra flag (see the stareval seat above).
        b.addInt("isElytraFlying", (c, s) -> s.isElytraFlying ? 1 : 0);
        b.addInt("is_hurt", (c, s) -> s.isHurt ? 1 : 0);
        b.addInt("is_burning", (c, s) -> s.isBurning ? 1 : 0);
        // The hunger and air gauges beside the health pair registered above:
        // the state carried them (and the feeder now fills them) but no block
        // writer did, so a declaring program read the harvest's zeros.
        b.addFloat("currentPlayerHunger", (c, s) -> s.currentPlayerHunger);
        b.addFloat("maxPlayerHunger", (c, s) -> s.maxPlayerHunger);
        b.addFloat("currentPlayerAir", (c, s) -> s.currentPlayerAir);
        b.addFloat("maxPlayerAir", (c, s) -> s.maxPlayerAir);
        b.addFloat("currentPlayerArmor", (c, s) -> s.currentPlayerArmor);
        b.addFloat("maxPlayerArmor", (c, s) -> s.maxPlayerArmor);
        // The cloud plane's Y (PACK-LOOK-STATIC-FOLLOWUP-2026-11-30): the
        // compiler defines IS_IRIS for every program, and under IS_IRIS the
        // yardstick packs take their volumetric cloud slab's base from this
        // uniform - BSL declares it with no initializer, so while no writer
        // was registered the harvest's zero writer defined it and the slab
        // sat at y in [0, 60], under a camera at 100: the pack clouds showed
        // only as a ring at the horizon. Iris supplies the dimension's own
        // cloud-plane Y per frame; the frame state's source is the world
        // provider's cloud height, fed by the host feeder. A pack that
        // declares the name with an initializer (Complementary's = 192.0)
        // now reads the fed value instead of the constant: the registered
        // writer wins over the harvest's extra, as a host write wins over
        // a declaration's initializer in GL.
        b.addFloat("cloudHeight", (c, s) -> s.cloudHeight);
        // The host's GL fog mode as an int member (hunt H1-09): the packs
        // declare fogMode beside the fog span above, and until it was
        // registered the member fell to the harvest's zero writer - a mode no
        // GL state ever holds. Appended with the census group above so every
        // pre-existing member keeps its offset.
        b.addInt("fogMode", (c, s) -> s.fogMode);
        // The lightning bolt's player-space position (bundle L-H): declared
        // by the packs as a vec4 with w as the "a bolt is rendering" flag.
        // Until it was registered the member fell to the harvest's zero
        // writer - which happens to equal the no-bolt value, so the defect
        // was invisible until a pack actually struck lightning. Appended
        // last so every pre-existing field keeps its offset.
        b.addVec4("lightningBoltPosition", (c, s) -> s.lightningBoltPosition);
        // The two yardstick members the R-218 ruling promoted from the
        // harvest's zero writer to host supply: both have a true 1.12.2
        // source the feeder fills every frame - the game settings' main
        // hand and the player entity's own look vector (never the camera
        // forward, which coincides only in first person). Declared as a
        // GLSL bool by BSL, so isRightHanded lowers onto an INT field like
        // the other player-state booleans. Appended last so every
        // pre-existing field keeps its offset.
        b.addInt("isRightHanded", (c, s) -> s.isRightHanded ? 1 : 0);
        b.addVec3("playerLookVector", (c, s) -> s.playerLookVector);
        // The Euphoria S2 supplies (2026-12-16, seat map of the Euphoria
        // Patches native-compat leg, q-facet-v040-1953): the generated
        // Euphoria pack harvested these four members with no writer, so they
        // read the zero writer's zeros. worldTimeSmooth / worldAgeSmooth are
        // the Iris smoothed time supplies - float ticks eased by the feeder
        // (see ShaderFrameState.smoothDayTimeTicks / smoothAgeTicks), falling
        // back to the raw values on a state no feeder has filled. eyePosition
        // is the eye's absolute world position, which in this host is the
        // camera position; relativeEyePosition is that position relative to
        // the integer block origin (cameraPositionInt), the render origin
        // the frame's relative coordinates hang off - the value
        // cameraPositionFract carries, under the name the packs declare.
        // Until this registration, eyePosition and relativeEyePosition sat in
        // the layout contract's named refusals (a dead declaration in base
        // Complementary, a Voxy-origin name in BSL); the Euphoria pack reads
        // both, so they are supplied. Appended last so every pre-existing
        // field keeps its offset.
        b.addFloat("worldTimeSmooth", (c, s) -> s.worldTimeSmoothOrRaw());
        b.addFloat("worldAgeSmooth", (c, s) -> s.worldAgeSmoothOrRaw());
        b.addVec3("eyePosition",
                (c, s) -> (float) s.cameraPosition.x,
                (c, s) -> (float) s.cameraPosition.y,
                (c, s) -> (float) s.cameraPosition.z);
        b.addVec3("relativeEyePosition",
                (c, s) -> (float) fract(s.cameraPosition.x),
                (c, s) -> (float) fract(s.cameraPosition.y),
                (c, s) -> (float) fract(s.cameraPosition.z));
        // The sky angle the feeder stores beside sunAngle/shadowAngle:
        // fed and copied with the frame state but registered in neither
        // seat, so a declaring pack read the harvest's zero and a custom
        // uniform naming it dropped. Appended last so every pre-existing
        // field keeps its offset.
        b.addFloat("skyAngle", (c, s) -> s.skyAngle);
    }

    /** The GLSL fract() of a double-precision coordinate: x - floor(x), in [0, 1). */
    private static double fract(double x) {
        return x - Math.floor(x);
    }

    /** Writes the double-precision fract() of {@code v} into {@code target}, without allocating. */
    private static Vector3d fractInto(Vector3d target, Vector3d v) {
        return target.set(fract(v.x), fract(v.y), fract(v.z));
    }

    /** Writes the float components of the double-precision fract() of {@code v} into {@code target}. */
    private static Vector3f fractInto(Vector3f target, Vector3d v) {
        return target.set((float) fract(v.x), (float) fract(v.y), (float) fract(v.z));
    }

    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();

    /**
     * The lightmap texture matrix: Minecraft's standard light coordinate
     * transform, mapping a raw light value {@code v} (0..240, the space every
     * vertex path in this engine emits) to the lightmap texel centre
     * {@code (v + 8) / 256} - scale 1/256 on both axes, bias 1/32. This matrix
     * is not host texture-matrix state (the texture matrices proper stay
     * identity, as the registration comment says): it is the fixed transform
     * the pack shaders apply to {@code gl_MultiTexCoord1}, and leaving it
     * identity put every pack draw's light lookup at the raw value read as a
     * UV - off the texture entirely (diagnosis T1-1 (1d)).
     */
    private static final Matrix4f LIGHTMAP_TEXTURE_MATRIX = new Matrix4f()
            .scaling(1.0f / 256.0f, 1.0f / 256.0f, 1.0f)
            .setTranslation(1.0f / 32.0f, 1.0f / 32.0f, 0.0f);

    /**
     * The fullscreen slice's projection: the host draws its quad with the
     * {@code [0,1]} square under {@code ortho(0, 1, 0, 1)} (diagnosis T0-4b's
     * fullscreen supply form), depth centred so the quad's z = 0 stays at NDC 0.
     */
    private static final Matrix4f FULLSCREEN_PROJECTION =
            new Matrix4f().ortho(0.0f, 1.0f, 0.0f, 1.0f, -1.0f, 1.0f);
    private static final Matrix4f FULLSCREEN_PROJECTION_INVERSE =
            new Matrix4f(FULLSCREEN_PROJECTION).invert();

    /** The model view of the stage a slice is written for. */
    private static Matrix4fc stageModelView(ShaderFrameState s, PackStageSlice slice) {
        return switch (slice) {
            case GBUFFER -> s.gbufferModelView();
            case SHADOW -> s.shadowModelView();
            case FULLSCREEN -> IDENTITY_MATRIX;
        };
    }

    /** The inverse model view of the stage a slice is written for. */
    private static Matrix4fc stageModelViewInverse(ShaderFrameState s, PackStageSlice slice) {
        return switch (slice) {
            case GBUFFER -> s.gbufferModelViewInverse();
            case SHADOW -> s.shadowModelViewInverse();
            case FULLSCREEN -> IDENTITY_MATRIX;
        };
    }

    /** The projection of the stage a slice is written for. */
    private static Matrix4fc stageProjection(ShaderFrameState s, PackStageSlice slice) {
        return switch (slice) {
            case GBUFFER -> s.gbufferProjection();
            case SHADOW -> s.shadowProjection();
            case FULLSCREEN -> FULLSCREEN_PROJECTION;
        };
    }

    /** The inverse projection of the stage a slice is written for. */
    private static Matrix4fc stageProjectionInverse(ShaderFrameState s, PackStageSlice slice) {
        return switch (slice) {
            case GBUFFER -> s.gbufferProjectionInverse();
            case SHADOW -> s.shadowProjectionInverse();
            case FULLSCREEN -> FULLSCREEN_PROJECTION_INVERSE;
        };
    }

    /** Zero-allocation std140 mat4 write directly from JOML column-major Matrix4fc elements. */
    private static void writeMat4(MemorySegment seg, int off, Matrix4fc m) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, m.m00());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L, m.m01());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L, m.m02());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12L, m.m03());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16L, m.m10());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20L, m.m11());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24L, m.m12());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28L, m.m13());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32L, m.m20());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36L, m.m21());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40L, m.m22());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 44L, m.m23());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 48L, m.m30());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 52L, m.m31());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 56L, m.m32());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 60L, m.m33());
    }

    /** Zero-allocation std140 mat3 write: three vec3 columns, each in a 16-byte column stride. */
    private static void writeMat3(MemorySegment seg, int off, Matrix3fc m) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, m.m00());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L, m.m01());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L, m.m02());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16L, m.m10());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20L, m.m11());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24L, m.m12());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32L, m.m20());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36L, m.m21());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40L, m.m22());
    }

    /** Zero-allocation std140 write of the GL normal matrix (transpose of upper 3x3 of inverse view). */
    private static void writeNormalMatrix(MemorySegment seg, int off, Matrix4fc inv) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, inv.m00());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L, inv.m10());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L, inv.m20());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16L, inv.m01());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20L, inv.m11());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24L, inv.m21());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32L, inv.m02());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36L, inv.m12());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40L, inv.m22());
    }

    /** Zero-allocation std140 write of camera up axis (column 1 of upper 3x3 of inverse view). */
    private static void writeCameraUp(MemorySegment seg, int off, Matrix4fc inv) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, inv.m10());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L, inv.m11());
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L, inv.m12());
    }

    public static int std140Alignment(UniformType type) {
        return switch (type) {
            case FLOAT, INT, UINT -> 4;
            case VEC2, IVEC2 -> 8;
            case DOUBLE -> 8;
            case DVEC2 -> 16;
            case VEC3, VEC4, IVEC3, IVEC4, MAT2, MAT3, MAT4 -> 16;
            case MAT2X3, MAT2X4, MAT3X2, MAT3X4, MAT4X2, MAT4X3, DMAT2, DMAT3X2, DMAT4X2 -> 16;
            case DVEC3, DVEC4, DMAT3, DMAT4, DMAT2X3, DMAT2X4, DMAT3X4, DMAT4X3 -> 32;
        };
    }

    public static int std140Size(UniformType type) {
        return switch (type) {
            case FLOAT, INT, UINT -> 4;
            case VEC2, IVEC2 -> 8;
            case DOUBLE -> 8;
            case VEC3, IVEC3 -> 12;
            case VEC4, IVEC4, DVEC2 -> 16;
            case DVEC3 -> 24;
            case MAT2, MAT2X3, MAT2X4, DMAT2 -> 32;
            case DVEC4 -> 32;
            case MAT3, MAT3X2, MAT3X4, DMAT3X2 -> 48;
            case MAT4, MAT4X2, MAT4X3, DMAT2X3, DMAT2X4, DMAT4X2 -> 64;
            case DMAT3, DMAT3X4 -> 96;
            case DMAT4, DMAT4X3 -> 128;
        };
    }

    private static int alignUp(int value, int alignment) {
        int mask = alignment - 1;
        return (value + mask) & ~mask;
    }

    /** The row count of a matrix field type, or 0 for a non-matrix type. */
    static int matrixRowsOf(UniformType type) {
        return switch (type) {
            case MAT2, DMAT2, MAT3X2, DMAT3X2, MAT4X2, DMAT4X2 -> 2;
            case MAT3, DMAT3, MAT2X3, DMAT2X3, MAT4X3, DMAT4X3 -> 3;
            case MAT4, DMAT4, MAT2X4, DMAT2X4, MAT3X4, DMAT3X4 -> 4;
            case FLOAT, INT, UINT, VEC2, VEC3, VEC4, IVEC2, IVEC3, IVEC4,
                    DOUBLE, DVEC2, DVEC3, DVEC4 -> 0;
        };
    }

    /** The column count of a matrix field type, or 0 for a non-matrix type. */
    static int matrixColumnsOf(UniformType type) {
        return switch (type) {
            case MAT2, DMAT2, MAT2X3, DMAT2X3, MAT2X4, DMAT2X4 -> 2;
            case MAT3, DMAT3, MAT3X2, DMAT3X2, MAT3X4, DMAT3X4 -> 3;
            case MAT4, DMAT4, MAT4X2, DMAT4X2, MAT4X3, DMAT4X3 -> 4;
            case FLOAT, INT, UINT, VEC2, VEC3, VEC4, IVEC2, IVEC3, IVEC4,
                    DOUBLE, DVEC2, DVEC3, DVEC4 -> 0;
        };
    }

    @FunctionalInterface
    private interface FrameFloatFn { float apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameIntFn { int apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameVec3Fn { Vector3fc apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameVec4Fn { Vector4fc apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameMat4Fn { Matrix4fc apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameMat3Fn { Matrix3fc apply(FrameContext c, ShaderFrameState s); }
    @FunctionalInterface
    private interface FrameVec3SliceFn {
        Vector3fc apply(FrameContext c, ShaderFrameState s, PackStageSlice slice);
    }
    @FunctionalInterface
    private interface FrameMat4SliceFn {
        Matrix4fc apply(FrameContext c, ShaderFrameState s, PackStageSlice slice);
    }
    @FunctionalInterface
    private interface FrameMat3SliceFn {
        Matrix3fc apply(FrameContext c, ShaderFrameState s, PackStageSlice slice);
    }

    public static final class Builder {
        private final Map<String, BoundField> fields = new LinkedHashMap<>();
        private int cursor = 0;
        private List<String> unsuppliedUniforms = List.of();

        /** Whether a writer is already registered under {@code name}. */
        private boolean hasField(String name) {
            return fields.containsKey(name);
        }

        /** The unsupplied extra names {@link #buildStandard} collected (R-218). */
        private void unsuppliedUniforms(List<String> names) {
            this.unsuppliedUniforms = List.copyOf(names);
        }

        private void register(String name, UniformType type, FieldWriter writer) {
            registerSized(name, type, std140Alignment(type), std140Size(type), 0, writer, false);
        }

        private void registerSliced(String name, UniformType type, FieldWriter writer) {
            registerSized(name, type, std140Alignment(type), std140Size(type), 0, writer, true);
        }

        private void registerSized(String name, UniformType type, int alignmentBytes, int sizeBytes,
                                   int arrayLength, FieldWriter writer) {
            registerSized(name, type, alignmentBytes, sizeBytes, arrayLength, writer, false);
        }

        private void registerSized(String name, UniformType type, int alignmentBytes, int sizeBytes,
                                   int arrayLength, FieldWriter writer, boolean stageDependent) {
            if (fields.containsKey(name)) {
                return;
            }
            int offset = alignUp(cursor, alignmentBytes);
            UniformField uf = new UniformField(name, type, offset, sizeBytes, arrayLength);
            fields.put(name, new BoundField(uf, writer, stageDependent));
            cursor = offset + sizeBytes;
        }

        public Builder addFloat(String name, FrameFloatFn fn) {
            register(name, UniformType.FLOAT, (seg, off, c, s, slice) ->
                    seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, fn.apply(c, s)));
            return this;
        }

        public Builder addInt(String name, FrameIntFn fn) {
            register(name, UniformType.INT, (seg, off, c, s, slice) ->
                    seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, fn.apply(c, s)));
            return this;
        }

        public Builder addVec2(String name, FrameFloatFn xFn, FrameFloatFn yFn) {
            register(name, UniformType.VEC2, (seg, off, c, s, slice) -> {
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, yFn.apply(c, s));
            });
            return this;
        }

        public Builder addIVec2(String name, FrameIntFn xFn, FrameIntFn yFn) {
            register(name, UniformType.IVEC2, (seg, off, c, s, slice) -> {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, yFn.apply(c, s));
            });
            return this;
        }

        public Builder addIVec3(String name, FrameIntFn xFn, FrameIntFn yFn, FrameIntFn zFn) {
            register(name, UniformType.IVEC3, (seg, off, c, s, slice) -> {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, yFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 8, zFn.apply(c, s));
            });
            return this;
        }

        /** A vec3 written directly from three float suppliers, without a carrier vector. */
        public Builder addVec3(String name, FrameFloatFn xFn, FrameFloatFn yFn, FrameFloatFn zFn) {
            register(name, UniformType.VEC3, (seg, off, c, s, slice) -> {
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, yFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, zFn.apply(c, s));
            });
            return this;
        }

        public Builder addVec3(String name, FrameVec3Fn fn) {
            register(name, UniformType.VEC3, (seg, off, c, s, slice) -> {
                Vector3fc v = fn.apply(c, s);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.x());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.y());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.z());
            });
            return this;
        }

        /** A vec4 written directly from four float suppliers, without a carrier vector. */
        public Builder addVec4(String name, FrameFloatFn xFn, FrameFloatFn yFn, FrameFloatFn zFn,
                               FrameFloatFn wFn) {
            register(name, UniformType.VEC4, (seg, off, c, s, slice) -> {
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, yFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, zFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, wFn.apply(c, s));
            });
            return this;
        }

        public Builder addVec4(String name, FrameVec4Fn fn) {
            register(name, UniformType.VEC4, (seg, off, c, s, slice) -> {
                Vector4fc v = fn.apply(c, s);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.x());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.y());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.z());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, v.w());
            });
            return this;
        }

        public Builder addMat4(String name, FrameMat4Fn fn) {
            register(name, UniformType.MAT4, (seg, off, c, s, slice) ->
                    writeMat4(seg, off, fn.apply(c, s)));
            return this;
        }

        /** A mat4 whose value depends on the stage slice being written (see {@link PackStageSlice}). */
        public Builder addMat4Sliced(String name, FrameMat4SliceFn fn) {
            registerSliced(name, UniformType.MAT4, (seg, off, c, s, slice) ->
                    writeMat4(seg, off, fn.apply(c, s, slice)));
            return this;
        }

        /** A mat3 whose value depends on the stage slice being written (see {@link PackStageSlice}). */
        public Builder addMat3Sliced(String name, FrameMat3SliceFn fn) {
            registerSliced(name, UniformType.MAT3, (seg, off, c, s, slice) ->
                    writeMat3(seg, off, fn.apply(c, s, slice)));
            return this;
        }

        /** Stage-sliced GL normal matrix (transpose of upper 3x3 of stage inverse model-view). */
        public Builder addNormalMatrixSliced(String name) {
            registerSliced(name, UniformType.MAT3, (seg, off, c, s, slice) ->
                    writeNormalMatrix(seg, off, stageModelViewInverse(s, slice)));
            return this;
        }

        /** Stage-sliced camera up axis (column 1 of stage inverse model-view). */
        public Builder addCameraUpSliced(String name) {
            registerSliced(name, UniformType.VEC3, (seg, off, c, s, slice) ->
                    writeCameraUp(seg, off, stageModelViewInverse(s, slice)));
            return this;
        }

        /** A vec3 whose value depends on the stage slice being written (see {@link PackStageSlice}). */
        public Builder addVec3Sliced(String name, FrameVec3SliceFn fn) {
            registerSliced(name, UniformType.VEC3, (seg, off, c, s, slice) -> {
                Vector3fc v = fn.apply(c, s, slice);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.x());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.y());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.z());
            });
            return this;
        }

        public Builder addMat3(String name, FrameMat3Fn fn) {
            register(name, UniformType.MAT3, (seg, off, c, s, slice) ->
                    writeMat3(seg, off, fn.apply(c, s)));
            return this;
        }

        /**
         * Registers a field whose value is defined as all-zero bytes (see
         * {@link ExtraUniform}), with explicit std140 geometry the type alone
         * cannot express (array members). A name already registered keeps its
         * registered writer.
         */
        public Builder addZeroSized(String name, UniformType type, int alignmentBytes, int sizeBytes,
                                    int arrayLength) {
            registerSized(name, type, alignmentBytes, sizeBytes, arrayLength, (seg, off, c, s, slice) ->
                    seg.asSlice(off, sizeBytes).fill((byte) 0));
            return this;
        }

        /**
         * Registers a field whose defined value is a pack-declared constant
         * initializer (see {@link ExtraUniform#defaultValue()}): every byte of the
         * field is defined - the components at their std140 seats, the padding
         * (matrix column tails, array stride tails) zero. The evaluated values
         * arrive as floats whatever the member's family: float-family members
         * take them as-is, integer-family members take the {@code (int)} of each
         * (a bool's initializer arrives as 1.0 / 0.0, an int literal is exact in
         * float at any magnitude a declaration spells), and double-family
         * members take the float widened to a double - the widening itself is
         * exact; the lowering's float evaluation of the literal is the value
         * the pack declared, as it is for every other family. A name already
         * registered keeps its registered writer.
         */
        public Builder addConstantSized(String name, UniformType type, int alignmentBytes,
                                        int sizeBytes, int arrayLength, float[] values) {
            Objects.requireNonNull(values, "values");
            registerSized(name, type, alignmentBytes, sizeBytes, arrayLength, (seg, off, c, s, slice) -> {
                seg.asSlice(off, sizeBytes).fill((byte) 0);
                int components = ExtraUniform.componentsOf(type);
                int elements = Math.max(arrayLength, 1);
                int elementStride = arrayLength > 0 ? sizeBytes / arrayLength : sizeBytes;
                boolean integerFamily = switch (type) {
                    case INT, UINT, IVEC2, IVEC3, IVEC4 -> true;
                    case FLOAT, VEC2, VEC3, VEC4, MAT2, MAT3, MAT4,
                            DOUBLE, DVEC2, DVEC3, DVEC4,
                            MAT2X3, MAT2X4, MAT3X2, MAT3X4, MAT4X2, MAT4X3,
                            DMAT2, DMAT3, DMAT4,
                            DMAT2X3, DMAT2X4, DMAT3X2, DMAT3X4, DMAT4X2, DMAT4X3 -> false;
                };
                boolean doubleFamily = switch (type) {
                    case DOUBLE, DVEC2, DVEC3, DVEC4,
                            DMAT2, DMAT3, DMAT4,
                            DMAT2X3, DMAT2X4, DMAT3X2, DMAT3X4, DMAT4X2, DMAT4X3 -> true;
                    case FLOAT, INT, UINT, VEC2, VEC3, VEC4, IVEC2, IVEC3, IVEC4,
                            MAT2, MAT3, MAT4,
                            MAT2X3, MAT2X4, MAT3X2, MAT3X4, MAT4X2, MAT4X3 -> false;
                };
                int componentBytes = doubleFamily ? 8 : 4;
                int matrixRows = matrixRowsOf(type);
                int matrixColumns = matrixColumnsOf(type);
                // A matrix's column stride is its element size over its
                // columns: 16 for every single-precision matrix, 32 for a
                // double matrix of three- or four-row columns, 16 for a
                // double matrix of two-row columns - the field's own std140
                // geometry, never a hardcoded constant.
                int columnStride = matrixRows > 0 ? elementStride / matrixColumns : 0;
                for (int element = 0; element < elements; element++) {
                    int base = off + element * elementStride;
                    for (int k = 0; k < components; k++) {
                        // A matrix's components fill column by column, each
                        // column at the std140 column stride; a vector's or
                        // scalar's are contiguous.
                        int at = matrixRows > 0
                                ? base + (k / matrixRows) * columnStride
                                        + (k % matrixRows) * componentBytes
                                : base + k * componentBytes;
                        float value = values[element * components + k];
                        if (integerFamily) {
                            seg.set(ValueLayout.JAVA_INT_UNALIGNED, at, (int) value);
                        } else if (doubleFamily) {
                            seg.set(ValueLayout.JAVA_DOUBLE_UNALIGNED, at, (double) value);
                        } else {
                            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, at, value);
                        }
                    }
                }
            });
            return this;
        }

        public Builder addCustom(CachedUniform uniform) {
            register(uniform.getName(), uniform.coreUniformType(), (seg, off, c, s, slice) ->
                    uniform.writeStd140(seg, off));
            return this;
        }

        public Std140UniformPacker build(CustomUniforms customUniforms) {
            return build(customUniforms, null);
        }

        Std140UniformPacker build(CustomUniforms customUniforms, ActiveState activeState) {
            int totalBytes = alignUp(cursor, 16);
            List<UniformField> uniformFields = new ArrayList<>(fields.size());
            List<BoundField> boundList = new ArrayList<>(fields.size());
            for (BoundField bf : fields.values()) {
                uniformFields.add(bf.field);
                boundList.add(bf);
            }
            return new Std140UniformPacker(new PackUniformLayout(uniformFields, totalBytes),
                    boundList, customUniforms, unsuppliedUniforms, activeState);
        }
    }
}
