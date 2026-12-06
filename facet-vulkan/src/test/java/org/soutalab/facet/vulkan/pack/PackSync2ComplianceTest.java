package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compliance guard for V040-FINAL-PLAN §2.2 P3/P4 and §2.4 (Vulkan 1.3 synchronization2):
 * the shader-pack execution package must record all barriers via {@code vkCmdPipelineBarrier2}
 * and carry zero legacy VK10 {@code vkCmdPipelineBarrier(} invocations.
 */
final class PackSync2ComplianceTest {

    @Test
    void packPackageUsesOnlySynchronization2Barriers() throws IOException {
        Path packDir = Path.of("src/main/java/org/soutalab/facet/vulkan/pack");
        assertTrue(Files.isDirectory(packDir), "pack source dir missing: " + packDir.toAbsolutePath());

        List<String> violations = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(packDir)) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")
                            || trimmed.startsWith("import ")) {
                        continue;
                    }
                    if (trimmed.contains("vkCmdPipelineBarrier(")) {
                        violations.add(file.getFileName() + ":" + (i + 1) + ": " + trimmed);
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "Legacy VK10 vkCmdPipelineBarrier( found in vulkan/pack (use vkCmdPipelineBarrier2): "
                        + violations);
    }
}
