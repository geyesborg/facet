package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.TextureScaleOverride;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code size.buffer.*}: a zero, negative or non-finite size in either arity used
 * to be stored and only fail at allocation, and a tiny valid relative size
 * truncated to a zero-sized buffer. Garbage is now log-and-dropped at parse (like
 * the raw / custom-image dimensions), and a relative size floors at 1.
 */
class ShaderPropertiesSizeBufferContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void garbageSizesAreDroppedAndTheNeighbourLands(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                size.buffer.colortex0 = 0 0
                size.buffer.colortex1 = -64 512
                size.buffer.colortex2 = 0.0 0.5
                size.buffer.colortex3 = -0.5 1.0
                size.buffer.colortex4 = 0.5 0
                size.buffer.colortex5 = 1e999.0 0.5
                size.buffer.colortex6 = 0.75 0.25
                """);
        assertEquals(1, p.getTextureScaleOverrides().size(), "only the valid line survives");
        TextureScaleOverride ok = p.getTextureScaleOverrides().get("colortex6");
        assertTrue(ok != null && ok.isXRelative && ok.isYRelative);
        assertEquals(600, ok.getX(800));
        assertEquals(135, ok.getY(540));
        for (String bad : List.of("colortex0", "colortex1", "colortex2", "colortex3", "colortex4", "colortex5")) {
            assertFalse(p.getTextureScaleOverrides().containsKey(bad), bad);
        }
    }

    @Test
    void absoluteAndMixedValidFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                size.buffer.colortex0 = 1024 512
                size.buffer.colortex1 = 0.5 256
                """);
        assertEquals(2, p.getTextureScaleOverrides().size());
        assertEquals(1024, p.getTextureScaleOverrides().get("colortex0").getX(1920));
        assertEquals(256, p.getTextureScaleOverrides().get("colortex1").getY(1080));
        assertEquals(960, p.getTextureScaleOverrides().get("colortex1").getX(1920));
    }

    @Test
    void aTinyRelativeSizeFloorsAtOne() {
        TextureScaleOverride tiny = new TextureScaleOverride("0.001", "0.001");
        // (int) (800 * 0.001f) is 0 without the floor
        assertEquals(1, tiny.getX(800));
        assertEquals(1, tiny.getY(600));
    }

    @Test
    void theConstructorRefusesWhatTheParserDrops() {
        assertThrows(IllegalArgumentException.class, () -> new TextureScaleOverride("0", "0"));
        assertThrows(IllegalArgumentException.class, () -> new TextureScaleOverride("-64", "512"));
        assertThrows(IllegalArgumentException.class, () -> new TextureScaleOverride("0.0", "0.5"));
        assertThrows(IllegalArgumentException.class, () -> new TextureScaleOverride("-0.5", "1.0"));
    }
}
