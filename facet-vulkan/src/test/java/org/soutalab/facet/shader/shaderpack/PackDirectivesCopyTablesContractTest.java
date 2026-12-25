package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ShaderStorageInfo;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@link PackDirectives} copy constructor deep-copies the render-target
 * and shadow settings and copies the warned-directive sets, but it shared
 * the four directive tables with the source: {@code explicitFlips} (inner
 * per-pass maps included), {@code scaleOverrides}, {@code textureMap} and
 * {@code bufferObjects}. The last two are handed out through their getters,
 * so a write through the copy's table rewrote the source's declared buffer
 * objects and texture patching for every later compile - the copy is a
 * separate pack state, not a second handle on the source's tables.
 */
class PackDirectivesCopyTablesContractTest {

    private static PackDirectives directives(Path tempDir, String properties) throws IOException {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties parsed = new ShaderProperties(properties,
                new ShaderPackOptions(graph, Map.of()), List.of(), () -> false);
        return new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, parsed);
    }

    private static PackDirectives copyOf(PackDirectives source) {
        return new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, source);
    }

    private static Object table(PackDirectives directives, String field) throws Exception {
        Field declared = PackDirectives.class.getDeclaredField(field);
        declared.setAccessible(true);
        return declared.get(directives);
    }

    @Test
    void copyCarriesDeclaredTablesWhole(@TempDir Path tempDir) throws IOException {
        PackDirectives source = directives(tempDir, """
                flip.composite.colortex0 = false
                size.buffer.colortex0 = 0.5 0.25
                bufferObject.0 = 1024
                """);

        PackDirectives copy = copyOf(source);

        assertEquals(Map.of("colortex0", false), copy.getExplicitFlips("composite"));
        assertTrue(copy.getTextureScaleOverride(0).isPresent());
        assertEquals(50, copy.getTextureScaleOverride(0).get().getX(100));
        assertEquals(source.getTextureMap(), copy.getTextureMap());
        assertEquals(source.getBufferObjects(), copy.getBufferObjects());
        assertEquals(1024, copy.getBufferObjects().get(0).size());
    }

    @Test
    void copyTablesAreNotTheSourcesTables(@TempDir Path tempDir) throws Exception {
        PackDirectives source = directives(tempDir, """
                flip.composite.colortex0 = false
                size.buffer.colortex0 = 0.5 0.25
                bufferObject.0 = 1024
                """);

        PackDirectives copy = copyOf(source);

        assertNotSame(table(source, "explicitFlips"), table(copy, "explicitFlips"));
        assertNotSame(table(source, "scaleOverrides"), table(copy, "scaleOverrides"));
        assertNotSame(source.getTextureMap(), copy.getTextureMap());
        assertNotSame(source.getBufferObjects(), copy.getBufferObjects());
        // The flip table's per-pass inner map is copied too, not just the outer.
        Map<?, ?> sourceFlips = (Map<?, ?>) table(source, "explicitFlips");
        Map<?, ?> copyFlips = (Map<?, ?>) table(copy, "explicitFlips");
        assertNotSame(sourceFlips.get("composite"), copyFlips.get("composite"));
        assertEquals(sourceFlips, copyFlips);
    }

    @Test
    void writesThroughTheCopysExposedTablesStayInTheCopy(@TempDir Path tempDir)
            throws IOException {
        PackDirectives source = directives(tempDir, "bufferObject.0 = 1024\n");
        PackDirectives copy = copyOf(source);
        Tri<String, TextureType, TextureStage> sampler =
                new Tri<>("customTex", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL);

        copy.getBufferObjects().put(1, new ShaderStorageInfo(2048, false, 1.0f, 1.0f));
        copy.getBufferObjects().remove(0);
        copy.getTextureMap().put(sampler, "patchedTex");

        assertTrue(source.getBufferObjects().containsKey(0));
        assertFalse(source.getBufferObjects().containsKey(1));
        assertFalse(source.getTextureMap().containsKey(sampler));
        assertEquals(2048, copy.getBufferObjects().get(1).size());
        assertEquals("patchedTex", copy.getTextureMap().get(sampler));
    }
}
