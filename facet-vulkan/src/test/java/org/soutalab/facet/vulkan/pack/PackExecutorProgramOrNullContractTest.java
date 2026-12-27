package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6618: the executor's per-frame pass loops read each pass' program
 * through the nullable {@code OrderedPass.programOrNull()} instead of
 * {@code program()}, whose {@code Optional} allocation sat on every pass of
 * every frame. The executor needs a device to run, so the hot seats' shape is
 * pinned here as source form (shape-is-contract, house style for device-bound
 * seats); the two accessors' parity over the closed pass vocabulary is pinned
 * behaviourally in the core shader contract tests.
 */
class PackExecutorProgramOrNullContractTest {

    private static final String EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";

    private static final List<String> PASS_PROGRAM_SEATS = List.of(
            "private void registerPrograms()",
            "public boolean executeFrame(",
            "static Map<String, List<String>> buildMipmappedInputsMap(",
            "private static Map<String, List<String>> buildPrunedMipmappedInputsMap(",
            "private boolean isCacheableFullscreenPass(",
            "private VkCommandBuffer tryReplayOrRecordFullscreenChain(");

    @Test
    @DisplayName("executor: no pass seat allocates OrderedPass.program()'s Optional")
    void passProgramSeatsReadNullableBundle() throws IOException {
        String executor = read(EXECUTOR);
        assertFalse(executor.contains(".program()"),
                "no executor pass seat may allocate an Optional via OrderedPass.program()");
        assertTrue(executor.contains(".programOrNull()"),
                "the executor reads pass bundles through programOrNull()");
        for (String signature : PASS_PROGRAM_SEATS) {
            String body = methodBody(executor, signature);
            assertFalse(body.contains(".program()"),
                    signature + " still allocates OrderedPass.program()'s Optional");
            assertTrue(body.contains(".programOrNull()"),
                    signature + " reads the pass program through the nullable accessor");
        }
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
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
        Path fromNested = Paths.get("../..").resolve(repoRelative);
        if (Files.exists(fromNested)) {
            return fromNested;
        }
        throw new IllegalStateException("repo file not found: " + repoRelative);
    }
}
