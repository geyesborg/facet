package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-0961 pin: the Lane 2 batch capture seat must not adopt the captured
 * world-light coordinate for the sky and cloud kinds. Under GL the sky dome
 * is drawn with the light-map unit disabled and the cloud draw binds Forge's
 * COLOR_TEX (a 1x1 cloud-colour tint) on that unit, so neither kind reads the
 * world light texel; adopting it darkened and desaturated both (q-0941 leg:
 * Facet strip (133,143,161) B-R=27 against GL (159,192,252) B-R=93).
 */
class CloudSkyUnlitCaptureContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    @Test
    void skyAndCloudCapturesTakeTheFullBrightLightmapConstant() throws IOException {
        String recorder = source("org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("unlitSkyOrCloud"),
                "q-0961: the capture seat names the unlit sky/cloud exception");
        assertTrue(recorder.contains("InputKind.CLOUD"),
                "q-0961: the cloud kind is part of the unlit exception");
        assertTrue(recorder.contains("InputKind.SKY"),
                "q-0961: the sky kind is part of the unlit exception");
        assertTrue(recorder.contains("!unlitSkyOrCloud && capturedLightmap != null"),
                "q-0961: the captured world light is adopted only outside the unlit kinds");
    }
}
