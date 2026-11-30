/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 * Packs all built-in shader pack uniforms and stareval custom uniforms into a single std140 UBO
 * layout (PackExecutionPlan.PackUniformLayout) and writes them into an FFM MemorySegment once per
 * frame — eliminating per-draw glUniform* calls entirely (V040-FINAL-PLAN section 2.2 P0 & 2.3).
 */
package org.soutalab.celtium.shader.uniforms;

import org.joml.Matrix3f;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.soutalab.celtium.core.frame.FrameContext;
import org.soutalab.celtium.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.celtium.core.shader.PackExecutionPlan.PackUniformLayout.UniformField;
import org.soutalab.celtium.core.shader.PackExecutionPlan.PackUniformLayout.UniformType;
import org.soutalab.celtium.shader.model.UniformHolder;
import org.soutalab.celtium.shader.model.UniformUpdateFrequency;
import org.soutalab.celtium.shader.uniforms.custom.CustomUniforms;
import org.soutalab.celtium.shader.uniforms.custom.cached.CachedUniform;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class Std140UniformPacker {

    @FunctionalInterface
    private interface FieldWriter {
        void write(MemorySegment segment, int offset, FrameContext ctx, ShaderFrameState state);
    }

    private record BoundField(UniformField field, FieldWriter writer) {
    }

    private final PackUniformLayout layout;
    private final List<BoundField> boundFields;
    private final CustomUniforms customUniforms;
    private final float[] matScratch = new float[16];

    private Std140UniformPacker(PackUniformLayout layout, List<BoundField> boundFields, CustomUniforms customUniforms) {
        this.layout = layout;
        this.boundFields = List.copyOf(boundFields);
        this.customUniforms = customUniforms;
    }

    public PackUniformLayout layout() {
        return layout;
    }

    public CustomUniforms customUniforms() {
        return customUniforms;
    }

    /**
     * Evaluates all stareval custom uniforms and writes every built-in and custom uniform into
     * {@code packUniformUbo} in a single sequential pass.
     */
    public void writeFrame(MemorySegment packUniformUbo, FrameContext ctx, ShaderFrameState state) {
        Objects.requireNonNull(packUniformUbo, "packUniformUbo");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(state, "state");
        if (packUniformUbo.byteSize() < layout.blockSizeBytes()) {
            throw new IllegalArgumentException("packUniformUbo size " + packUniformUbo.byteSize()
                    + " is smaller than layout blockSizeBytes " + layout.blockSizeBytes());
        }
        if (customUniforms != null) {
            customUniforms.updateAll();
        }
        for (BoundField bf : boundFields) {
            bf.writer.write(packUniformUbo, bf.field.offsetBytes(), ctx, state);
        }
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
     * ({@code uniform float cloudHeight = 192.0;}) is the one exception: GL presents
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
                case FLOAT, INT, UINT -> 1;
                case VEC2, IVEC2 -> 2;
                case VEC3, IVEC3 -> 3;
                case VEC4, IVEC4 -> 4;
                case MAT2 -> 4;
                case MAT3 -> 9;
                case MAT4 -> 16;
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
        if (customUniformsBuilder != null) {
            compiledCustom = customUniformsBuilder.build(holder -> registerBuiltinInputsForStareval(holder, liveStateRef));
            for (CachedUniform cu : compiledCustom.getExportedUniforms()) {
                b.addCustom(cu);
            }
        }
        if (extraUniforms != null) {
            for (ExtraUniform extra : extraUniforms) {
                float[] declared = extra.defaultValue();
                if (declared != null) {
                    b.addConstantSized(extra.name(), extra.type(), extra.alignmentBytes(),
                            extra.sizeBytes(), extra.arrayLength(), declared);
                } else {
                    b.addZeroSized(extra.name(), extra.type(), extra.alignmentBytes(),
                            extra.sizeBytes());
                }
            }
        }
        return b.build(compiledCustom);
    }

    private static void registerBuiltinInputsForStareval(UniformHolder h, ShaderFrameState s) {
        UniformUpdateFrequency perFrame = UniformUpdateFrequency.PER_FRAME;
        h.uniform1f(perFrame, "viewWidth", () -> (float) s.viewWidth);
        h.uniform1f(perFrame, "viewHeight", () -> (float) s.viewHeight);
        h.uniform1f(perFrame, "aspectRatio", s::aspectRatio);
        h.uniform1i(perFrame, "worldTime", () -> (int) (s.worldTime % 24000L));
        h.uniform1i(perFrame, "worldDay", () -> s.worldDay);
        h.uniform1i(perFrame, "moonPhase", () -> s.moonPhase);
        h.uniform1f(perFrame, "sunAngle", () -> s.sunAngle);
        h.uniform1f(perFrame, "shadowAngle", () -> s.shadowAngle);
        h.uniform1f(perFrame, "frameTime", () -> s.frameTime);
        h.uniform1f(perFrame, "frameTimeCounter", () -> s.frameTimeCounter);
        h.uniform1i(perFrame, "frameCounter", () -> s.frameCounter);
        h.uniform1f(perFrame, "rainStrength", () -> s.rainStrength);
        h.uniform1f(perFrame, "wetness", () -> s.wetness);
        h.uniform1f(perFrame, "thunderStrength", () -> s.thunderStrength);
        h.uniform1i(perFrame, "isEyeInWater", () -> s.isEyeInWater);
        h.uniform1f(perFrame, "nightVision", () -> s.nightVision);
        h.uniform1f(perFrame, "blindness", () -> s.blindness);
        h.uniform1f(perFrame, "darknessFactor", () -> s.darknessFactor);
        h.uniform1f(perFrame, "screenBrightness", () -> s.screenBrightness);
        h.uniform1f(perFrame, "near", () -> s.nearPlane);
        h.uniform1f(perFrame, "far", () -> s.farPlane);
        h.uniform1f(perFrame, "centerDepthSmooth", () -> s.centerDepthSmooth);
        h.uniform1f(perFrame, "eyeAltitude", () -> (float) s.cameraPosition.y);
        h.uniform3d(perFrame, "cameraPosition", () -> new Vector3d(s.cameraPosition));
        h.uniform3d(perFrame, "previousCameraPosition", () -> new Vector3d(s.previousCameraPosition));
        h.uniform3f(perFrame, "skyColor", s::skyColor);
        h.uniform3f(perFrame, "fogColor", s::fogColor);
        h.uniform1f(perFrame, "fogDensity", () -> s.fogDensity);
        h.uniform1f(perFrame, "fogStart", () -> s.fogStart);
        h.uniform1f(perFrame, "fogEnd", () -> s.fogEnd);
        h.uniform1i(perFrame, "heldItemId", () -> s.heldItemId);
        h.uniform1i(perFrame, "heldBlockLightValue", () -> s.heldBlockLightValue);
        h.uniform1i(perFrame, "heldItemId2", () -> s.heldItemId2);
        h.uniform1i(perFrame, "heldBlockLightValue2", () -> s.heldBlockLightValue2);
        h.uniform1i(perFrame, "entityId", () -> s.entityId);
        h.uniform1i(perFrame, "blockEntityId", () -> s.blockEntityId);
        h.uniform1i(perFrame, "biome", () -> s.biomeId);
        h.uniform1i(perFrame, "biome_category", () -> s.biomeCategory);
        h.uniform1i(perFrame, "biome_precipitation", () -> s.biomePrecipitation);
        h.uniform1f(perFrame, "temperature", () -> s.biomeTemperature);
        h.uniform1f(perFrame, "rainfall", () -> s.biomeRainfall);
        h.uniform1b(perFrame, "hideGUI", () -> s.hideGUI);
        h.uniform1b(perFrame, "firstPersonCamera", () -> s.firstPersonCamera);
        h.uniform1b(perFrame, "is_sneaking", () -> s.isSneaking);
        h.uniform1b(perFrame, "is_sprinting", () -> s.isSprinting);
        h.uniform1b(perFrame, "is_on_ground", () -> s.isOnGround);
        h.uniform1b(perFrame, "is_spectator", () -> s.isSpectator);
        h.uniform1b(perFrame, "is_hurt", () -> s.isHurt);
        h.uniform1b(perFrame, "is_invisible", () -> s.isInvisible);
        h.uniform1b(perFrame, "is_burning", () -> s.isBurning);
        h.uniform1f(perFrame, "playerMood", () -> s.playerMood);
        h.uniform1f(perFrame, "currentPlayerHealth", () -> s.currentPlayerHealth);
        h.uniform1f(perFrame, "maxPlayerHealth", () -> s.maxPlayerHealth);
        h.uniform2i(perFrame, "eyeBrightness", () -> new Vector2i(s.eyeBrightnessBlock, s.eyeBrightnessSky));
        h.uniform2f(perFrame, "eyeBrightnessSmooth", () -> new Vector2f(s.eyeBrightnessSmoothBlock, s.eyeBrightnessSmoothSky));
        h.uniformMatrix(perFrame, "gbufferModelView", s::gbufferModelView);
        h.uniformMatrix(perFrame, "gbufferModelViewInverse", s::gbufferModelViewInverse);
        h.uniformMatrix(perFrame, "gbufferPreviousModelView", s::gbufferPreviousModelView);
        h.uniformMatrix(perFrame, "gbufferProjection", s::gbufferProjection);
        h.uniformMatrix(perFrame, "gbufferProjectionInverse", s::gbufferProjectionInverse);
        h.uniformMatrix(perFrame, "gbufferPreviousProjection", s::gbufferPreviousProjection);
        h.uniformMatrix(perFrame, "shadowModelView", s::shadowModelView);
        h.uniformMatrix(perFrame, "shadowModelViewInverse", s::shadowModelViewInverse);
        h.uniformMatrix(perFrame, "shadowProjection", s::shadowProjection);
        h.uniformMatrix(perFrame, "shadowProjectionInverse", s::shadowProjectionInverse);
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
        b.addVec3("cameraPosition", (c, s) -> new org.joml.Vector3f(
                (float) s.cameraPosition.x, (float) s.cameraPosition.y, (float) s.cameraPosition.z));
        b.addVec3("previousCameraPosition", (c, s) -> new org.joml.Vector3f(
                (float) s.previousCameraPosition.x, (float) s.previousCameraPosition.y, (float) s.previousCameraPosition.z));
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

        b.addInt("worldTime", (c, s) -> (int) (s.worldTime % 24000L));
        b.addInt("worldDay", (c, s) -> s.worldDay);
        b.addInt("moonPhase", (c, s) -> s.moonPhase);
        b.addInt("frameCounter", (c, s) -> (int) (c.frameId() % 720720L));
        b.addInt("isEyeInWater", (c, s) -> s.isEyeInWater);
        b.addInt("heldItemId", (c, s) -> s.heldItemId);
        b.addInt("heldBlockLightValue", (c, s) -> s.heldBlockLightValue);
        b.addInt("heldItemId2", (c, s) -> s.heldItemId2);
        b.addInt("heldBlockLightValue2", (c, s) -> s.heldBlockLightValue2);
        b.addInt("entityId", (c, s) -> s.entityId);
        b.addInt("blockEntityId", (c, s) -> s.blockEntityId);
        b.addInt("currentRenderedItemId", (c, s) -> s.currentRenderedItemId);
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
        // declaration-order offsets (G3-FIDELITY-SEAT-HUNT-2026-11-30). The values
        // are the frame's gbuffer pair: terrain programs read the pair through
        // the transformer's ftransform expansion (gl_ModelViewProjectionMatrix
        // becomes iris_ProjectionMatrix * iris_ModelViewMatrix) and the
        // vec4(worldpos, 0.0) idiom, where the gbuffer values are the Iris-true
        // ones. Fullscreen passes do NOT take their vertex transform from these
        // values: the composite patch's iris_ftransform is the identity, because
        // the executor's quad is already in NDC - the Iris fullscreen supply form.
        // The texture matrices are identity: pack execution tracks no host
        // texture-matrix state, and identity is the state the vanilla passes a
        // pack replaces run under.
        b.addMat4("iris_ModelViewMatrix", (c, s) -> s.gbufferModelView());
        b.addMat4("iris_ModelViewMatrixInverse", (c, s) -> s.gbufferModelViewInverse());
        b.addMat4("iris_ProjectionMatrix", (c, s) -> s.gbufferProjection());
        b.addMat4("iris_ProjectionMatrixInverse", (c, s) -> s.gbufferProjectionInverse());
        b.addMat3("iris_NormalMatrix", (c, s) -> normalMatrixOf(s));
        b.addMat4("iris_LightmapTextureMatrix", (c, s) -> IDENTITY_MATRIX);
        b.addMat4("iris_TextureMatrix", (c, s) -> IDENTITY_MATRIX);
        b.addMat4("textureMatrix", (c, s) -> IDENTITY_MATRIX);
        b.addMat3("normalMatrix", (c, s) -> normalMatrixOf(s));
        b.addVec3("cameraUp", (c, s) -> cameraUpOf(s));

        // Members the yardstick packs declare that the standard set above did
        // not carry until the full census (SOL2-PACK-UBO-2026-11-30): each has
        // a real writer - a frame-state field, or a value derived from one the
        // state already carries - so they are registered here instead of
        // falling to the harvest's zero writer. Appended last so every
        // pre-existing field keeps its offset.
        b.addFloat("darknessLightFactor", (c, s) -> s.darknessLightFactor);
        b.addVec3("cameraPositionFract", (c, s) -> fractOf(s.cameraPosition));
        b.addVec3("previousCameraPositionFract", (c, s) -> fractOf(s.previousCameraPosition));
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
    }

    /** The GLSL fract() of a double-precision position: x - floor(x), in [0, 1) per component. */
    private static Vector3f fractOf(Vector3d v) {
        return new Vector3f(
                (float) (v.x - Math.floor(v.x)),
                (float) (v.y - Math.floor(v.y)),
                (float) (v.z - Math.floor(v.z)));
    }

    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();

    /** The GL normal matrix of the frame's model view: the inverse-transpose of its upper 3x3. */
    private static Matrix3f normalMatrixOf(ShaderFrameState s) {
        return new Matrix3f(s.gbufferModelViewInverse()).transpose();
    }

    /** The camera's world-space up axis: the view-space up carried back through the inverse view. */
    private static Vector3f cameraUpOf(ShaderFrameState s) {
        return new Matrix3f(s.gbufferModelViewInverse()).getColumn(1, new Vector3f());
    }

    public static int std140Alignment(UniformType type) {
        return switch (type) {
            case FLOAT, INT, UINT -> 4;
            case VEC2, IVEC2 -> 8;
            case VEC3, VEC4, IVEC3, IVEC4, MAT2, MAT3, MAT4 -> 16;
        };
    }

    public static int std140Size(UniformType type) {
        return switch (type) {
            case FLOAT, INT, UINT -> 4;
            case VEC2, IVEC2 -> 8;
            case VEC3, IVEC3 -> 12;
            case VEC4, IVEC4 -> 16;
            case MAT2 -> 32;
            case MAT3 -> 48;
            case MAT4 -> 64;
        };
    }

    private static int alignUp(int value, int alignment) {
        int mask = alignment - 1;
        return (value + mask) & ~mask;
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

    public static final class Builder {
        private final Map<String, BoundField> fields = new LinkedHashMap<>();
        private int cursor = 0;

        private void register(String name, UniformType type, FieldWriter writer) {
            registerSized(name, type, std140Alignment(type), std140Size(type), writer);
        }

        private void registerSized(String name, UniformType type, int alignmentBytes, int sizeBytes,
                                   FieldWriter writer) {
            if (fields.containsKey(name)) {
                return;
            }
            int offset = alignUp(cursor, alignmentBytes);
            UniformField uf = new UniformField(name, type, offset, sizeBytes);
            fields.put(name, new BoundField(uf, writer));
            cursor = offset + sizeBytes;
        }

        public Builder addFloat(String name, FrameFloatFn fn) {
            register(name, UniformType.FLOAT, (seg, off, c, s) ->
                    seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, fn.apply(c, s)));
            return this;
        }

        public Builder addInt(String name, FrameIntFn fn) {
            register(name, UniformType.INT, (seg, off, c, s) ->
                    seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, fn.apply(c, s)));
            return this;
        }

        public Builder addVec2(String name, FrameFloatFn xFn, FrameFloatFn yFn) {
            register(name, UniformType.VEC2, (seg, off, c, s) -> {
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, yFn.apply(c, s));
            });
            return this;
        }

        public Builder addIVec2(String name, FrameIntFn xFn, FrameIntFn yFn) {
            register(name, UniformType.IVEC2, (seg, off, c, s) -> {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, yFn.apply(c, s));
            });
            return this;
        }

        public Builder addIVec3(String name, FrameIntFn xFn, FrameIntFn yFn, FrameIntFn zFn) {
            register(name, UniformType.IVEC3, (seg, off, c, s) -> {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, xFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, yFn.apply(c, s));
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 8, zFn.apply(c, s));
            });
            return this;
        }

        public Builder addVec3(String name, FrameVec3Fn fn) {
            register(name, UniformType.VEC3, (seg, off, c, s) -> {
                Vector3fc v = fn.apply(c, s);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.x());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.y());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.z());
            });
            return this;
        }

        public Builder addVec4(String name, FrameVec4Fn fn) {
            register(name, UniformType.VEC4, (seg, off, c, s) -> {
                Vector4fc v = fn.apply(c, s);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.x());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, v.y());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, v.z());
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, v.w());
            });
            return this;
        }

        public Builder addMat4(String name, FrameMat4Fn fn) {
            register(name, UniformType.MAT4, (seg, off, c, s) -> {
                float[] tmp = new float[16];
                fn.apply(c, s).get(tmp);
                for (int i = 0; i < 16; i++) {
                    seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + i * 4, tmp[i]);
                }
            });
            return this;
        }

        public Builder addMat3(String name, FrameMat3Fn fn) {
            register(name, UniformType.MAT3, (seg, off, c, s) -> {
                Matrix3fc m = fn.apply(c, s);
                // std140 mat3: three vec3 columns, each in a 16-byte column stride.
                float[][] columns = {
                        {m.m00(), m.m01(), m.m02()},
                        {m.m10(), m.m11(), m.m12()},
                        {m.m20(), m.m21(), m.m22()}};
                for (int col = 0; col < 3; col++) {
                    for (int row = 0; row < 3; row++) {
                        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED,
                                off + col * 16L + row * 4L, columns[col][row]);
                    }
                }
            });
            return this;
        }

        /**
         * Registers a field whose value is defined as all-zero bytes (see
         * {@link ExtraUniform}), with explicit std140 geometry the type alone
         * cannot express (array members). A name already registered keeps its
         * registered writer.
         */
        public Builder addZeroSized(String name, UniformType type, int alignmentBytes, int sizeBytes) {
            registerSized(name, type, alignmentBytes, sizeBytes, (seg, off, c, s) -> {
                for (int i = 0; i < sizeBytes; i++) {
                    seg.set(ValueLayout.JAVA_BYTE, off + i, (byte) 0);
                }
            });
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
         * float at any magnitude a declaration spells). A name already
         * registered keeps its registered writer.
         */
        public Builder addConstantSized(String name, UniformType type, int alignmentBytes,
                                        int sizeBytes, int arrayLength, float[] values) {
            Objects.requireNonNull(values, "values");
            registerSized(name, type, alignmentBytes, sizeBytes, (seg, off, c, s) -> {
                for (int i = 0; i < sizeBytes; i++) {
                    seg.set(ValueLayout.JAVA_BYTE, off + i, (byte) 0);
                }
                int components = ExtraUniform.componentsOf(type);
                int elements = Math.max(arrayLength, 1);
                int elementStride = arrayLength > 0 ? sizeBytes / arrayLength : sizeBytes;
                boolean integerFamily = switch (type) {
                    case INT, UINT, IVEC2, IVEC3, IVEC4 -> true;
                    case FLOAT, VEC2, VEC3, VEC4, MAT2, MAT3, MAT4 -> false;
                };
                int matrixRows = switch (type) {
                    case MAT2 -> 2;
                    case MAT3 -> 3;
                    case MAT4 -> 4;
                    default -> 0;
                };
                for (int element = 0; element < elements; element++) {
                    int base = off + element * elementStride;
                    for (int k = 0; k < components; k++) {
                        // A matrix's components fill column by column, each
                        // column at the std140 16-byte column stride; a vector's
                        // or scalar's are contiguous.
                        int at = matrixRows > 0
                                ? base + (k / matrixRows) * 16 + (k % matrixRows) * 4
                                : base + k * 4;
                        float value = values[element * components + k];
                        if (integerFamily) {
                            seg.set(ValueLayout.JAVA_INT_UNALIGNED, at, (int) value);
                        } else {
                            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, at, value);
                        }
                    }
                }
            });
            return this;
        }

        public Builder addCustom(CachedUniform uniform) {
            register(uniform.getName(), uniform.coreUniformType(), (seg, off, c, s) ->
                    uniform.writeStd140(seg, off));
            return this;
        }

        public Std140UniformPacker build(CustomUniforms customUniforms) {
            int totalBytes = alignUp(cursor, 16);
            List<UniformField> uniformFields = new ArrayList<>(fields.size());
            List<BoundField> boundList = new ArrayList<>(fields.size());
            for (BoundField bf : fields.values()) {
                uniformFields.add(bf.field);
                boundList.add(bf);
            }
            return new Std140UniformPacker(new PackUniformLayout(uniformFields, totalBytes), boundList, customUniforms);
        }
    }
}
