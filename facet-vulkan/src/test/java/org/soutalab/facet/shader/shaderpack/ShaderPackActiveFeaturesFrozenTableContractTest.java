package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.features.FeatureFlags;

/**
 * {@code getActiveFeatures()} handed out the pack's live {@code HashSet}
 * while the neighbouring {@code disabledPrograms} table is frozen with
 * {@code List.copyOf}: any holder could add a flag the pack never declared
 * or remove one it required, and {@code hasFeature()} — which gates
 * tessellation in {@code ProgramSet} — would answer for the mutated set.
 * The declared required/optional flags are now frozen once built.
 */
class ShaderPackActiveFeaturesFrozenTableContractTest {

    private static ShaderPack packWithFlags(Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"),
                "iris.features.required=ENTITY_TRANSLUCENT\n"
                        + "iris.features.optional=CAN_DISABLE_WEATHER\n");
        Files.writeString(shaders.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("composite.fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
        return new ShaderPack(shaders, Map.of(), List.of());
    }

    @Test
    void declaredFlagsAreTheActiveFeatures(@TempDir Path tempDir) throws IOException {
        ShaderPack pack = packWithFlags(tempDir);
        assertEquals(
                Set.of(FeatureFlags.ENTITY_TRANSLUCENT, FeatureFlags.CAN_DISABLE_WEATHER),
                pack.getActiveFeatures());
        assertTrue(pack.hasFeature(FeatureFlags.ENTITY_TRANSLUCENT));
        assertTrue(pack.hasFeature(FeatureFlags.CAN_DISABLE_WEATHER));
        assertFalse(pack.hasFeature(FeatureFlags.TESSELLATION_SHADERS));
    }

    @Test
    void handedOutSetCannotRewriteThePack(@TempDir Path tempDir) throws IOException {
        ShaderPack pack = packWithFlags(tempDir);
        Set<FeatureFlags> handedOut = pack.getActiveFeatures();
        assertThrows(UnsupportedOperationException.class,
                () -> handedOut.add(FeatureFlags.TESSELLATION_SHADERS));
        assertThrows(UnsupportedOperationException.class,
                () -> handedOut.remove(FeatureFlags.ENTITY_TRANSLUCENT));
        assertThrows(UnsupportedOperationException.class, handedOut::clear);
        assertTrue(pack.hasFeature(FeatureFlags.ENTITY_TRANSLUCENT),
                "a required flag must survive a holder's remove attempt");
        assertFalse(pack.hasFeature(FeatureFlags.TESSELLATION_SHADERS),
                "an undeclared flag must not become active through the getter");
        assertEquals(
                Set.of(FeatureFlags.ENTITY_TRANSLUCENT, FeatureFlags.CAN_DISABLE_WEATHER),
                pack.getActiveFeatures());
    }
}
