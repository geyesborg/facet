package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemModelParser;
import org.soutalab.facet.core.cem.CemProgram;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Contract for the {@code bindEntityTexture} sheet memo in {@link CemRenderRuntime}: the root
 * sheet resolution, the {@code assets/<domain>/<path>} substring cuts and the
 * {@link ResourceLocation} construction happen once per loaded program instead of on every
 * entity bind. The namespace/path semantics stay those of
 * {@code CemProgram.resolveTexturePath}, and {@code reload}/{@link CemRenderRuntime#invalidateAll()}
 * drop the memo so a replaced program is never served from the previous pack.
 */
class CemRenderRuntimeEntityTextureCacheContractTest {

    private static final String CEM_DIR = "assets/minecraft/optifine/cem/";
    private static final String MODELS = "\"models\": [ { \"part\": \"head\", \"id\": \"h\" } ]";

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void resetRuntime() {
        FacetCem.clear();
    }

    private static CemProgram program(String texture) {
        String jsonTexture = texture.replace("\\", "\\\\");
        return CemModelParser.parse("test",
                "{ \"texture\": \"" + jsonTexture + "\", " + MODELS + " }");
    }

    @Test
    void sameProgramReturnsTheSameLocationInstance() {
        CemProgram program = program("minecraft:textures/entity/zombie/zombie.png");

        ResourceLocation first = CemRenderRuntime.sheetLocation(program);
        ResourceLocation second = CemRenderRuntime.sheetLocation(program);

        assertSame(first, second, "repeated binds for one program must reuse the location");
        assertEquals(new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png"), first);
        assertSame(program.resolvedTexturePath(), program.resolvedTexturePath(),
                "the resolved sheet string is computed once when the program is built");
    }

    @Test
    void namespaceAndPathSemanticsMatchResolveTexturePath() {
        String[][] accepted = {
            {"zombie", "minecraft", "optifine/cem/zombie.png"},
            {"zombie.PNG", "minecraft", "optifine/cem/zombie.PNG"},
            {"./skins/zombie", "minecraft", "optifine/cem/skins/zombie.png"},
            {"~/skins/zombie", "minecraft", "optifine/skins/zombie.png"},
            {"textures/entity/zombie/zombie.png", "minecraft",
                "textures/entity/zombie/zombie.png"},
            {"mymod:textures/zombie", "mymod", "textures/zombie.png"},
            {"MyMod:textures/entity/Sheep.PNG", "MyMod", "textures/entity/Sheep.PNG"},
            {"mymod:textures/entity/Sheep.PNG", "mymod", "textures/entity/Sheep.PNG"},
            {"mymod:textures\\entity\\Sheep.PNG", "mymod", "textures/entity/Sheep.PNG"},
        };
        for (String[] row : accepted) {
            CemProgram program = program(row[0]);
            ResourceLocation location = CemRenderRuntime.sheetLocation(program);
            assertEquals(new ResourceLocation(row[1], row[2]), location, row[0]);
            assertSame(location, CemRenderRuntime.sheetLocation(program), row[0]);
        }
    }

    @Test
    void unusableOrTraversalSheetsHaveNoLocation() {
        assertNull(CemRenderRuntime.sheetLocation(null));
        assertNull(CemRenderRuntime.sheetLocation(CemModelParser.parse("test",
                "{ " + MODELS + " }")),
                "a program with no root texture binds the base sheet");
        assertNull(CemRenderRuntime.sheetLocation(program("../escape")),
                "traversal resolves to no sheet, so no location is bound");
        assertNull(CemRenderRuntime.sheetLocation(program("   ")),
                "a blank texture resolves to no sheet, so no location is bound");
    }

    @Test
    void invalidateAllDropsTheSheetMemo() {
        CemProgram program = program("mymod:textures/zombie");
        ResourceLocation first = CemRenderRuntime.sheetLocation(program);
        assertSame(first, CemRenderRuntime.sheetLocation(program));

        CemRenderRuntime.invalidateAll();

        ResourceLocation after = CemRenderRuntime.sheetLocation(program);
        assertNotSame(first, after, "invalidateAll must clear the sheet memo");
        assertEquals(first, after);
    }

    @Test
    void entityTextureReusesTheCachedLocationAndReloadDropsIt() {
        byte[] jem = ("{ \"texture\": \"mymod:textures/entity/zombie_custom\", " + MODELS + " }")
                .getBytes(StandardCharsets.UTF_8);
        PackResourceSource pack = PackResourceSource.ofMap(Map.of(CEM_DIR + "zombie.jem", jem));
        FacetCem.reload(pack);

        EntityZombie zombie = new EntityZombie(null);
        zombie.setEntityId(1);
        ResourceLocation base =
                new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png");
        ResourceLocation expected =
                new ResourceLocation("mymod", "textures/entity/zombie_custom.png");

        ResourceLocation first = CemRenderRuntime.entityTexture(zombie, base);
        assertEquals(expected, first, "the program's root sheet replaces the vanilla sheet");
        assertNotSame(base, first);
        assertSame(first, CemRenderRuntime.entityTexture(zombie, base),
                "a second bind for the same program must reuse the same ResourceLocation");

        EntityZombie other = new EntityZombie(null);
        other.setEntityId(2);
        assertSame(first, CemRenderRuntime.entityTexture(other, base),
                "the memo is per loaded program, not per entity");

        FacetCem.reload(pack);
        ResourceLocation reloaded = CemRenderRuntime.entityTexture(zombie, base);
        assertEquals(expected, reloaded);
        assertNotSame(first, reloaded, "a reload must drop the previous program's location");
    }

    @Test
    void entityTextureFallsBackToBaseWithoutAUsableRootSheet() {
        byte[] jem = ("{ " + MODELS + " }").getBytes(StandardCharsets.UTF_8);
        FacetCem.reload(PackResourceSource.ofMap(Map.of(CEM_DIR + "zombie.jem", jem)));
        EntityZombie zombie = new EntityZombie(null);
        zombie.setEntityId(3);
        ResourceLocation base =
                new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png");

        assertSame(base, CemRenderRuntime.entityTexture(zombie, base),
                "a program without a usable root sheet leaves the base sheet untouched");
    }
}
