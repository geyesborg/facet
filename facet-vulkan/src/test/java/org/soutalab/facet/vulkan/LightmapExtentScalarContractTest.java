package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next-seat contract for the light map supply seat
 * ({@code Lane2ImmediateRecorder.ensureLightmapMirror}), the last production
 * reader of the allocating {@link LightmapExtent#resolve}. The seat holds the
 * resolved extent across the full-frame worker wait, the decision logging and
 * the mirror creation, so a shared scratch a refill could clobber cannot serve
 * it. The scalar getters {@link LightmapExtent#resolveWidth} /
 * {@link LightmapExtent#resolveHeight} need no scratch at all, so the seat now
 * reads the components as locals, and the allocating form is rebuilt on them.
 * <p>
 * The execution tests drive the production scalar getters and judge by their
 * return values: each component equals the allocating form's for the same
 * inputs, across the owner-outranks-stub, stub-only, half-record and
 * nothing-answers cases. One assertion is a source pin, and says so per
 * AGENTS.md: which form the seat calls is a wiring shape no device-free
 * execution can observe (the seat is device-bound), so the shape itself is
 * the contract there. The pin is scoped to the seat's own method body.
 */
class LightmapExtentScalarContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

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

    private static String body(String source, String startMarker, String endMarker) {
        int startAt = source.indexOf(startMarker);
        int endAt = source.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return source.substring(startAt, endAt);
    }

    @Test
    void theScalarComponentsEqualTheAllocatingFormsForTheSameInputs() {
        int[][] cases = {
                // {stubWidth, stubHeight, ownerSide}
                {32, 32, 16},
                {0, 0, 16},
                {32, 48, 0},
                {0, 0, 0},
                {1, 1, 0},
                {1, 16, 0},
                {16, 1, 0},
                {1, 1, 16},
                {2, 2, 0},
                {256, 256, 0},
                {0, 0, 2},
        };
        for (int[] c : cases) {
            int[] allocating = LightmapExtent.resolve(c[0], c[1], c[2]);
            assertEquals(allocating[0], LightmapExtent.resolveWidth(c[0], c[1], c[2]),
                    "width for stub=" + c[0] + "x" + c[1] + " owner=" + c[2]);
            assertEquals(allocating[1], LightmapExtent.resolveHeight(c[0], c[1], c[2]),
                    "height for stub=" + c[0] + "x" + c[1] + " owner=" + c[2]);
        }
    }

    @Test
    void theComponentsKeepTheResolvesPriorityAndSentinels() {
        // The owner's pixels outrank the stub's record, in both components.
        assertEquals(16, LightmapExtent.resolveWidth(32, 48, 16));
        assertEquals(16, LightmapExtent.resolveHeight(32, 48, 16));
        // A non-square stub record answers only when no array does, and each
        // component keeps its own side of the record.
        assertEquals(32, LightmapExtent.resolveWidth(32, 48, 0));
        assertEquals(48, LightmapExtent.resolveHeight(32, 48, 0));
        // A half-recorded extent is no extent in either component.
        assertEquals(0, LightmapExtent.resolveWidth(1, 16, 0));
        assertEquals(0, LightmapExtent.resolveHeight(1, 16, 0));
        assertEquals(0, LightmapExtent.resolveWidth(16, 1, 0));
        assertEquals(0, LightmapExtent.resolveHeight(16, 1, 0));
    }

    @Test
    void theLightmapSupplySeatReadsTheScalarGettersNotTheAllocatingForm() throws IOException {
        String recorder = read(RECORDER);
        String lightmap = body(recorder,
                "void ensureLightmapMirror()",
                "boolean facet$uploadLightmapOwnerPixels");
        assertTrue(lightmap.contains("LightmapExtent.resolveWidth(stubWidth, stubHeight, ownerSide)"),
                "the lightmap supply must read the resolved width through the scalar getter");
        assertTrue(lightmap.contains("LightmapExtent.resolveHeight(stubWidth, stubHeight, ownerSide)"),
                "the lightmap supply must read the resolved height through the scalar getter");
        assertFalse(lightmap.contains("LightmapExtent.resolve(stubWidth, stubHeight, ownerSide)"),
                "the lightmap supply must not take a fresh int[2] per supply attempt");
    }
}
