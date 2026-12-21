package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ImageInformation;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code image.*} no-sampler spellings {@code none}/{@code null} are
 * recognised in any case, like the sibling format tokens (uppercased at
 * parse) and the clear/relative fields (case-folded): {@code NONE} is
 * the same absent sampler, not a sampler literally named {@code NONE}
 * that a second {@code NONE} image then clash-drops against. A named
 * sampler keeps its spelling.
 */
class ShaderPropertiesCustomImageNoneSamplerCaseContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseNoneAndNullMeanNoSampler(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.upper = NONE rgba rgba16f float false false 64 64
                image.mixed = Null rgba rgba16f float false false 32 32
                image.lower = none rgba rgba16f float false false 16 16
                """);

        assertEquals(3, properties.getCustomImages().size(),
                "no NONE/Null image clash-drops against another: "
                        + properties.getCustomImages().keySet());
        for (String name : new String[] {"upper", "mixed", "lower"}) {
            ImageInformation image = properties.getCustomImages().get(name);
            assertNotNull(image, name);
            assertNull(image.samplerName(), name + " has no sampler");
        }
    }

    @Test
    void namedSamplerSpellingIsKept(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.a = none2 rgba rgba16f float false false 64 64
                image.b = NoneSampler rgba rgba16f float false false 32 32
                """);

        assertEquals(2, properties.getCustomImages().size());
        assertEquals("none2", properties.getCustomImages().get("a").samplerName());
        assertEquals("NoneSampler", properties.getCustomImages().get("b").samplerName());
    }
}
