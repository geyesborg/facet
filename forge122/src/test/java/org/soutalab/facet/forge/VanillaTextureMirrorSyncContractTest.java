package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.hooks.GLSMHooks;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GLSM texture-bind mirror contract (census q-facet-v040-0943, seats (a)/(f);
 * wiring q-facet-v040-0948).
 * <p>
 * The invariant: <b>every executed {@code GL_TEXTURE_2D} bind through the converted
 * route writes vanilla's {@code GlStateManager} texture mirror for its unit - cache
 * hits included</b>. Before this wiring, GLSM raised the report on every bind and the
 * host callback it reports to was never registered, so the mirror kept whatever the
 * vanilla route last wrote (or its initial 0) while converted binds moved on; a
 * reflective reader restoring a prior binding from the mirror then unbound unit 0 or
 * restored a long-dead name.
 * <ul>
 * <li>the functional half installs the host callback and drives the exact dispatch
 * GLSM performs per bind, asserting the mirror follows every report - a repeated
 * report of the same name (the cache-hit shape) and an unbind (name 0) included;</li>
 * <li>the source half pins the seats the functional half cannot reach in a unit test:
 * GLSM reports on both of its bind paths with the caching path's report outside the
 * cache-miss branch, the registration is installed from mod construction, and the
 * access-transformer entries the mirror write stands on stay in place;</li>
 * <li>the no-arg {@code glPushAttrib()} mask matches vanilla's own entry (census seat
 * (d)): 8256, the mask {@code GlStateManager.pushAttrib()} passes to GL, not the
 * inherited enable-bit-only shape.</li>
 * </ul>
 */
class VanillaTextureMirrorSyncContractTest {

    @Test
    void theMirrorFollowsEveryReportedBind() {
        VanillaTextureMirrorSync.install();
        assertNotNull(GLSMHooks.textureBindSyncCallback,
                "install() must register the GLSM bind-sync callback; without it every "
                        + "converted bind report is dropped and the mirror goes stale");

        final int before1 = GlStateManager.textureState[1].textureName;
        final int before2 = GlStateManager.textureState[2].textureName;
        try {
            GLSMHooks.notifyTextureBindSync(1, 4242);
            assertEquals(4242, GlStateManager.textureState[1].textureName,
                    "a converted bind must land in the vanilla mirror for its unit");
            GLSMHooks.notifyTextureBindSync(1, 4242);
            assertEquals(4242, GlStateManager.textureState[1].textureName,
                    "a repeated report (the cache-hit shape: GLSM executed no new bind "
                            + "command) must still be written - the invariant is per "
                            + "executed bind request, not per state change");
            GLSMHooks.notifyTextureBindSync(2, 99);
            assertEquals(99, GlStateManager.textureState[2].textureName,
                    "the write is addressed by the reported unit, not by vanilla's own "
                            + "active-unit tracking");
            assertEquals(4242, GlStateManager.textureState[1].textureName,
                    "a bind on another unit must not disturb this unit's mirror");
            GLSMHooks.notifyTextureBindSync(1, 0);
            assertEquals(0, GlStateManager.textureState[1].textureName,
                    "an unbind is a bind of name 0 and must be mirrored as such");
        } finally {
            GlStateManager.textureState[1].textureName = before1;
            GlStateManager.textureState[2].textureName = before2;
        }
    }

    @Test
    void unitsOutsideVanillasTableAreDroppedQuietly() {
        VanillaTextureMirrorSync.install();
        assertDoesNotThrow(() -> GLSMHooks.notifyTextureBindSync(-1, 5),
                "a negative unit has no mirror slot and must be dropped, not thrown "
                        + "into the bind that reported it");
        assertDoesNotThrow(
                () -> GLSMHooks.notifyTextureBindSync(GlStateManager.textureState.length + 100, 5),
                "a unit beyond vanilla's own table has no mirror slot either");
    }

