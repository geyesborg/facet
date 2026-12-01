package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The entity-id bracket wiring of hunt L-E D-5, pinned at the source seams:
 * the Lane 2 capture reads the funnel's bracket stack, and the brackets are
 * opened by exactly two mixins - {@code RenderManager.renderEntity} for
 * entity draws (dual-named, so the hook binds in both the MCP and the SRG
 * environment) and the TESR dispatcher's existing {@code render} bracket for
 * block-entity draws. Both resolve through the terrain driver's pack
 * block-settings seat, the same seat the face table reads; both close at
 * RETURN. The behavioural half - that a captured draw's payload carries the
 * resolved id - is a fixture-leg matter; what the offline suite pins is
 * that the wiring sits at the seats the fix named.
 */
class EntityIdBracketWiringTest {

    private static final String RENDER_MANAGER_MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/RenderManagerEntityIdMixin.java";
    private static final String TESR_MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/features/render/tileentity/TileEntityRenderDispatcherMixin.java";
    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
    }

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

    @Test
    void theEntityBracketHooksRenderEntityInBothNameForms() throws Exception {
        String mixin = source(RENDER_MANAGER_MIXIN);
        assertTrue(mixin.contains("renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V"),
                "the entity bracket's MCP-form target is missing");
        assertTrue(mixin.contains("func_188391_a(Lnet/minecraft/entity/Entity;DDDFFZ)V"),
                "the entity bracket's SRG-form target is missing: a one-form hook is"
                        + " silently unbound in the other environment (hunt L-E D-5)");
        assertTrue(mixin.contains("EntityList.getKey(entity)"),
                "the bracket does not key the entity by its registry name");
        assertTrue(mixin.contains("settings.resolveEntityId("),
                "the bracket does not resolve through the pack's entity id map");
        assertTrue(mixin.contains("backend.pushCurrentEntityId(")
                        && mixin.contains("backend.popCurrentEntityId()"),
                "the bracket does not open and close on the backend");
        assertTrue(mixin.contains("at = @At(\"HEAD\"), require = 0")
                        && mixin.contains("at = @At(\"RETURN\"), require = 0"),
                "the bracket is not a HEAD/RETURN pair with require = 0");
    }

    @Test
    void theTesrBracketRidesTheDispatcherRenderBracket() throws Exception {
        String mixin = source(TESR_MIXIN);
        assertTrue(mixin.contains("backend.pushCurrentEntityId(facet$resolveBlockEntityId(tileEntity))"),
                "the TESR bracket does not push the resolved block id");
        assertTrue(mixin.contains("backend.popCurrentEntityId()"),
                "the TESR bracket does not pop at the render return");
        assertTrue(mixin.contains("settings.resolveBlockId(")
                        && mixin.contains("tileEntity.getBlockMetadata()"),
                "the TESR resolution is not block name + metadata through the settings seat");
    }

    @Test
    void theDriverPublishesTheSettingsSeat() throws Exception {
        String driver = source(DRIVER);
        assertTrue(driver.contains("packBlockSettings()"),
                "the terrain driver does not publish the pack block-settings read"
                        + " the brackets resolve against");
    }
}
