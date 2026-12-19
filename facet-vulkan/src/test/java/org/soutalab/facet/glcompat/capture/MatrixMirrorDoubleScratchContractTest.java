package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.DoubleBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822 next89: {@code DirectGlCaptureEntry.propagateMatrixToLane2Mirror}
 * narrowed the guest's double matrix into a fresh {@code float[16]} on every
 * mirrored {@code glLoadMatrixd}/{@code glMultMatrixd} call (the
 * GL_ZERO_TO_ONE + GL_PROJECTION seat). The mirror's
 * {@code loadMatrix}/{@code multiplyMatrix} consume the array synchronously -
 * on the table path {@code RenderStateTable.setCurrentMatrix}/
 * {@code multMatrix} copy it into the stack, on the non-table path
 * {@code Lane2ImmediateState} arraycopies or multiplies out of it - and never
 * retain it, so the conversion now refills one shared scratch.
 *
 * <p>The execution tests drive the production conversion helper. One
 * assertion is a source pin, and says so per AGENTS.md: which conversion
 * form the propagation seat calls is a wiring shape no device-free
 * execution can observe (the seat needs a live capture dispatch under
 * ZERO_TO_ONE), so the shape itself is the contract there.
 */
class MatrixMirrorDoubleScratchContractTest {

    private static final String ENTRY =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    private static DoubleBuffer doubles(double first) {
        double[] values = new double[16];
        for (int i = 0; i < 16; i++) {
            values[i] = first + i * 0.5d;
        }
        return DoubleBuffer.wrap(values);
    }

    @Test
    void theConversionReturnsOneSharedScratchInstance() {
        float[] first = DirectGlCaptureEntry.facet$matrixMirrorDoubleScratch(doubles(1.0d));
        float[] second = DirectGlCaptureEntry.facet$matrixMirrorDoubleScratch(doubles(2.0d));
        assertSame(first, second, "the double-to-float conversion must refill one shared scratch");
        assertEquals(16, first.length);
    }

    @Test
    void theConversionNarrowsEveryElement() {
        float[] scratch = DirectGlCaptureEntry.facet$matrixMirrorDoubleScratch(doubles(-3.25d));
        for (int i = 0; i < 16; i++) {
            assertEquals((float) (-3.25d + i * 0.5d), scratch[i], 0.0f, "element " + i);
        }
    }

    @Test
    void aRefillFullyOverwritesThePreviousMatrix() {
        float[] scratch = DirectGlCaptureEntry.facet$matrixMirrorDoubleScratch(doubles(100.0d));
        DirectGlCaptureEntry.facet$matrixMirrorDoubleScratch(doubles(7.0d));
        for (int i = 0; i < 16; i++) {
            assertEquals((float) (7.0d + i * 0.5d), scratch[i], 0.0f,
                    "a later conversion must leave no tail of the earlier matrix at " + i);
        }
    }

    @Test
    void thePropagationSeatConvertsThroughTheScratch() throws IOException {
        String entry = read(ENTRY);
        assertTrue(entry.contains("facet$matrixMirrorDoubleScratch(MemoryUtil.memDoubleBuffer(address, 16))"),
                "propagateMatrixToLane2Mirror must convert through the shared scratch, not a fresh float[16]");
    }
}
