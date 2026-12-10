package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #446 residual (q-facet-v040-1097): removeSection and clearWorld used
 * to nest the frontend monitor around the store monitor. The upload path
 * already runs lock-free on the store monitor alone; these two cold paths now
 * match it - removeSection removes from the store outside the frontend
 * monitor (only the lock-less occlusion streak stays inside), and clearWorld
 * builds and requirement-arms the replacement store while unpublished,
 * taking the frontend monitor only for the swap and state reset. The store
 * reference and the remembered vertex requirements are volatile so the swap
 * is safely published to the lock-free readers. The frontend seats are
 * device-bound, so the wiring is pinned by source contract.
 */
class Lane1DoubleMonitorContractTest {

    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "missing " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new IllegalStateException("unterminated " + signature);
    }

    @Test
    void storeAndRequirementsAreVolatileForLockFreeReaders() throws IOException {
        String source = read(FRONTEND);
        assertTrue(source.contains("private volatile TerrainSectionStore store;"));
        assertTrue(source.contains(
                "private volatile org.soutalab.facet.core.shader.TerrainVertexRequirements appliedRequirements"));
    }

    @Test
    void removeSectionTakesStoreMonitorOutsideFrontendMonitor() throws IOException {
        String source = read(FRONTEND);
        assertFalse(source.contains("public synchronized void removeSection"));
        String body = methodBody(source, "public void removeSection(");
        int storeRemove = body.indexOf("current.remove(");
        int frontendLock = body.indexOf("synchronized (this)");
        int occlusionRemove = body.indexOf("occlusionManager.removeSection(");
        assertTrue(storeRemove >= 0 && frontendLock > storeRemove,
                "store removal must precede the frontend monitor");
        assertTrue(occlusionRemove > frontendLock,
                "occlusion streak removal stays under the frontend monitor");
    }

    @Test
    void clearWorldArmsReplacementBeforePublishingIt() throws IOException {
        String source = read(FRONTEND);
        assertFalse(source.contains("public synchronized void clearWorld"));
        String body = methodBody(source, "public void clearWorld()");
        int build = body.indexOf("new TerrainSectionStore(");
        int arm = body.indexOf("replacement.setRequirements(snapshot");
        int frontendLock = body.indexOf("synchronized (this)");
        int publish = body.indexOf("this.store = replacement;");
        assertTrue(build >= 0 && arm > build, "replacement is built then armed");
        assertTrue(frontendLock > arm, "arming happens outside the frontend monitor");
        assertTrue(publish > frontendLock, "publication happens inside the swap");
        assertTrue(body.contains("if (appliedRequirements != snapshot)"),
                "a pack switch during the build is re-applied before publication");
    }
}
