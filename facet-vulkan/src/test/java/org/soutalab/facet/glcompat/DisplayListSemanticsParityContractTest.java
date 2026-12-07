package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmImmediateState;

/**
 * Harvest C-03 (0.3 display-list semantics parity): three small seats the 0.3 line
 * fixed individually and the current line was missing.
 * <ul>
 *   <li>One {@code glCallLists} run is bounded at 64 Ki names (0.3 {@code 8f73bdcdf}):
 *       the count is caller data and an unbounded one stalls the render thread. The
 *       pointer form is the only unbounded entry - every {@code glCallLists} route
 *       (the capture dispatch and the transformer hint) converges on it - so the cap
 *       is pinned in source form on that one seat.</li>
 *   <li>{@code glGetInteger(GL_LIST_INDEX)} answers the list being compiled (the raw
 *       routes already did; the GLSM switch had MODE and BASE but not INDEX), pinned
 *       in source form on the switch.</li>
 *   <li>A {@code GL_COMPILE} list leaves the caller's current colour current
 *       (0.3 {@code c08d23f5e}): the immediate state's save/restore pair, including
 *       the second-arrival drop and the snapshot being consumed either way, pinned
 *       behaviourally here; the DisplayListManager wiring is pinned by
 *       {@code DisplayListRegisterContractTest}.</li>
 * </ul>
 */
final class DisplayListSemanticsParityContractTest {

    @AfterEach
    void resetImmediateState() {
        GlsmImmediateState.current().discardCompileSave();
        GlsmImmediateState.current().color(1.0f, 1.0f, 1.0f, 1.0f);
    }

    @Test
    void callListsRunIsCappedAt64KiNames() throws IOException {
        String draws = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java"));
        assertTrue(draws.contains("MAX_CALL_LIST_NAMES = 1 << 16"),
                "the 64 Ki name bound from 0.3 8f73bdcdf must exist");
        assertTrue(draws.contains("count = MAX_CALL_LIST_NAMES"),
                "an over-bound count is clamped, so a legitimate prefix still replays");
    }

    @Test
    void getIntegerAnswersListIndex() throws IOException {
        String queries = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMQueries.java"));
        assertTrue(queries.contains("GL_LIST_INDEX -> DisplayListManager.getRecordingListId()"),
                "GL_LIST_INDEX must answer the recording list id, like GL_LIST_MODE beside it");
    }

    @Test
    void compileSaveRestoreReturnsTheCallersColour() {
        GlsmImmediateState state = GlsmImmediateState.current();
        state.color(0.0f, 0.0f, 1.0f, 1.0f); // the caller's blue
        state.saveForCompile();
        state.color(1.0f, 0.0f, 0.0f, 1.0f); // the colour the list records
        state.restoreFromCompile();
        assertEquals(0.0f, state.red());
        assertEquals(0.0f, state.green());
        assertEquals(1.0f, state.blue());
        assertEquals(1.0f, state.alpha());
    }

    @Test
    void secondSaveForTheSameCompileIsDropped() {
        GlsmImmediateState state = GlsmImmediateState.current();
        state.color(0.0f, 0.0f, 1.0f, 1.0f);
        state.saveForCompile();
        state.color(1.0f, 0.0f, 0.0f, 1.0f);
        // The other layer's report of the same glNewList must not re-snapshot the
        // list's own colour as the caller's.
        state.saveForCompile();
        state.restoreFromCompile();
        assertEquals(1.0f, state.blue());
    }

    @Test
    void discardedSaveDoesNotBlockTheNextCompile() {
        GlsmImmediateState state = GlsmImmediateState.current();
        state.color(0.0f, 1.0f, 0.0f, 1.0f);
        state.saveForCompile();
        state.color(1.0f, 0.0f, 0.0f, 1.0f);
        state.discardCompileSave(); // a COMPILE_AND_EXECUTE close consumes, not restores
        state.color(0.0f, 0.0f, 1.0f, 1.0f);
        state.saveForCompile();
        state.color(1.0f, 1.0f, 0.0f, 1.0f);
        state.restoreFromCompile();
        assertEquals(1.0f, state.blue(), "the second compile's own snapshot must be the one restored");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
