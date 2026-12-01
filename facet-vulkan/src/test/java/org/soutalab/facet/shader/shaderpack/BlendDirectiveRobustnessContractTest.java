package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.shader.model.BlendModeFunction;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.GlBlendState;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The blend-directive robustness contract: a {@code blend.*} directive whose blend function names do
 * not resolve (or whose token count is not four) must degrade to a named log line plus that one
 * directive being dropped. It must never abort the whole pack load — the pre-fix seats called
 * {@code Optional.get()} on {@link BlendModeFunction#fromString} in both the program-wide handler of
 * {@link ShaderProperties} and {@link BufferBlendDirective#parse}, so one misspelled factor took the
 * entire pack down with a {@code NoSuchElementException}. The camelCase spellings used by the
 * GLSL / OptiFine documentation ({@code srcAlpha}, {@code oneMinusSrcAlpha}, ...) resolve through
 * normalization in {@code fromString}; anything still unknown is dropped per-directive.
 */
class BlendDirectiveRobustnessContractTest {

    private static ShaderProperties properties(Path tempDir, String contents, boolean bufferBlendingSupported) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(),
                () -> bufferBlendingSupported);
    }

    @Test
    void fromStringAcceptsEnumAndCamelCaseSpellings(@TempDir Path tempDir) {
        assertEquals(BlendModeFunction.SRC_ALPHA, BlendModeFunction.fromString("SRC_ALPHA").orElseThrow());
        assertEquals(BlendModeFunction.SRC_ALPHA, BlendModeFunction.fromString("srcAlpha").orElseThrow());
        assertEquals(BlendModeFunction.ONE_MINUS_SRC_ALPHA,
                BlendModeFunction.fromString("oneMinusSrcAlpha").orElseThrow());
        assertEquals(BlendModeFunction.ONE_MINUS_DST_COLOR,
                BlendModeFunction.fromString("oneMinusDstColor").orElseThrow());
        assertEquals(BlendModeFunction.SRC_ALPHA_SATURATE,
                BlendModeFunction.fromString("srcAlphaSaturate").orElseThrow());
        assertEquals(BlendModeFunction.ZERO, BlendModeFunction.fromString("zero").orElseThrow());
        assertEquals(BlendModeFunction.ONE, BlendModeFunction.fromString("one").orElseThrow());
        assertTrue(BlendModeFunction.fromString("bogusName").isEmpty(),
                "a name in neither spelling stays empty so the caller can drop the directive");
    }

    @Test
    void unknownProgramWideBlendFunctionDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                blend.gbuffers_terrain = srcAlpha bogusName zero one
                blend.composite = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE
                """, false);

        assertFalse(properties.getBlendModeOverrides().containsKey("gbuffers_terrain"),
                "the directive with the unknown blend function is dropped, not fatal");
        GlBlendState composite = properties.getBlendModeOverrides().get("composite").getBlendMode();
        assertNotNull(composite, "the well-formed directive of another pass still lands");
        assertEquals(GL11.GL_SRC_ALPHA, composite.getSrcRgb());
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, composite.getDstRgb());
        assertEquals(GL11.GL_ZERO, composite.getSrcAlpha());
        assertEquals(GL11.GL_ONE, composite.getDstAlpha());
    }

    @Test
    void camelCaseProgramWideBlendIsAccepted(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                blend.composite = srcAlpha oneMinusSrcAlpha zero one
                """, false);

        GlBlendState composite = properties.getBlendModeOverrides().get("composite").getBlendMode();
        assertNotNull(composite, "the camelCase spelling resolves like the enum spelling");
        assertEquals(GL11.GL_SRC_ALPHA, composite.getSrcRgb());
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, composite.getDstRgb());
        assertEquals(GL11.GL_ZERO, composite.getSrcAlpha());
        assertEquals(GL11.GL_ONE, composite.getDstAlpha());
    }

    @Test
    void wrongTokenCountProgramWideBlendIsDropped(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                blend.composite = srcAlpha one
                blend.final = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE ZERO
                """, false);

        assertFalse(properties.getBlendModeOverrides().containsKey("composite"),
                "a two-token blend value is dropped instead of indexing past the parsed modes");
        assertFalse(properties.getBlendModeOverrides().containsKey("final"),
                "a five-token blend value is dropped instead of silently ignoring the extra token");
    }

    @Test
    void unknownPerBufferBlendFunctionDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                blend.gbuffers_water.colortex3 = srcAlpha bogusName zero one
                blend.gbuffers_water.colortex4 = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE
                """, true);

        List<BufferBlendInformation> overrides = properties.getBufferBlendOverrides().get("gbuffers_water");
        assertNotNull(overrides, "the well-formed per-buffer directive of the same program still lands");
        assertEquals(1, overrides.size(), "only the well-formed directive survives");
        assertEquals(4, overrides.get(0).getIndex());
        assertNotNull(overrides.get(0).getBlendMode());
        assertEquals(GL11.GL_SRC_ALPHA, overrides.get(0).getBlendMode().getSrcRgb());
    }

    @Test
    void malformedPerBufferBlendParsesToNull() {
        assertEquals(null, BufferBlendDirective.parse(
                "blend.gbuffers_water.colortex3", "srcAlpha bogusName zero one"),
                "an unknown blend function makes parse drop the directive instead of throwing");
        assertEquals(null, BufferBlendDirective.parse(
                "blend.gbuffers_water.colortex3", "srcAlpha one"),
                "a wrong token count makes parse drop the directive instead of throwing");
        assertNotNull(BufferBlendDirective.parse(
                "blend.gbuffers_water.colortex3", "srcAlpha oneMinusSrcAlpha zero one"),
                "the camelCase spelling parses into a directive");
    }
}
