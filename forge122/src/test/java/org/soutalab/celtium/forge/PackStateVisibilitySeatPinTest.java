package org.soutalab.celtium.forge;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The forge half of the pack state visibility contract (ledger R-135, ruling
 * Q-A section 7), pinned at the source seams the offline suite can check: the
 * shader pack screen reads the activation machine's state and retained reason,
 * the access seat turns the terminal FAILED transition into exactly one chat
 * message, and both lang files carry the keys those seats format. The
 * machine-side behaviour (transitions fire once, the reason is retained) is
 * covered in the vulkan module's PackStateVisibilityContractTest; the live
 * presentation is a fixture-leg matter.
 */
class PackStateVisibilitySeatPinTest {

    private static final String ACCESS =
            "forge122/src/main/java/org/soutalab/celtium/forge/ui/ShaderPackAccess.java";
    private static final String SCREEN =
            "forge122/src/main/java/org/soutalab/celtium/forge/ui/CeltiumShaderPackScreen.java";
    private static final String LANG_EN =
            "forge122/src/main/resources/assets/celtium/lang/en_US.lang";
    private static final String LANG_JA =
            "forge122/src/main/resources/assets/celtium/lang/ja_JP.lang";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
    }

    @Test
    void theAccessSeatNotifiesOnceOnTerminalFailure() throws Exception {
        String access = source(ACCESS);
        assertTrue(access.contains("runtime.addTransitionListener"),
                "the access seat registers the user-facing transition listener on the runtime it owns");
        assertTrue(access.contains("to == PackActivationMachine.State.FAILED"),
                "the chat notification hangs on the terminal FAILED transition only");
        assertTrue(access.contains("celtium.chat.packFailed"),
                "the notification text comes from the lang files, not a hardcoded string");
        assertTrue(access.contains("printChatMessage"),
                "the notification is printed into the in-game chat");
    }

    @Test
    void theScreenShowsStateAndReason() throws Exception {
        String screen = source(SCREEN);
        assertTrue(screen.contains("runtime().activationMachine()"),
                "the screen reads the activation machine, the one owner of the state");
        assertTrue(screen.contains("machine.lastTransitionReason()"),
                "the failure states show the retained transition reason next to the state");
        assertTrue(screen.contains("celtium.options.shaders.state"),
                "the state line is localised");
    }

    @Test
    void bothLangFilesCarryTheVisibilityKeys() throws Exception {
        for (String lang : new String[] {LANG_EN, LANG_JA}) {
            String text = source(lang);
            for (String key : new String[] {
                    "celtium.options.shaders.state=",
                    "celtium.options.shaders.state.off=",
                    "celtium.options.shaders.state.active=",
                    "celtium.options.shaders.state.backoff=",
                    "celtium.options.shaders.state.failed=",
                    "celtium.options.shaders.state.compileFailed=",
                    "celtium.options.shaders.state.reason=",
                    "celtium.chat.packFailed="}) {
                assertTrue(text.contains(key), lang + " carries " + key);
            }
        }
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
