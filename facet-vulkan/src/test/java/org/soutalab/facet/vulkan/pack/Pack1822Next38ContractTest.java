package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next38 bundle: the per-frame scratch lists in
 * {@code PackAttachments}' copy / shadow-snapshot methods on main
 * {@code 0262ccaa6}.
 *
 * <p>Converted (retention premise checked against the originals: every
 * scratch list below was built, filled and consumed synchronously inside
 * its own call and retained nowhere; callers are per-frame seats in
 * {@code PackFrameExecutor} - the shadow snapshot/restore pair, the
 * depthtex copies and the ping-pong own-write copies):
 * <ul>
 *   <li>{@code snapshotStaticTerrainShadow} / {@code restoreStaticTerrainShadow}:
 *       {@code ArrayList} names scratch plus three Collection enhanced-for
 *       iterators become an exact-size {@code String[]} with a count and
 *       indexed loops.</li>
 *   <li>{@code copyReadToWrites}: the {@code ArrayList} dest scratch and
 *       its iterators become an exact-size {@code Target[]}; the
 *       single-destination {@code copyReadToWrite} no longer wraps its
 *       name in {@code List.of} but passes a one-element array to the
 *       same array-based body.</li>
 *   <li>{@code copyReadsToOwnWrites}: same shape for the eligible-target
 *       scratch; {@code copyReadToOwnWrite} passes its array directly.</li>
 * </ul>
 *
 * <p>These methods drive Vulkan command recording, so they cannot be
 * executed device-free. The pin here is structural: the exact-size array
 * shape itself is the allocation contract for these seats, as the
 * repository's AGENTS.md permits when stated so. Behaviour (which
 * targets are selected, in which order, and which transitions/copies
 * are recorded) is unchanged code around the scratch, covered by the
 * existing pack test suite on CI.
 */
class Pack1822Next38ContractTest {

    private static final String ATTACHMENTS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("unbalanced method body: " + signature);
    }

    private static void assertArrayScratch(String body, String seat) {
        assertFalse(body.contains("new ArrayList"), seat + ": ArrayList scratch is back");
        assertFalse(body.contains("List.of("), seat + ": List.of wrapper is back");
        assertFalse(body.contains("for (String "), seat + ": Collection enhanced-for is back");
        assertFalse(body.contains("for (Target "), seat + ": Collection enhanced-for is back");
    }

    @Test
    @DisplayName("shadow snapshot/restore use exact-size array name scratch")
    void shadowSnapshotArrayScratch() throws IOException {
        String src = read(ATTACHMENTS);
        String snap = methodBody(src, "boolean snapshotStaticTerrainShadow(");
        assertArrayScratch(snap, "snapshotStaticTerrainShadow");
        assertTrue(snap.contains("new String[shadowOutputTargets.size()]"));
        assertTrue(snap.contains("names[nameCount++] = name"));
        String restore = methodBody(src, "boolean restoreStaticTerrainShadow(");
        assertArrayScratch(restore, "restoreStaticTerrainShadow");
        assertTrue(restore.contains("new String[shadowOutputTargets.size()]"));
        assertTrue(restore.contains("names[nameCount++] = name"));
    }

    @Test
    @DisplayName("copyReadToWrites uses array scratch; single-dest entry passes an array")
    void copyReadArrayScratch() throws IOException {
        String src = read(ATTACHMENTS);
        String single = methodBody(src, "void copyReadToWrite(VkCommandBuffer cmd, String sourceName, String destName)");
        assertTrue(single.contains("new String[]{destName}"));
        assertFalse(single.contains("List.of("));
        String impl = methodBody(src, "private void copyReadToWrites(VkCommandBuffer cmd, String sourceName, String[] destNames");
        assertArrayScratch(impl, "copyReadToWrites array body");
        assertTrue(impl.contains("new Target[destNameCount]"));
        assertTrue(impl.contains("dests[destCount++] = dest"));
    }

    @Test
    @DisplayName("copyReadsToOwnWrites uses array scratch; single entry passes an array")
    void copyOwnWriteArrayScratch() throws IOException {
        String src = read(ATTACHMENTS);
        String single = methodBody(src, "void copyReadToOwnWrite(VkCommandBuffer cmd, String name)");
        assertTrue(single.contains("new String[]{name}"));
        assertFalse(single.contains("List.of("));
        String impl = methodBody(src, "private void copyReadsToOwnWrites(VkCommandBuffer cmd, String[] names");
        assertArrayScratch(impl, "copyReadsToOwnWrites array body");
        assertTrue(impl.contains("new Target[nameCount]"));
        assertTrue(impl.contains("eligible[eligibleCount++] = target"));
    }
}
