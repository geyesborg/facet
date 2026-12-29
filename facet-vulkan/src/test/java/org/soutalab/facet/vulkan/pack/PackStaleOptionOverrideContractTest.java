package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.StringOption;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A saved override naming an option the pack no longer declares - removed or
 * renamed by a pack update - was ignored by the compiler and kept in
 * facet-options.json with nothing naming it, so it read as silently dropped
 * and never reached the config screen. It is now named once per (pack,
 * option) in a warning at successful activation, in the same warn-once
 * shape as the null-override warning, and the entry itself stays: a pack
 * version that restores the option keeps the user's setting. Declared
 * boolean and string options are never named, and a second activation of
 * the same pack does not repeat the line.
 */
class PackStaleOptionOverrideContractTest {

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


    private static OptionSet declared() {
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/stale-override-test"), 0);
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    @Test
    void staleKeysAreNamedOnceAndDeclaredKeysNever() {
        Map<String, String> overrides = new LinkedHashMap<>();
        overrides.put("SHADOWS", "false");
        overrides.put("QUALITY", "HIGH");
        overrides.put("REMOVED_OPTION", "1");
        overrides.put("RENAMED_OPTION", "true");
        overrides.put(null, "stray");
        try {
            ShaderPackRuntime.warnStaleOverridesOnce("stale-pack", overrides, declared());
            assertTrue(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                    .contains("stale-pack\nREMOVED_OPTION"));
            assertTrue(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                    .contains("stale-pack\nRENAMED_OPTION"));
            assertFalse(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                    .contains("stale-pack\nSHADOWS"), "declared boolean is never stale");
            assertFalse(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                    .contains("stale-pack\nQUALITY"), "declared string is never stale");
            assertFalse(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                    .contains("stale-pack\nnull"), "null keys keep their own warning");

            int warned = ShaderPackRuntime.STALE_OVERRIDE_WARNED.size();
            ShaderPackRuntime.warnStaleOverridesOnce("stale-pack", overrides, declared());
            assertEquals(warned, ShaderPackRuntime.STALE_OVERRIDE_WARNED.size(),
                    "the warning is once per pack and option, not per activation");
        } finally {
            ShaderPackRuntime.STALE_OVERRIDE_WARNED.removeIf(
                    entry -> entry.startsWith("stale-pack\n"));
        }
    }

    @Test
    void noOverridesOrNoDeclaredSetNamesNothing() {
        int warned = ShaderPackRuntime.STALE_OVERRIDE_WARNED.size();
        ShaderPackRuntime.warnStaleOverridesOnce("empty-pack", Map.of(), declared());
        ShaderPackRuntime.warnStaleOverridesOnce("empty-pack", null, declared());
        ShaderPackRuntime.warnStaleOverridesOnce("empty-pack", Map.of("X", "1"), null);
        assertEquals(warned, ShaderPackRuntime.STALE_OVERRIDE_WARNED.size());
    }

    /**
     * The activation leg: a pack compiled with a stale saved override still
     * activates, the stale key is named in the one-time warning, and the
     * saved entry itself is left where the persist seat can keep it.
     */
    @Test
    void activationWithAStaleOverrideWarnsOnceAndKeepsTheEntry(@TempDir Path packsRoot)
            throws IOException {
        writeFolderPack(packsRoot, "stale-activation");
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        runtime.pendingOptionValues().put("REMOVED_OPTION", "1");
        try {
            assertTrue(runtime.activate("stale-activation"),
                    "a stale override must not take the pack down");
            assertTrue(runtime.packActive());
            assertTrue(ShaderPackRuntime.STALE_OVERRIDE_WARNED
                            .contains("stale-activation\nREMOVED_OPTION"),
                    "the stale key is named in the one-time warning");
            assertEquals("1", runtime.pendingOptionValues().get("REMOVED_OPTION"),
                    "the saved entry stays for a pack version that restores it");
        } finally {
            runtime.deactivate();
            ShaderPackRuntime.STALE_OVERRIDE_WARNED.removeIf(
                    entry -> entry.startsWith("stale-activation\n"));
        }
    }
}
