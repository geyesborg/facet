package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The final poison's contract (firing pack B4): the property grammar is exactly
 * {@code AARRGGBB}, an unset or malformed value leaves the normal path untouched,
 * a set value is the colour the executor records over a drawn final, and the
 * VERIFY summary carries both readings. The executor seats themselves are
 * GPU-side, so - following the house style of {@link PackTrapContractTest} -
 * their shape is pinned on the source: the seats are single and named, so
 * locating them is the mechanical form of the contract.
 */
class PackFinalPoisonContractTest {

    private static final String PROPERTY = "celtium.vulkan.packFinalPoison";

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("celtium-vulkan").resolve(direct));
    }

    /** Runs {@code body} with the property set to {@code value} (null clears it). */
    private static void withProperty(String value, Runnable body) {
        String original = System.getProperty(PROPERTY);
        try {
            if (value == null) {
                System.clearProperty(PROPERTY);
            } else {
                System.setProperty(PROPERTY, value);
            }
            body.run();
        } finally {
            if (original == null) {
                System.clearProperty(PROPERTY);
            } else {
                System.setProperty(PROPERTY, original);
            }
        }
    }

    @Test
    void unsetPropertyMeansNoPoison() {
        assertFalse(PackFinalPoison.parse(null).enabled());
        assertFalse(PackFinalPoison.parse("").enabled());
        assertFalse(PackFinalPoison.parse("   ").enabled());
        withProperty(null, () -> assertFalse(PackFinalPoison.current().enabled(),
                "an unset property must leave the normal path untouched"));
    }

    @Test
    void grammarAcceptsExactlyEightHexDigits() {
        PackFinalPoison.Spec magenta = PackFinalPoison.parse("FFFF00FF");
        assertTrue(magenta.enabled());
        assertEquals(0xFFFF00FF, magenta.argb());
        assertArrayEquals(new float[]{1.0f, 0.0f, 1.0f, 1.0f}, magenta.rgba(), 0.0f);
        assertEquals("FFFF00FF", magenta.hex());

        assertTrue(PackFinalPoison.parse("ffff00ff").enabled(),
                "hex is case-insensitive");
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("ffff00ff").argb());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("  FFFF00FF  ").argb(),
                "surrounding whitespace is ignored");

        PackFinalPoison.Spec white = PackFinalPoison.parse("FFFFFFFF");
        assertTrue(white.enabled(), "FFFFFFFF is a colour, not a sentinel");
        assertEquals(-1, white.argb());
        PackFinalPoison.Spec transparent = PackFinalPoison.parse("00000000");
        assertTrue(transparent.enabled(), "00000000 is a colour, not an unset value");
        assertEquals(0, transparent.argb());
        assertArrayEquals(new float[]{0.0f, 0.0f, 0.0f, 0.0f}, transparent.rgba(), 0.0f);

        PackFinalPoison.Spec mixed = PackFinalPoison.parse("80112233");
        assertArrayEquals(new float[]{0x11 / 255.0f, 0x22 / 255.0f, 0x33 / 255.0f, 0x80 / 255.0f},
                mixed.rgba(), 1.0e-6f);
    }

    @Test
    void malformedValuesDisableThePoison() {
        for (String bad : new String[]{"FF00FF", "FFFF00FF0", "GGGGGGGG",
                "FFFF 0FF", "0xFFFF00FF", "-FFF00FF", "FFFF00F"}) {
            assertFalse(PackFinalPoison.parse(bad).enabled(),
                    "malformed value must disable the poison: '" + bad + "'");
        }
    }

    @Test
    void setPropertyDrivesTheCurrentSpec() {
        withProperty("FFFF00FF", () -> {
            PackFinalPoison.Spec spec = PackFinalPoison.current();
            assertTrue(spec.enabled(), "a set property puts the poison in force");
            assertEquals(0xFFFF00FF, spec.argb());
        });
        withProperty("not-a-colour", () -> assertFalse(PackFinalPoison.current().enabled(),
                "a malformed property value is no poison"));
    }

    @Test
    void verifySummaryCarriesThePoisonReadings() {
        withProperty(null, () -> {
            String summary = ShaderPackRuntime.verifySummary();
            assertTrue(summary.contains("packFinalPoison=OFF"), summary);
            assertTrue(summary.contains("packFinalPoisonApplied="), summary);
        });
        withProperty("FFFF00FF", () -> {
            String summary = ShaderPackRuntime.verifySummary();
            assertTrue(summary.contains("packFinalPoison=FFFF00FF"), summary);
        });
    }

    @Test
    void poisonReadIsASystemPropertyLiteral() throws IOException {
        String poison = source("org/soutalab/celtium/vulkan/pack/PackFinalPoison.java");
        assertTrue(poison.contains("System.getProperty(\"celtium.vulkan.packFinalPoison\")"),
                "the read seat is the literal the instrument index collects");
    }

    @Test
    void executorAppliesThePoisonOnlyAfterADrawnFinal() throws IOException {
        String executor = source("org/soutalab/celtium/vulkan/pack/PackFrameExecutor.java");
        int gate = executor.indexOf("if (finalDrawn) {");
        int call = executor.indexOf("applyFinalPoison(cmd, swapchain, poison);");
        assertTrue(gate >= 0 && call > gate,
                "the application is gated on the final stage having drawn");
        String guard = executor.substring(gate, call);
        assertTrue(guard.contains("PackFinalPoison.current()"),
                "the gate reads the poison in force");
        assertTrue(guard.contains("poison.enabled()"),
                "an unset or malformed poison records nothing");
        assertEquals(call, executor.lastIndexOf("applyFinalPoison(cmd, swapchain, poison);"),
                "the application has exactly one call seat");
    }

    @Test
    void poisonScopeClearsColourThroughTheTrackedHelpers() throws IOException {
        String executor = source("org/soutalab/celtium/vulkan/pack/PackFrameExecutor.java");
        int start = executor.indexOf("private void applyFinalPoison");
        assertTrue(start >= 0, "the application seat exists");
        String body = executor.substring(start, executor.indexOf("\n    }", start));
        assertTrue(body.contains("ActiveRenderTargets.LoadOp.CLEAR"),
                "the colour views are re-declared CLEAR - the clear is the application");
        assertTrue(body.contains("beginRendering(cmd, stack, targets, clearColors, FRAME_TARGET_COLOR_LAYOUT)"),
                "the scope goes through the tracked begin helper, declaring the frame target's colour layout");
        assertTrue(body.contains("endRendering(cmd)"),
                "the scope closes through the tracked end helper");
        assertTrue(body.contains("PackFinalPoison.noteApplied()"),
                "each application is counted for the VERIFY reading");
        assertFalse(body.contains("vkCmdDraw"),
                "the poison scope draws nothing");
    }
}
