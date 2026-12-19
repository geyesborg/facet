package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
 * {@code blend.<program>.<target>}: a trailing key segment (it was cut off and the
 * directive applied anyway), an empty program (overrides stored under ""), a colortex
 * index past the 16 buffers, and non-canonical spellings that alias another buffer
 * ({@code colortex01}) are now dropped. Valid targets, including colortex15, still parse.
 */
class BufferBlendDirectiveKeyContractTest {

    private static final String FACTORS = "srcAlpha oneMinusSrcAlpha zero one";

    @Test
    void malformedKeysParseToNull() {
        assertNull(BufferBlendDirective.parse("blend.composite.colortex0.junk", "off"), "extra segment");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex0.", "off"), "empty trailing segment");
        assertNull(BufferBlendDirective.parse("blend..colortex0", "off"), "empty program");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex16", "off"), "index at the limit");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex99", "off"), "index past the limit");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex01", "off"), "aliases colortex1");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex+1", "off"), "aliases colortex1");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex-1", "off"), "negative index");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex", "off"), "no index");
    }

    @Test
    void validKeysStillParse() {
        BufferBlendDirective last = BufferBlendDirective.parse("blend.composite.colortex15", FACTORS);
        assertNotNull(last);
        assertEquals(15, last.index());
        assertEquals("composite", last.program());
        BufferBlendDirective first = BufferBlendDirective.parse("blend.gbuffers_water.colortex0", "off");
        assertNotNull(first);
        assertEquals(0, first.index());
        BufferBlendDirective legacy = BufferBlendDirective.parse("blend.gbuffers_water.gcolor", "off");
        assertNotNull(legacy, "a legacy buffer name still resolves");
        assertEquals(0, legacy.index());
    }

    @Test
    void aValidSiblingStillAppliesThroughTheConstructor(@TempDir Path tempDir) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties properties = new ShaderProperties("""
                blend.composite.colortex0.junk = off
                blend..colortex0 = off
                blend.composite.colortex99 = off
                blend.composite.colortex01 = off
                blend.composite.colortex2 = off
                """, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);

        assertEquals(1, properties.getBufferBlendOverrides().size(), "no override stored under \"\" or a bad program");
        List<BufferBlendInformation> overrides = properties.getBufferBlendOverrides().get("composite");
        assertNotNull(overrides);
        assertEquals(1, overrides.size(), "only the valid directive lands");
        assertEquals(2, overrides.get(0).getIndex());
    }
}
