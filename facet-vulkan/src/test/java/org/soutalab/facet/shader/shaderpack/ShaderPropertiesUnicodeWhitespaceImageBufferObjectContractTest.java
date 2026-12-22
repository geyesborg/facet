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
 * {@code image.<name>} and {@code bufferObject.<index>} stripped
 * their values with {@code String.strip} before splitting, so
 * Unicode-whitespace or FS-GS-RS-US padded values landed as the
 * canonical image/buffer (and a padded zero removed an earlier
 * canonical buffer) even though properties whitespace is ASCII;
 * {@code Float.parseFloat} also trims a control-padded scale or
 * dimension token itself. The handlers split on ASCII whitespace
 * only now ({@code asciiSplit}) and a value whose tokens still
 * carry Unicode/control padding refuses whole through the
 * existing arity log-and-drop, before any image cap slot is
 * spent; canonical, trailing-space and VT forms are unchanged.
 */
class ShaderPropertiesUnicodeWhitespaceImageBufferObjectContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodePaddedImageStoresNothing(@TempDir Path tempDir) {
        ShaderProperties em = properties(tempDir,
                "image.foo=\u2003none RGBA RGBA8 UNSIGNED_BYTE true false 256 256\n");
        assertTrue(em.getCustomImages().isEmpty(),
                "em-space padded image stores nothing");
        assertEquals(List.of(), em.getUnknownKeys(), "claimed key must not warn as unknown");

        ShaderProperties fs = properties(tempDir,
                "image.foo=\u001cnone RGBA RGBA8 UNSIGNED_BYTE true false 256 256\n");
        assertTrue(fs.getCustomImages().isEmpty(),
                "FS padded image stores nothing");

        ShaderProperties dim = properties(tempDir,
                "image.foo=none RGBA RGBA8 UNSIGNED_BYTE true true 0.5\u001c 0.5\n");
        assertTrue(dim.getCustomImages().isEmpty(),
                "FS padded relative dimension stores nothing");
    }

    @Test
    void unicodePaddedBufferObjectStoresNothing(@TempDir Path tempDir) {
        ShaderProperties fs = properties(tempDir, "bufferObject.0=\u001c1024\n");
        assertTrue(fs.getBufferObjects().isEmpty(),
                "FS padded buffer size stores nothing");
        assertEquals(List.of(), fs.getUnknownKeys(), "claimed key must not warn as unknown");

        ShaderProperties scale = properties(tempDir, "bufferObject.1=1024 true 0.5\u001c 0.5\n");
        assertTrue(scale.getBufferObjects().isEmpty(),
                "FS padded relative scale stores nothing");

        ShaderProperties zero = properties(tempDir,
                "bufferObject.0=1024\nBUFFEROBJECT.0=\u20030\n");
        assertEquals(1, zero.getBufferObjects().size(),
                "em-space padded zero must not remove the canonical buffer");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties image = properties(tempDir,
                "image.foo=none RGBA RGBA8 UNSIGNED_BYTE true false 256 256 \n");
        assertEquals(1, image.getCustomImages().size(),
                "canonical image with trailing space still lands");

        ShaderProperties imageVt = properties(tempDir,
                "image.foo=none RGBA RGBA8 UNSIGNED_BYTE true false 256 256\u000b\n");
        assertEquals(1, imageVt.getCustomImages().size(),
                "VT padding still strips");

        ShaderProperties buffer = properties(tempDir, "bufferObject.0=1024\n");
        assertEquals(1, buffer.getBufferObjects().size(),
                "canonical buffer still lands");

        ShaderProperties relative = properties(tempDir, "bufferObject.1=1024 true 0.5 0.5\n");
        assertEquals(1, relative.getBufferObjects().size(),
                "canonical relative buffer still lands");
    }
}
