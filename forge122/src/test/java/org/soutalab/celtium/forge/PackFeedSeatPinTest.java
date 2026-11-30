package org.soutalab.celtium.forge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The feed seat of diagnosis T0-4a, pinned at the source seams: the frame-state
 * feed must NOT run at the world pass head (where the GL matrices still hold the
 * previous frame's 2D GUI state) and MUST run from the camera setup's return,
 * armed by the head so it fires exactly once per pass. The behavioural half -
 * that the matrices sampled there are the frame's 3D perspective pair - is a
 * fixture-leg matter; what the offline suite pins is that the call sits at the
 * seat the diagnosis named and nowhere else.
 */
class PackFeedSeatPinTest {

    private static final String ACCESS =
            "forge122/src/main/java/org/soutalab/celtium/forge/ui/ShaderPackAccess.java";
    private static final String MIXIN =
            "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityRendererMixin.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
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
    void thePassHeadArmsTheFeedButDoesNotRunIt() throws Exception {
        String access = source(ACCESS);
        String head = bodyBetween(access,
                "public static void onWorldPassBegin", "public static void onCameraSetupComplete");
        assertFalse(head.contains("ShaderFrameStateFeeder.fill("),
                "the world pass head feeds the frame state again: at the head the GL "
                        + "matrices are still the previous frame's GUI state (T0-4a)");
        assertTrue(head.contains("passFeedPending = true"),
                "the head no longer arms the deferred feed");
        assertTrue(head.contains("state.sunPathRotation") && head.contains("state.shadowDistance"),
                "the head no longer refreshes the pack's shadow constants on the frame state");
    }

    @Test
    void theCameraSetupHookRunsTheFeed() throws Exception {
        String access = source(ACCESS);
        String hook = bodyBetween(access,
                "public static void onCameraSetupComplete", "private static float[] packShadowConstants");
        assertTrue(hook.contains("ShaderFrameStateFeeder.fill("),
                "the camera-setup hook does not run the frame-state feed");
        assertTrue(hook.contains("passFeedPending"),
                "the camera-setup hook does not consume the armed feed flag");
    }

    @Test
    void theMixinFeedsAtTheCameraSetupReturn() throws Exception {
        String mixin = source(MIXIN);
        String hook = bodyBetween(mixin,
                "The pack's frame-state feed seat", "celtium$seedMirrorAtCameraSetup");
        assertTrue(hook.contains("func_78479_a"),
                "the feed hook is not anchored on setupCameraTransform (func_78479_a)");
        assertTrue(hook.contains("RETURN"),
                "the feed hook does not sit at the camera setup's return");
        assertTrue(hook.contains("onCameraSetupComplete"),
                "the feed hook does not call the access seat's camera-setup hook");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
