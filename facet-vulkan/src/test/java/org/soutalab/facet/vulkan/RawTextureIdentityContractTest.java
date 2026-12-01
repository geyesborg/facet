package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Item 365 M-B, re-based by the issue #440 fix: the C7 premise and its fix as a CPU contract, no GPU
 * and no leg (ITEM365-AUDIT section 6). One framebuffer (Xaero's atlas framebuffer, per the M-A static
 * recheck) has its colour attachment swapped between two atlas textures on atlas rollover. Under the
 * texture keying each texture owns its identity and both names stay resolvable across the swap and
 * the rollover back; the scenario runs in-process and again in a forked JVM
 * ({@link RawTextureIdentityForkMain}).
 * <p>
 * The census contract is only half of the #440 fix: the draws also have to be recorded under the new
 * attachment's identity, which is the re-latch decision pinned by {@link RawAttachRelatchContractTest}.
 * Whether the whole fix renders the icons in a real leg is the acceptance leg's question (entity scene,
 * AMD and Intel), not this test's.
 */
class RawTextureIdentityContractTest {

    @Test
    void textureIdentityKeepsBothAtlasNamesResolvable() {
        RawTextureIdentityForkMain.run();
    }

    @Test
    void forkAgrees() throws Exception {
        String output = fork("org.soutalab.facet.vulkan.RawTextureIdentityForkMain");
        assertTrue(output.contains("FACET_RAW_TEXTURE_IDENTITY_FORK PASS"),
                "forked arm did not report PASS: " + output);
    }

    private static String fork(String mainClass) throws Exception {
        String java = System.getProperty("java.home") + "/bin/java";
        Process process = new ProcessBuilder(java,
                "-cp", System.getProperty("java.class.path"),
                mainClass)
                .redirectErrorStream(true)
                .start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        }
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "forked arm timed out: " + mainClass);
        assertEquals(0, process.exitValue(), "forked arm failed: " + output);
        return output.toString();
    }
}
