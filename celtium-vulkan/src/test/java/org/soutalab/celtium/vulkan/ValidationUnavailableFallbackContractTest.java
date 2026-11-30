package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The validation-unavailable fallback (rewrite-regression audit pre-0.2 item S1).
 *
 * <p>Validation is a diagnostic, not a requirement: a machine without the validation layer,
 * without the debug-utils extension, or on an LWJGL binding older than 3.4.3 must still start,
 * with the reason named. The pre-fix behaviour surfaced the missing layer as a reflective
 * {@code InvocationTargetException} during instance creation and the game did not start at all
 * (the AMD tester's crash the bridge's own comment cites). Two halves are pinned here. The
 * bridge half is behavioural: {@link ValidationBridge#unavailableReason()} itself must never
 * throw - whatever the loader does, the answer is {@code null} or a reason - and a binding
 * without the callback type is by itself a reason. The context half cannot run without a GPU,
 * so it is pinned in the source shape this codebase uses for loader-bound seats: the reason is
 * consulted before {@code enable} is attempted, and both failure paths announce
 * {@code CELTIUM_VALIDATION_UNAVAILABLE} and continue with validation off.
 */
class ValidationUnavailableFallbackContractTest {

    @Test
    void unavailableReasonNeverThrowsAndIsNullOrAReason() {
        String reason = assertDoesNotThrow(ValidationBridge::unavailableReason,
                "asking why validation is unavailable must not itself be able to fail startup");
        assertTrue(reason == null || !reason.isBlank(),
                "the answer is null (validation can run) or a named reason, never an empty string");
    }

    @Test
    void aBindingWithoutTheCallbackTypeIsItselfAReason() {
        if (!ValidationBridge.available()) {
            String reason = ValidationBridge.unavailableReason();
            assertNotNull(reason,
                    "without VkDebugUtilsMessengerCallbackEXTI the reason must be reported, not null");
            assertFalse(reason.isBlank(), "the reported reason names what is missing");
        }
    }

    @Test
    void theContextConsultsTheReasonBeforeEnablingAndFallsBackOnBothPaths() throws IOException {
        String source = Files.readString(sourcePath(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanContext.java"));
        int reasonAt = source.indexOf("ValidationBridge.unavailableReason()");
        int enableAt = source.indexOf("ValidationBridge.enable(");
        assertTrue(reasonAt >= 0, "instance creation consults the unavailable reason");
        assertTrue(enableAt > reasonAt,
                "the reason is consulted before enable is attempted, so a missing layer never reaches it");
        assertEquals(2, countOccurrences(source, "CELTIUM_VALIDATION_UNAVAILABLE"),
                "both failure paths (reason given, enable failed) announce the fallback");
        assertEquals(2, countOccurrences(source, "(continuing without validation)"),
                "both failure paths continue without validation instead of failing instance creation");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    private static Path sourcePath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
