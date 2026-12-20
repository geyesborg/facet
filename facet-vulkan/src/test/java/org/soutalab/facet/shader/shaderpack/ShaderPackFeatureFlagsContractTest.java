package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.features.FeatureFlags;

/**
 * {@code iris.features.required} / {@code .optional} in shaders.properties: an unrecognized
 * spelling resolved to {@link FeatureFlags#UNKNOWN} and surfaced only as the placeholder
 * "Unknown" in the warn line, and a required-but-invalid flag merely warned while the pack
 * loaded anyway - running with its required feature silently absent, where Iris halts.
 * Required-invalid now refuses the pack load (IOException naming each flag's spelling,
 * "(unrecognized)" for UNKNOWN spellings); optional-invalid still loads and warns once with
 * the spelling preserved.
 */
class ShaderPackFeatureFlagsContractTest {

    private static void writeProgram(Path directory, String name) throws IOException {
        Files.writeString(directory.resolve(name + ".vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(directory.resolve(name + ".fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
    }

    private static Path packDir(Path tempDir, String properties) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), properties);
        writeProgram(shaders, "composite");
        return shaders;
    }

    @Test
    void requiredUnrecognizedFlagRefusesNamingSpelling(@TempDir Path tempDir) throws IOException {
        Path shaders = packDir(tempDir, "iris.features.required=BOGUS_FLAG\n");
        IOException thrown = assertThrows(IOException.class,
                () -> new ShaderPack(shaders, Map.of(), List.of()));
        assertTrue(thrown.getMessage().contains("BOGUS_FLAG"),
                "refusal must name the flag's spelling, got: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("unrecognized"),
                "refusal must mark the spelling as unrecognized, got: " + thrown.getMessage());
    }

    @Test
    void requiredUnsupportedKnownFlagRefuses(@TempDir Path tempDir) throws IOException {
        // SEPARATE_HARDWARE_SAMPLERS is engine-unsupported regardless of hardware (INT-06),
        // so isInvalid holds in every test environment.
        Path shaders = packDir(tempDir, "iris.features.required=SEPARATE_HARDWARE_SAMPLERS\n");
        IOException thrown = assertThrows(IOException.class,
                () -> new ShaderPack(shaders, Map.of(), List.of()));
        assertTrue(thrown.getMessage().contains("Separate Hardware Samplers"),
                "refusal must name the flag, got: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("shader engine"),
                "refusal must carry the support status, got: " + thrown.getMessage());
    }

    @Test
    void optionalUnrecognizedFlagStillLoads(@TempDir Path tempDir) throws IOException {
        Path shaders = packDir(tempDir, "iris.features.optional=BOGUS_OPT_FLAG\n");
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        assertFalse(pack.getActiveFeatures().contains(FeatureFlags.UNKNOWN));
    }

    @Test
    void validRequiredFlagLoadsAndActivates(@TempDir Path tempDir) throws IOException {
        Path shaders = packDir(tempDir,
                "iris.features.required=ENTITY_TRANSLUCENT\niris.features.optional=CAN_DISABLE_WEATHER\n");
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        assertTrue(pack.hasFeature(FeatureFlags.ENTITY_TRANSLUCENT));
        assertTrue(pack.hasFeature(FeatureFlags.CAN_DISABLE_WEATHER));
    }
}
