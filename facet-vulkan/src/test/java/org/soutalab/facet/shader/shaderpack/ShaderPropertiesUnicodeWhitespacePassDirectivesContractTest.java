package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The pass directives ({@code scale}, {@code size.buffer},
 * {@code alphaTest}, {@code blend}, {@code indirect}) stripped
 * their value with {@code String.strip} before splitting, and a
 * token still padded with Unicode whitespace or an FS-GS-RS-US
 * control landed anyway downstream ({@code Float.parseFloat}
 * trims controls itself, {@code AlphaTestFunction.fromString}
 * strips), so a padded value stored the canonical override even
 * though properties whitespace is ASCII. Only ASCII whitespace
 * splits now and a token still carrying such padding refuses
 * whole through the existing arity log-and-drop; canonical,
 * case-folded, trailing-space and VT forms are unchanged.
 */
class ShaderPropertiesUnicodeWhitespacePassDirectivesContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodePaddedPassDirectivesStoreNothing(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "scale.composite=\u20030.5\n"
                        + "size.buffer.colortex0=1024 512\u3000\n"
                        + "alphaTest.composite=\u2003greater 0.5\n"
                        + "blend.composite=\u3000ONE ZERO ONE ZERO\n"
                        + "indirect.composite=1 16\u2028\n");
        assertTrue(p.getViewportScaleOverrides().isEmpty(),
                "em-space padded scale stores nothing");
        assertTrue(p.getTextureScaleOverrides().isEmpty(),
                "ideographic-space trailing size.buffer stores nothing");
        assertTrue(p.getAlphaTestOverrides().isEmpty(),
                "em-space padded alphaTest stores nothing");
        assertTrue(p.getBlendModeOverrides().isEmpty(),
                "ideographic-space padded blend stores nothing");
        assertTrue(p.getIndirectPointers().isEmpty(),
                "line-separator trailing indirect stores nothing");
        assertEquals(List.of(), p.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void controlPaddedPassDirectivesStoreNothing(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "scale.composite=\u001c0.5 0.25 0.25\n"
                        + "scale.prepare=\u00010.5\n"
                        + "size.buffer.colortex0=\u001c0.5 256\n"
                        + "alphaTest.composite=GREATER\u001c 0.5\n"
                        + "alphaTest.prepare=GREATER \u00010.5\n"
                        + "blend.composite=ONE ZERO ONE ZERO\u2028\n"
                        + "indirect.composite=\u001d1 16\n");
        assertTrue(p.getViewportScaleOverrides().isEmpty(),
                "FS/SOH padded scale stores nothing");
        assertTrue(p.getTextureScaleOverrides().isEmpty(),
                "FS padded size.buffer stores nothing");
        assertTrue(p.getAlphaTestOverrides().isEmpty(),
                "FS/SOH padded alphaTest stores nothing");
        assertTrue(p.getBlendModeOverrides().isEmpty(),
                "line-separator trailing blend stores nothing");
        assertTrue(p.getIndirectPointers().isEmpty(),
                "GS padded indirect stores nothing");
        assertEquals(List.of(), p.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "scale.composite=0.5 \n"
                        + "scale.prepare=0.5\t0.25 0.25\n"
                        + "size.buffer.colortex0=0.5 256\n"
                        + "alphaTest.composite=greater 0.5\n"
                        + "blend.composite=ONE ZERO ONE ZERO\n"
                        + "indirect.composite=1 16\u000b\n");
        assertTrue(p.getViewportScaleOverrides().containsKey("composite"));
        assertTrue(p.getViewportScaleOverrides().containsKey("prepare"));
        assertTrue(p.getTextureScaleOverrides().containsKey("colortex0"));
        assertTrue(p.getAlphaTestOverrides().containsKey("composite"));
        assertTrue(p.getBlendModeOverrides().containsKey("composite"));
        assertTrue(p.getIndirectPointers().containsKey("composite"),
                "VT padding still strips");
        assertEquals(List.of(), p.getUnknownKeys(), "claimed keys must not warn as unknown");

        ShaderProperties garbled = properties(tempDir,
                "scale.composite=maybe\n"
                        + "scale.prepare=0.5\u20030.25\n"
                        + "blend.composite=ONE ZERO ONE MAYBE\n"
                        + "indirect.composite=1 sideways\n");
        assertTrue(garbled.getViewportScaleOverrides().isEmpty(),
                "garbled/interior-em scale still stores nothing");
        assertTrue(garbled.getBlendModeOverrides().isEmpty(),
                "garbled blend still stores nothing");
        assertFalse(garbled.getIndirectPointers().containsKey("composite"),
                "garbled indirect still stores nothing");
        assertEquals(List.of(), garbled.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
