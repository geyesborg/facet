package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code blend.} prefix and the per-buffer target name are fixed
 * known tokens, recognised in any case like the fixed known
 * shaders.properties keys and the blend {@code off} value:
 * {@code BLEND.composite.COLORTEX0} and {@code blend.gbuffers_water.GCOLOR}
 * name the same directives as their canonical spellings. The program
 * segment keeps its case, and the malformed-key refusals (aliasing
 * index, index past the buffers, extra segment, empty program) are
 * unchanged in any case.
 */
class BufferBlendUppercaseKeyContractTest {

    @Test
    void uppercasePrefixAndTargetParse() {
        BufferBlendDirective upper = BufferBlendDirective.parse("BLEND.composite.COLORTEX0", "off");
        assertNotNull(upper);
        assertEquals(0, upper.index());
        assertEquals("composite", upper.program());

        BufferBlendDirective mixed = BufferBlendDirective.parse("Blend.composite.ColorTex15", "OFF");
        assertNotNull(mixed);
        assertEquals(15, mixed.index());

        BufferBlendDirective legacy = BufferBlendDirective.parse("blend.gbuffers_water.GCOLOR", "off");
        assertNotNull(legacy, "a legacy buffer name in any case still resolves");
        assertEquals(0, legacy.index());

        BufferBlendDirective gaux = BufferBlendDirective.parse("BLEND.gbuffers_water.GaUx4", "off");
        assertNotNull(gaux);
        assertEquals(7, gaux.index());

        assertTrue(BufferBlendDirective.isPerBufferKey("BLEND.composite.COLORTEX0"));
    }

    @Test
    void malformedUppercaseKeysStillRefused() {
        assertNull(BufferBlendDirective.parse("BLEND.composite.COLORTEX01", "off"), "aliases colortex1");
        assertNull(BufferBlendDirective.parse("BLEND.composite.COLORTEX16", "off"), "index at the limit");
        assertNull(BufferBlendDirective.parse("BLEND.composite.COLORTEX0.junk", "off"), "extra segment");
        assertNull(BufferBlendDirective.parse("BLEND..COLORTEX0", "off"), "empty program");
        assertNull(BufferBlendDirective.parse("BLEND.composite.COLORTEX", "off"), "no index");
        assertNull(BufferBlendDirective.parse("BLEND.composite.UNKNOWN", "off"), "unknown target");
    }

    @Test
    void uppercaseKeysApplyThroughTheConstructor(@TempDir Path tempDir) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties properties = new ShaderProperties("""
                BLEND.composite.COLORTEX2 = off
                Blend.composite.GCOLOR = off
                BLEND.gbuffers_water = OFF
                """, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);

        List<BufferBlendInformation> overrides = properties.getBufferBlendOverrides().get("composite");
        assertNotNull(overrides, "uppercase per-buffer keys land under the program name as written");
        assertEquals(2, overrides.size());
        assertEquals(2, overrides.get(0).getIndex());
        assertEquals(0, overrides.get(1).getIndex());
        assertTrue(properties.getBlendModeOverrides().containsKey("gbuffers_water"),
                "uppercase whole-program blend key lands");
    }
}
