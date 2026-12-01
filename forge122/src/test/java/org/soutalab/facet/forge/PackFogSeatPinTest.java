package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The fog supply seats of hunt H1-09, pinned at the source seams: the frame
 * feed runs at the camera setup's return, but in the world pass the host's
 * fog colour update and fog setup ({@code func_78468_a}) run after the camera
 * transform, so the fog facts the feed sampled there were the previous
 * frame's. The fog setup's return now re-samples just the fog into the same
 * frame state, before anything in the pass renders and long before the pack
 * executor consumes the state at the pass' end. The behavioural half - that
 * the values read there are this frame's fog - is a fixture-leg matter; what
 * the offline suite pins is that the sampler reads the mode beside the span
 * and that the re-sample sits at the fog setup's return and nowhere else.
 */
class PackFogSeatPinTest {

    private static final String FEEDER =
            "forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java";
    private static final String ACCESS =
            "forge122/src/main/java/org/soutalab/facet/forge/ui/ShaderPackAccess.java";
    private static final String MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/EntityRendererMixin.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
    }

    private static Path findRepoFile(String direct, String fromModule) {
        Path directPath = Paths.get(direct);
        if (Files.exists(directPath)) {
            return directPath;
        }
        Path modulePath = Paths.get(fromModule);
        if (Files.exists(modulePath)) {
            return modulePath;
        }
        return directPath;
    }

    /** The body of one method: from its declaration marker to the next marker. */
    private static String bodyBetween(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        assertTrue(start >= 0, "marker not found: " + startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "end marker not found after: " + startMarker);
        return text.substring(start, end);
    }

    @Test
    void theFogSamplerReadsTheModeBesideTheSpan() throws Exception {
        String feeder = source(FEEDER);
        String fillFog = bodyBetween(feeder,
                "public static void fillFog", "celestial + shadow math");
        assertTrue(fillFog.contains("GL11.GL_FOG_COLOR"),
                "the fog sampler no longer reads the fog colour");
        assertTrue(fillFog.contains("GL11.GL_FOG_DENSITY")
                        && fillFog.contains("GL11.GL_FOG_START")
                        && fillFog.contains("GL11.GL_FOG_END"),
                "the fog sampler no longer reads the fog span");
        assertTrue(fillFog.contains("state.fogMode = GL11.glGetInteger(GL11.GL_FOG_MODE)"),
                "the fog sampler does not read the host's GL fog mode (hunt H1-09)");
        String fill = bodyBetween(feeder,
                "public static void fill(", "public static void fillFog");
        assertTrue(fill.contains("fillFog(state)"),
                "the frame feed no longer samples the fog through the shared sampler");
    }

    @Test
    void theFogSetupReturnReSamplesTheFog() throws Exception {
        String access = source(ACCESS);
        String hook = bodyBetween(access,
                "public static void onFogSetupComplete", "public static void noteFogFeedFailure");
        assertTrue(hook.contains("ShaderFrameStateFeeder.fillFog("),
                "the fog-setup hook does not re-sample the fog");
        assertTrue(hook.contains("rt.packActive()"),
                "the fog-setup hook does not gate on an active pack");

        String mixin = source(MIXIN);
        String seat = bodyBetween(mixin,
                "The pack's fog re-sample seat (hunt H1-09)", "facet$seedMirrorAtCameraSetup");
        assertTrue(seat.contains("@Inject(method = \"func_78468_a\""),
                "the fog re-sample is not injected at setupFog (func_78468_a)");
        assertTrue(seat.contains("@At(\"RETURN\")"),
                "the fog re-sample does not run at the fog setup's return");
        assertTrue(seat.contains("ShaderPackAccess.onFogSetupComplete()"),
                "the fog-setup seat does not call the re-sample hook");
        assertTrue(seat.contains("noteFogFeedFailure"),
                "the fog-setup seat does not count its failures");
    }
}
