package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.BufferBlendInformation;

/**
 * Per-buffer blend entries are independent slots: a bare
 * {@code blend.composite.colortex0} and a dimension-qualified
 * {@code blend.world0/composite.colortex1} must both apply inside the
 * folder, with the qualified entry winning for a buffer both name (the
 * merge explicit flips already do). Taking the qualified list whole
 * dropped the bare entry for every other buffer.
 */
class BufferBlendBareQualifiedMergeContractTest {

    @Test
    void bareAndQualifiedPerBufferBlendEntriesMerge(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Path world0 = shaders.resolve("world0");
        Files.createDirectories(world0);
        Files.writeString(shaders.resolve("shaders.properties"), String.join("\n",
                "blend.composite.colortex0 = off",
                "blend.composite.colortex1 = SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ZERO",
                "blend.world0/composite.colortex1 = off",
                "blend.world0/composite.colortex2 = off",
                ""));
        Files.writeString(world0.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(world0.resolve("composite.fsh"),
                "#version 120\n/* DRAWBUFFERS:012 */\nvoid main() { gl_FragColor = vec4(1.0); }\n");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        ProgramDirectives composite = pack.getProgramSet("minecraft:overworld")
                .getComposite()[0].getDirectives();
        Map<Integer, BufferBlendInformation> byIndex = composite.getBufferBlendOverrides().stream()
                .collect(Collectors.toMap(BufferBlendInformation::getIndex, info -> info));

        assertEquals(3, byIndex.size(), byIndex.keySet().toString());
        // Bare-only buffer still applies inside the folder.
        assertNull(byIndex.get(0).getBlendMode());
        // Qualified wins over bare for the same buffer.
        assertNull(byIndex.get(1).getBlendMode());
        assertNotNull(byIndex.get(2));
        assertNull(byIndex.get(2).getBlendMode());
    }
}
