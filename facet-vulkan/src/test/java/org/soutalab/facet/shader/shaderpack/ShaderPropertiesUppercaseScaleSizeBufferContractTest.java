package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ViewportData;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code scale.} and {@code size.buffer.} prefixed families
 * matched exact-case only, so {@code SCALE.composite=0.5} and
 * {@code Size.Buffer.colortex0=1024 512} were dropped as unknown
 * keys while {@code BLEND.} already parses in any case. The known
 * prefix tokens now fold case; program/buffer names keep theirs.
 */
class ShaderPropertiesUppercaseScaleSizeBufferContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseScaleAndSizeBufferPrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                SCALE.composite=0.5
                Scale.deferred=0.5 0.25 0.25
                SIZE.BUFFER.colortex0=1024 512
                Size.Buffer.colortex1=0.5 256
                """);
        assertEquals(new ViewportData(0.5f, 0.0f, 0.0f), p.getViewportScaleOverrides().get("composite"));
        assertEquals(new ViewportData(0.5f, 0.25f, 0.25f), p.getViewportScaleOverrides().get("deferred"));
        assertEquals(1024, p.getTextureScaleOverrides().get("colortex0").getX(1920));
        assertEquals(512, p.getTextureScaleOverrides().get("colortex0").getY(1080));
        assertEquals(960, p.getTextureScaleOverrides().get("colortex1").getX(1920));
        assertEquals(256, p.getTextureScaleOverrides().get("colortex1").getY(1080));
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void namesKeepCaseAndLaterLineWins(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                scale.Composite=0.25
                SCALE.Composite=0.75
                SIZE.BUFFER.ColorTex0=512 512
                """);
        assertEquals(new ViewportData(0.75f, 0.0f, 0.0f), p.getViewportScaleOverrides().get("Composite"),
                "later alternate spelling wins like a duplicate");
        assertFalse(p.getViewportScaleOverrides().containsKey("composite"),
                "program names keep their case");
        assertEquals(512, p.getTextureScaleOverrides().get("ColorTex0").getX(1920));
        assertFalse(p.getTextureScaleOverrides().containsKey("colortex0"),
                "buffer names keep their case");
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalInvalidAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                scale.composite=0.5
                size.buffer.colortex0=1024 512
                SCALE.bad=2.0
                SIZE.BUFFER.bad=0 0
                scal.composite=0.5
                size.buffe.colortex1=512 512
                """);
        assertEquals(new ViewportData(0.5f, 0.0f, 0.0f), p.getViewportScaleOverrides().get("composite"));
        assertEquals(1024, p.getTextureScaleOverrides().get("colortex0").getX(1920));
        assertFalse(p.getViewportScaleOverrides().containsKey("bad"),
                "an out-of-range scale still stores nothing");
        assertFalse(p.getTextureScaleOverrides().containsKey("bad"),
                "a zero buffer size still stores nothing");
        assertEquals(List.of("scal.composite", "size.buffe.colortex1"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown");
    }
}
