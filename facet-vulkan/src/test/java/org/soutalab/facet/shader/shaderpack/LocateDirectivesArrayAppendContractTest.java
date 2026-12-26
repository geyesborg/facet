package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ProgramSet#locateDirectives} appends every loaded program array
 * (shadowcomp, begin, prepare, deferred, composite) plus the named gbuffers
 * programs into one list, in that order, and feeds each fragment source to
 * the pack-level directive holder. The appends use
 * {@code Collections.addAll} directly on each array instead of wrapping it
 * in a throwaway {@code Arrays.asList} first; the delivered set and its
 * order must stay exactly as before, so a const directive living only in
 * one of those sources still reaches {@link PackDirectives}, and a later
 * family's value still wins over an earlier family's.
 */
class LocateDirectivesArrayAppendContractTest {

    private static final List<String> ARRAY_FAMILIES = List.of(
            "shadowcomp1", "begin1", "prepare1", "deferred1", "composite1",
            "gbuffers_terrain");

    private static Path packWithSunPathRotation(Path tempDir, String label,
            Map<String, Float> programValues) throws IOException {
        Path shaders = Files.createDirectories(tempDir.resolve("shaders-" + label));
        for (Map.Entry<String, Float> entry : programValues.entrySet()) {
            Files.writeString(shaders.resolve(entry.getKey() + ".vsh"),
                    "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
            Files.writeString(shaders.resolve(entry.getKey() + ".fsh"),
                    "#version 120\nconst float sunPathRotation = " + entry.getValue()
                            + ";\nvoid main() { gl_FragColor = vec4(1.0); }\n");
        }
        return shaders;
    }

    private static float sunPathRotation(Path shaders) throws IOException {
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        return pack.getProgramSet("minecraft:overworld").getPackDirectives().getSunPathRotation();
    }

    @Test
    void everyProgramArrayFamilyContributesConstDirectives(@TempDir Path tempDir) throws IOException {
        for (String program : ARRAY_FAMILIES) {
            Path shaders = packWithSunPathRotation(tempDir, program, Map.of(program, 30.0f));
            assertEquals(30.0f, sunPathRotation(shaders),
                    "const directive in " + program + ".fsh never reached the pack directive holder");
        }
    }

    @Test
    void laterProgramFamilyStillWinsOverEarlier(@TempDir Path tempDir) throws IOException {
        Path shaders = packWithSunPathRotation(tempDir, "order",
                Map.of("begin1", 10.0f, "deferred1", 20.0f, "composite1", 30.0f));
        assertEquals(30.0f, sunPathRotation(shaders),
                "composite is appended after begin/deferred, so its value must win");
    }
}
