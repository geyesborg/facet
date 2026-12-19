package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shaderpacks folder is scanned once per interval, not once per call: the settings screen asks for
 * the list several times per frame, and every scan opens every zip in the folder.
 */
class PackListCacheContractTest {

    private static void makePack(Path root, String name) throws IOException {
        Path shaders = root.resolve(name).resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), "void main() {}\n");
    }

    @Test
    void repeatedCallsWithinTheIntervalScanTheFolderOnce(@TempDir Path root) throws IOException {
        makePack(root, "Alpha");
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);
        AtomicLong clock = new AtomicLong(1_000L);
        runtime.setPackListClockForTest(clock::get);

        List<String> first = runtime.availablePacks();
        for (int i = 0; i < 9; i++) {
            assertEquals(first, runtime.availablePacks());
        }
        assertEquals(1, runtime.packListScansForTest(), "ten calls in one frame are one scan");
        assertTrue(first.contains("Alpha"), first.toString());

        // A pack added later is not seen inside the interval, and is seen once it has passed.
        makePack(root, "Beta");
        clock.addAndGet(500_000_000L);
        assertFalse(runtime.availablePacks().contains("Beta"));
        clock.addAndGet(600_000_000L);
        List<String> later = runtime.availablePacks();
        assertTrue(later.contains("Beta"), later.toString());
        assertEquals(2, runtime.packListScansForTest());
    }

    @Test
    void invalidateAndDeactivateForceTheNextScan(@TempDir Path root) throws IOException {
        makePack(root, "Alpha");
        ShaderPackRuntime runtime = new ShaderPackRuntime(root);
        runtime.setPackListClockForTest(new AtomicLong(5L)::get);
        runtime.availablePacks();
        makePack(root, "Gamma");
        runtime.invalidateAvailablePacks();
        assertTrue(runtime.availablePacks().contains("Gamma"), "opening the screen sees a pack added since");
        assertEquals(2, runtime.packListScansForTest());

        makePack(root, "Delta");
        runtime.deactivate();
        assertTrue(runtime.availablePacks().contains("Delta"), "a deactivate re-reads the folder too");
        assertEquals(3, runtime.packListScansForTest());
    }

    @Test
    void aMissingFolderIsEmptyAndStillCached(@TempDir Path root) {
        ShaderPackRuntime runtime = new ShaderPackRuntime(root.resolve("absent"));
        runtime.setPackListClockForTest(new AtomicLong(1L)::get);
        assertTrue(runtime.availablePacks().isEmpty());
        assertTrue(runtime.availablePacks().isEmpty());
        assertEquals(1, runtime.packListScansForTest());
    }
}
