package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@code "NAME": null} entry inside a pack's saved option overrides used to
 * kill activation: Gson keeps the null inside the inner overrides map, the
 * forge seat copies it into {@link ShaderPackRuntime#pendingOptionValues()},
 * and {@link Map#copyOf} at the compile seat throws a bare NPE that is caught
 * as a compile failure - the pack parked in COMPILE_FAILED with the key named
 * nowhere. Null entries are now dropped at the overrides boundary, each named
 * in a one-time warning: one malformed override cannot take the whole pack
 * down, non-null overrides pass through unchanged, and an all-null map
 * compiles like no overrides.
 */
class PackNullOptionOverrideContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    /** The minimal compilable pack file set, as name -> contents under shaders/. */
    private static Map<String, String> minimalPackFiles() {
        return Map.ofEntries(
                Map.entry("shadow.vsh", TERRAIN_VSH),
                Map.entry("shadow.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_terrain.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_terrain.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_water.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_water.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_entities.vsh", POST_VSH),
                Map.entry("gbuffers_entities.fsh", TERRAIN_FSH),
                Map.entry("prepare.vsh", POST_VSH),
                Map.entry("prepare.fsh", POST_FSH),
                Map.entry("deferred.vsh", POST_VSH),
                Map.entry("deferred.fsh", POST_FSH),
                Map.entry("composite.vsh", POST_VSH),
                Map.entry("composite.fsh", POST_FSH),
                Map.entry("final.vsh", POST_VSH),
                Map.entry("final.fsh", POST_FSH));
    }

    private static void writeFolderPack(Path packsRoot, String packName) throws IOException {
        Path shaders = packsRoot.resolve(packName).resolve("shaders");
        Files.createDirectories(shaders);
        for (var entry : minimalPackFiles().entrySet()) {
            Files.writeString(shaders.resolve(entry.getKey()), entry.getValue(),
                    StandardCharsets.UTF_8);
        }
    }

    /**
     * The reported failure: pending overrides carrying one null value, the way
     * a hand-edited facet-options.json leaves them. Activation must succeed -
     * the previous code threw the {@link Map#copyOf} NPE at the compile seat
     * and settled COMPILE_FAILED.
     */
    @Test
    void aNullOverrideValueDoesNotTakeThePackDown(@TempDir Path packsRoot) throws IOException {
        writeFolderPack(packsRoot, "broken-overrides");
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        runtime.pendingOptionValues().put("SHADOW_QUALITY", "1");
        runtime.pendingOptionValues().put("BROKEN_OPTION", null);
        runtime.pendingOptionValues().put("WATER_REFLECT", "0");

        assertTrue(runtime.activate("broken-overrides"),
                "one null override must not take the whole pack down");
        assertTrue(runtime.packActive());
        assertEquals(PackActivationMachine.State.ACTIVE,
                runtime.activationMachine().state());
        assertTrue(ShaderPackRuntime.NULL_OVERRIDE_WARNED
                        .contains("broken-overrides\nBROKEN_OPTION"),
                "the dropped override's key is named in the one-time warning");
        runtime.deactivate();
    }

    /**
     * Every neighbour of a dropped null: non-null overrides pass through
     * unchanged, null keys are dropped too (programmatic only - JSON cannot
     * produce one), and the pending map itself is left as the user saved it
     * (the screen and the persist seat still see the entry).
     */
    @Test
    void nonNullNeighboursPassThroughUnchanged(@TempDir Path packsRoot) {
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        runtime.pendingOptionValues().put("SHADOW_QUALITY", "1");
        runtime.pendingOptionValues().put("BROKEN_OPTION", null);
        runtime.pendingOptionValues().put(null, "stray");
        runtime.pendingOptionValues().put("WATER_REFLECT", "0");

        Map<String, String> overrides = runtime.optionOverridesForCompile("pack");

        assertEquals(Map.of("SHADOW_QUALITY", "1", "WATER_REFLECT", "0"), overrides,
                "non-null overrides pass through unchanged; null keys and values drop");
        assertThrows(UnsupportedOperationException.class,
                () -> overrides.put("NEW", "x"),
                "the compiled overrides stay an immutable copy, as Map.copyOf gave");
        assertTrue(runtime.pendingOptionValues().containsKey("BROKEN_OPTION")
                        && runtime.pendingOptionValues().get("BROKEN_OPTION") == null,
                "the pending map keeps the saved entry; the drop is at the compile copy");
    }

    /**
     * An overrides map that is all nulls - e.g. {@code {"BSL":{"A":null,"B":null}}}
     * in the file - must compile exactly like no overrides at all.
     */
    @Test
    void anAllNullOverrideMapCompilesLikeNoOverrides(@TempDir Path packsRoot) throws IOException {
        writeFolderPack(packsRoot, "all-null");
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        runtime.pendingOptionValues().put("A", null);
        runtime.pendingOptionValues().put("B", null);

        assertTrue(runtime.optionOverridesForCompile("all-null").isEmpty(),
                "all-null overrides behave like no overrides");
        assertTrue(runtime.activate("all-null"),
                "an all-null overrides map must not fail activation either");
        assertTrue(runtime.packActive());
        runtime.deactivate();
    }

    @Test
    void emptyPendingCompilesAsNoOverrides(@TempDir Path packsRoot) {
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.optionOverridesForCompile("pack").isEmpty());
    }
}
