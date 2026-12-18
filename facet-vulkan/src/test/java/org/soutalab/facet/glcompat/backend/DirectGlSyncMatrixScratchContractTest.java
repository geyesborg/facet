package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/**
 * Contract for the excursion sync matrix scratch (#1822 next79): the
 * production refill {@code facet$refillSeedMatrix} is executed directly - a
 * consumer that copies out of the scratch (the {@code GLSMMatrices} setter
 * shape) keeps the values it copied after the scratch is refilled for the
 * next seed, and the refill returns the same scratch instance every time.
 * A marked source pin additionally covers the sync wiring, because the
 * shape of that wiring (scratch refill handed straight to a copying
 * consumer, no per-entry temporary) is itself the contract the
 * synchronous-consumption proof rests on.
 */
class DirectGlSyncMatrixScratchContractTest {

    private static float[] values(float base) {
        float[] out = new float[16];
        for (int i = 0; i < 16; i++) {
            out[i] = base + i;
        }
        return out;
    }

    @Test
    void refillReturnsTheSameScratchAndFullyOverwritesIt() {
        Matrix4f scratch = new Matrix4f();
        Matrix4f returned = DirectGlStateTracker.facet$refillSeedMatrix(scratch, values(100f));
        assertSame(scratch, returned);
        assertEquals(100f, scratch.m00(), 0f);
        assertEquals(115f, scratch.m33(), 0f);
        DirectGlStateTracker.facet$refillSeedMatrix(scratch, values(200f));
        assertEquals(200f, scratch.m00(), 0f);
        assertEquals(215f, scratch.m33(), 0f);
    }

    @Test
    void aCopyingConsumerKeepsItsValuesAcrossTheNextRefill() {
        Matrix4f scratch = new Matrix4f();
        Matrix4f consumer = new Matrix4f();
        // The GLSMMatrices setter shape: copy out of the handed matrix, retain nothing.
        consumer.set(DirectGlStateTracker.facet$refillSeedMatrix(scratch, values(1f)));
        DirectGlStateTracker.facet$refillSeedMatrix(scratch, values(50f));
        assertEquals(1f, consumer.m00(), 0f);
        assertEquals(16f, consumer.m33(), 0f);
        assertEquals(50f, scratch.m00(), 0f);
    }

    @Test
    void syncMethodsAllocateNoMatrixTemporaries() throws Exception {
        String source = readTrackerSource();
        assertFalse(source.contains("new Matrix4f().set("),
                "sync seeds must refill the shared scratch, not allocate a Matrix4f per entry");
        assertFalse(source.contains("float[] matrix = new float[16]"),
                "the non-mirror seed must read the register into the shared float scratch");
        assertFalse(source.contains("float[] outcome = new float[16]"),
                "the texture write-back must read into the shared float scratch");
        // Four refill call sites (modelview, projection, texture seed, non-mirror seed)
        // plus the write-back scratch read.
        assertTrue(countOccurrences(source, "facet$refillSeedMatrix(this.syncMatrix4Scratch") >= 4,
                "every GLSM seed in syncFromRegister goes through the scratch refill");
        assertTrue(source.contains("float[] outcome = this.syncMatrixScratch"),
                "syncToRegister's texture write-back uses the shared float scratch");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    private static String readTrackerSource() throws Exception {
        Path direct = Path.of(
                "src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java");
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }
}
