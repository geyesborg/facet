package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.parsing.BiomeCategories;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The stareval side of the feeder supplies (bundle L-H): the biome
 * comparison constants and the camera position's split forms resolve by
 * name in a pack's custom uniforms, and the lightning position reaches both
 * the block and stareval. Before the bundle, an expression naming CAT_*,
 * PPT_*, BIOME_*, cameraPositionInt or lightningBoltPosition failed to
 * resolve even where the block supplied the value.
 */
class FeederSupplyStarevalContractTest {

    private static float readFloat(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    private static int readInt(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    @Test
    void biomeConstantsResolveAgainstTheSuppliedCategory() {
        ShaderFrameState state = new ShaderFrameState();
        state.biomeCategory = BiomeCategories.DESERT.ordinal();
        state.biomePrecipitation = 2;
        state.biomeId = 2;
        state.biomeIdsByDefine.put("BIOME_DESERT", 2);

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bool", "isDesert", "biome_category == CAT_DESERT", true);
        builder.addVariable("bool", "isJungle", "biome_category == CAT_JUNGLE", true);
        builder.addVariable("bool", "isSnow", "biome_precipitation == PPT_SNOW", true);
        builder.addVariable("bool", "isDesertBiome", "biome == BIOME_DESERT", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(1, readInt(ubo, layout, "isDesert"));
            assertEquals(0, readInt(ubo, layout, "isJungle"));
            assertEquals(1, readInt(ubo, layout, "isSnow"));
            assertEquals(1, readInt(ubo, layout, "isDesertBiome"));
        }
    }

    @Test
    void cameraSplitFormsResolveInStareval() {
        ShaderFrameState state = new ShaderFrameState();
        state.cameraPosition.set(10.5, 64.25, -22.75);
        state.previousCameraPosition.set(9.25, 63.5, -20.5);

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "camIntX", "cameraPositionInt.x", true);
        builder.addVariable("float", "camFractX", "cameraPositionFract.x", true);
        builder.addVariable("int", "prevIntY", "previousCameraPositionInt.y", true);
        builder.addVariable("vec3", "prevFract", "previousCameraPositionFract", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(10, readInt(ubo, layout, "camIntX"));
            assertEquals(0.5f, readFloat(ubo, layout, "camFractX"), 1e-6f);
            assertEquals(63, readInt(ubo, layout, "prevIntY"));
            int prevFractOffset = layout.fieldNamed("prevFract").orElseThrow().offsetBytes();
            assertEquals(0.25f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, prevFractOffset), 1e-6f);
            assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, prevFractOffset + 4), 1e-6f);
            assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, prevFractOffset + 8), 1e-6f);
        }
    }

    @Test
    void lightningBoltPositionReachesBlockAndStareval() {
        ShaderFrameState state = new ShaderFrameState();
        state.lightningBoltPosition.set(3.0f, 70.0f, -5.0f, 1.0f);

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "boltW", "lightningBoltPosition.w", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField boltField =
                layout.fieldNamed("lightningBoltPosition").orElseThrow();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(3.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, boltField.offsetBytes()), 1e-6f);
            assertEquals(70.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, boltField.offsetBytes() + 4), 1e-6f);
            assertEquals(-5.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, boltField.offsetBytes() + 8), 1e-6f);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, boltField.offsetBytes() + 12), 1e-6f);
            assertEquals(1.0f, readFloat(ubo, layout, "boltW"), 1e-6f);
        }
    }

    @Test
    void eyeBrightnessSmoothIsAnIntegerPairInStarevalToo() {
        // The block registers eyeBrightnessSmooth as an ivec2 of 0..240
        // light levels (packs declare it ivec2); the stareval input must
        // carry the same type, or an int custom uniform reading it drops
        // and int division silently becomes float division.
        ShaderFrameState state = new ShaderFrameState();
        state.eyeBrightnessSmoothBlock = 37.0f;
        state.eyeBrightnessSmoothSky = 240.0f;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "smoothSky", "eyeBrightnessSmooth.y", true);
        builder.addVariable("int", "smoothBlockDiv", "eyeBrightnessSmooth.x / 240", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(240, readInt(ubo, layout, "smoothSky"));
            assertEquals(0, readInt(ubo, layout, "smoothBlockDiv"));
        }
    }
}
