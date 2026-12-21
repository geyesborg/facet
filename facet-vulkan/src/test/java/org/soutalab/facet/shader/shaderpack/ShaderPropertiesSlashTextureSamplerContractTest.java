package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * A slash in the effective texture sampler name
 * (texture.composite.foo/bar, texture.composite./foo,
 * texture.composite.foo/) stored a phantom patching entry no
 * GLSL lookup can match, spending a custom-texture cap slot,
 * while empty sampler segments and slash image/customTexture
 * names already refused. A sampler identifier has no
 * dimension-qualified form; a slash after a dot is already
 * truncated away with the dotted suffix. Plain, dotted-suffix
 * and any-case forms are unchanged.
 */
class ShaderPropertiesSlashTextureSamplerContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashTextureSamplerNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "texture.composite.foo/bar=a.png\n"
                        + "texture.composite./foo=b.png\n"
                        + "texture.composite.foo/=c.png\n"
                        + "texture.composite.colortex7=d.png\n");

        assertEquals(1, properties.getCustomTexturePatching().size(),
                "only the plain sampler lands");
        assertTrue(properties.getCustomTexturePatching().containsValue("customtex0"),
                "refused slash names spend no custom-texture slot");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDottedSuffixAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "texture.composite.colortex7=a.png\n"
                        + "TEXTURE.composite.foo=b.png\n"
                        + "texture.composite.bar.extra/qux=c.png\n");

        assertEquals(3, properties.getCustomTexturePatching().size(),
                "plain, any-case and dotted-suffix texture forms land");
    }
}
