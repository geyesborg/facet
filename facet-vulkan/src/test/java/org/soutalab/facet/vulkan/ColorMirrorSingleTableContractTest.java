package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-0973: under {@code RenderStateTable.SINGLE_TABLE} the colour mirror was permanently
 * reported empty. The {@code GlStateManager.color} hook writes the game's colour into the
 * single table and cancels the call, so the backend route that used to invoke
 * {@code Lane2ImmediateRecorder.setColor} never runs and {@code colorMirrorHasValue} stays
 * {@code false} for the whole session. Every gate on that flag then fell back to a
 * {@code GL_CURRENT_COLOR} read that the same hook had frozen at white: the sky dome
 * (format 7) drew white and the vignette (format 6) composited at full strength - the grey
 * slab clouds, desaturated sky and dark corners the q-0969 acceptance leg measured.
 *
 * <p>The fix is the {@code hasColorMirrorValue()} helper: on the single-table route the
 * funnel's colour accessors read the table, so the mirror colour is valid from the start
 * (the table's initial colour is GL's own initial current colour). The delegation half of
 * that claim is executed behaviourally below; the gate wiring is pinned by source reading
 * in the house style, because opening a recorder group needs a live frame.
 */
class ColorMirrorSingleTableContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String MODEL_REPLAY =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java";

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

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void funnelColourAccessorsReadTheTableTheHookWrites() {
        // The behavioural ground of the fix: a colour written into the table (which is
        // exactly what the SINGLE_TABLE branch of the GlStateManager.color hook does)
        // is what the funnel's colour accessors answer, with no setColor call anywhere.
        RenderStateTable table = new RenderStateTable();
        NativeRasterState raster = new NativeRasterState();
        Lane2ImmediateState state = new Lane2ImmediateState(
                raster, new NativeTextureBindings(raster), table);

        assertEquals(1.0f, state.colorRed(), 0.0f, "initial colour is GL's white");
        assertEquals(1.0f, state.colorAlpha(), 0.0f, "initial alpha is GL's 1");

        table.setColor(0.25f, 0.5f, 0.75f, 0.5f);
        assertEquals(0.25f, state.colorRed(), 0.0f);
        assertEquals(0.5f, state.colorGreen(), 0.0f);
        assertEquals(0.75f, state.colorBlue(), 0.0f);
        assertEquals(0.5f, state.colorAlpha(), 0.0f);
    }

    @Test
    void helperAdmitsTheMirrorOnTheSingleTableRoute() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("boolean hasColorMirrorValue()"),
                "the recorder must expose the hasColorMirrorValue() helper");
        assertTrue(recorder.contains(
                        "return this.colorMirrorHasValue\n"
                                + "                || org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE;"),
                "the helper must admit the mirror whenever SINGLE_TABLE is on");
    }

    @Test
    void noGateReadsTheRawFlagInTheRecorder() throws IOException {
        String recorder = read(RECORDER);
        // Remaining raw mentions are only: the field declaration, the helper body and
        // javadoc, and the setColor assignment. Any other read is a gate that would
        // freeze again on the single-table route.
        int raw = occurrences(recorder, "colorMirrorHasValue");
        int viaHelper = occurrences(recorder, "hasColorMirrorValue()");
        assertTrue(viaHelper >= 6,
                "every former gate must go through the helper, found " + viaHelper);
        assertEquals(0, occurrences(recorder, "this.colorMirrorHasValue &&"),
                "a group-split gate still reads the raw flag");
        assertEquals(0, occurrences(recorder, "&& this.colorMirrorHasValue)"),
                "the colourless-group gate still reads the raw flag");
        assertEquals(0, occurrences(recorder, "if (!this.colorMirrorHasValue)"),
                "the snapshot gate still reads the raw flag");
        assertTrue(raw > 0, "sanity: the field itself still exists");
    }

    @Test
    void modelReplayReadsColourValidityThroughTheHelper() throws IOException {
        String replay = read(MODEL_REPLAY);
        assertFalse(replay.contains(".colorMirrorHasValue"),
                "ModelReplay must not read the raw flag");
        assertTrue(occurrences(replay, ".hasColorMirrorValue()") >= 5,
                "all five ModelReplay colour-validity reads must use the helper");
    }

    @Test
    void singleTableIsTheProductionRoute() {
        assertTrue(RenderStateTable.SINGLE_TABLE,
                "this contract guards the single-table route; if the cutover is ever "
                        + "reverted the helper degrades to the legacy flag on its own");
    }
}
