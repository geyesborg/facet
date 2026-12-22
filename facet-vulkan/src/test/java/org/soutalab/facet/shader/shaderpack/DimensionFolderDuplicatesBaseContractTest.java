package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A dimension folder that normalises to the pack base ({@code dimension.. = *}) lists every base
 * source a second time. The include graph queued both copies but read the file once, so the second
 * copy joined a missing read and the whole pack load died on a NullPointerException.
 */
class DimensionFolderDuplicatesBaseContractTest {

    private static final String VSH = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FSH = "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    @Test
    void aDimensionFolderNamingTheBaseLoadsThePack(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("gbuffers_basic.vsh"), VSH);
        Files.writeString(shaders.resolve("gbuffers_basic.fsh"), FSH);
        Files.writeString(shaders.resolve("dimension.properties"), "dimension.. = *\n");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertNotNull(pack);
    }
}