    @Test
    void glsmReportsBindsOnBothPathsAndOutsideTheCacheMissBranch() throws Exception {
        final String textures = readSource(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java");
        // q-1353 cleanroom restructure: both paths report through the shared
        // finishTextureBind tail, whose body carries the mirror report.
        assertTrue(textures.contains("notifyTextureBindSync(target, activeUnit, texture);"),
                "finishTextureBind must carry the mirror report");
        final String report = "finishTextureBind(target, activeUnit, texture, claim);";
        final int first = textures.indexOf(report);
        final int second = textures.indexOf(report, first + 1);
        assertTrue(first >= 0 && second > first,
                "GLSMTextures.glBindTexture must report on both of its paths (the "
                        + "non-caching path and the caching path); found fewer than two "
                        + "report sites");
        assertTrue(textures.contains(
                        "Mirror executed binds even during GL_COMPILE_AND_EXECUTE recording and on cache hits."),
                "the caching path's report carries the cache-hit comment; it moved or "
                        + "was removed, re-check that cache hits are still reported");

        final int cacheBranch = textures.indexOf("if (cachedBinding != texture");
        assertTrue(cacheBranch >= 0 && cacheBranch < second,
                "the caching path's report must follow the cache branch in the source");
        final String between = textures.substring(cacheBranch, second);
        final int setBinding = between.indexOf("mod(textureUnit).setBinding(texture, target);");
        assertTrue(setBinding >= 0, "the cache-miss branch body changed shape; re-pin this test");
        assertTrue(between.indexOf("\n        }\n", setBinding) >= 0,
                "the caching path's report must sit after the cache-miss branch closes: "
                        + "inside the branch it would fire only on cache misses and the "
                        + "mirror would go stale on every hit");
    }

    @Test
    void theHostRegistrationAndItsAccessTransformerSeatStayWired() throws Exception {
        final String sync = readSource(
                "forge122/src/main/java/org/soutalab/facet/forge/VanillaTextureMirrorSync.java");
        assertTrue(sync.contains("GLSMHooks.textureBindSyncCallback = VanillaTextureMirrorSync::onTextureBound;"),
                "the sync must be the registered GLSM bind-sync callback");
        assertTrue(sync.contains("state.textureName = textureId;"),
                "the callback must write the reported name into the unit's vanilla "
                        + "texture state - that write is the whole mirror");

        final String mod = readSource("forge122/src/main/java/org/soutalab/facet/FacetMod.java");
        assertTrue(mod.contains("org.soutalab.facet.forge.VanillaTextureMirrorSync.install();"),
                "FacetMod construction must install the sync; a registration that only "
                        + "exists as a class nobody calls is the unwired seat this fixes");

        final String at = readSource("forge122/src/main/resources/META-INF/facet_at.cfg");
        assertTrue(at.contains("public net.minecraft.client.renderer.GlStateManager$TextureState"),
                "the AT must widen GlStateManager$TextureState for the mirror write");
        assertTrue(at.contains("public net.minecraft.client.renderer.GlStateManager field_179174_p # textureState"),
                "the AT must widen GlStateManager.textureState (field_179174_p)");
        assertTrue(at.contains("public net.minecraft.client.renderer.GlStateManager$TextureState field_179059_b # textureName"),
                "the AT must widen TextureState.textureName (field_179059_b)");
    }

    @Test
    void theNoArgPushAttribPushesVanillasMask() throws Exception {
        final String stack = readSource(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMAttribStack.java");
        assertTrue(stack.contains("glPushAttrib(8256);"),
                "the no-arg glPushAttrib() must push 8256, the mask vanilla "
                        + "GlStateManager.pushAttrib() passes to GL11.glPushAttrib");
        assertTrue(!stack.contains("glPushAttrib(GL11.GL_ENABLE_BIT);"),
                "the enable-bit-only no-arg push is the inherited defect (census seat "
                        + "(d)): it drops the rest of vanilla's mask from the saved set");
    }

    private static String read(Path source) throws Exception {
        return Files.readString(source).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; the shapes are tried in turn. */
    private static String readSource(String repoRelative) throws Exception {
        final Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return read(direct);
        }
        final Path fromParent = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromParent)) {
            return read(fromParent);
        }
        final int slash = repoRelative.indexOf('/');
        if (slash > 0) {
            final Path stripped = Paths.get(repoRelative.substring(slash + 1));
            if (Files.exists(stripped)) {
                return read(stripped);
            }
        }
        throw new AssertionError("source not found from the test working directory: " + repoRelative);
    }
}
