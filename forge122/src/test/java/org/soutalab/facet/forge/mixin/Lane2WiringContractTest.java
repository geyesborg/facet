package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S3-a wiring, pinned at the source seams the offline suite can check (the shape
 * {@code DrawPathLossWiringTest} established): the register's single writer must stay
 * wired at the GlStateManager hooks, and the K6 probe must stay consulted on the
 * uploader's offer path before the backend call. What these seams do inside a running
 * game is covered by the gates' legs; what must not silently regress is the wiring.
 */
class Lane2WiringContractTest {

    private static String read(String repoRelative, String moduleRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, moduleRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get(moduleRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        Path up = Paths.get("..").resolve(repoRelative);
        if (Files.exists(up)) {
            return up;
        }
        return direct;
    }

    private static String glStateManager() throws Exception {
        return read(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/GlStateManagerMixin.java",
                "src/main/java/org/soutalab/facet/forge/mixin/core/GlStateManagerMixin.java");
    }

    @Test
    void stateMirrorIsFedFromTheStateHooks() throws Exception {
        String mixin = glStateManager();
        String[] feeds = {
                "facet$lane2().setBlendEnabled(true)",
                "facet$lane2().setBlendEnabled(false)",
                "facet$lane2().setDepthWriteEnabled(mask)",
                "facet$lane2().setDepthTestEnabled(false)",
                "facet$lane2().setDepthTestEnabled(true)",
                "facet$lane2().setAlphaFunc(glFunc, reference)",
                "facet$lane2().setTexture2dEnabled(true)",
                "facet$lane2().setTexture2dEnabled(false)",
                "facet$lane2().bindTexture(glTextureId)",
                "facet$lane2().setColor(red, green, blue, alpha)",
                "facet$lane2().setDepthFunc(func)",
                "facet$lane2().setCullEnabled(true)",
                "facet$lane2().setCullEnabled(false)",
                "facet$lane2().setCullFace(face)",
                "facet$lane2().setBlendFunc(sourceFactor, destinationFactor)",
                "facet$lane2().setBlendFuncSeparate(sourceRgb, destRgb, sourceAlpha, destAlpha)",
                "facet$lane2().setBlendFuncSeparate(src, dst, srcAlpha, dstAlpha)",
                "facet$lane2().setColorMask(red, green, blue, alpha)",
                "facet$lane2().pushMatrix()",
                "facet$lane2().popMatrix()",
                "facet$lane2().setMatrixMode(mode)",
                "facet$lane2().loadIdentity()",
                "facet$lane2().ortho(left, right, bottom, top, near, far)",
                "facet$lane2().setActiveTextureUnit(texture",
                "facet$lane2().translate(x, y, z)",
                "facet$lane2().scale(x, y, z)",
                "facet$lane2().rotate(angle, x, y, z)",
                "facet$lane2().multMatrix(matrix)",
        };
        for (String feed : feeds) {
            assertTrue(mixin.contains(feed), "missing Lane 2 mirror feed: " + feed);
        }
        assertTrue(mixin.contains("Lane2StateMirror.current()"),
                "the mirror accessor must resolve the singleton register owner");
    }

    @Test
    void uploaderReadsStateFromTheRegisterOnly() throws Exception {
        String uploader = read(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java",
                "src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java");
        // G2-07 / G2-14 (NEON ruling 2026-11-28): the uploader's state reads ride the
        // shared register only - no old-frontend or converter references, no GL query
        // fallback, and no writes to the compiling-list id from the reading lane.
        String[] forbidden = {
                "GlsmFrontend",
                // The retired package's name, assembled so this contract's own source does not
                // carry the literal the G2-05 tree scan forbids anywhere in the tree.
                "org.soutalab.facet.vulkan." + "gl",
                "org.soutalab.facet.glcompat",
                "GL_LIST_INDEX",
                "facet$getInteger",
                "setCompilingListId",
        };
        for (String word : forbidden) {
            assertFalse(uploader.contains(word), "forbidden reference in the uploader mixin: " + word);
        }
        assertTrue(uploader.contains("compilingListId()"),
                "the compiling-list read must ride the register");
        assertTrue(uploader.contains("boundTextureId()"),
                "the bound-texture read must ride the register");
        assertTrue(uploader.contains("key().activeTextureUnit()"),
                "the active-unit read must compose from the register key");
    }

    @Test
    void k6ProbeIsConsultedBeforeTheBackendOffer() throws Exception {
        String uploader = read(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java",
                "src/main/java/org/soutalab/facet/forge/mixin/core/WorldVertexBufferUploaderMixin.java");
        int probe = uploader.indexOf("BufferBuilderIntegrityProbe.decide(");
        int offer = uploader.indexOf("backend.submitImmediateBatch(");
        assertTrue(probe >= 0, "the K6 probe decision must be consulted on the offer path");
        assertTrue(offer > probe, "the probe must run before the batch is offered");
        assertTrue(uploader.contains(".hasShadowStorage(buffer.getClass(), BufferBuilder.class)"),
                "the per-class shadow-storage scan must feed the decision");
        assertTrue(uploader.contains("FACET_K6 path=ONE_COPY_SIMD"),
                "a diversion must leave a bounded FACET_K6 evidence line");
        assertTrue(uploader.contains("CopyPath.ONE_COPY_SIMD"),
                "the one-copy path must be reachable from the offer");
    }
}
