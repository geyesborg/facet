package org.soutalab.celtium.forge.terrain;

import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the same-block cull group classification
 * ({@link ForgeBlockFaceData#joinsSameBlockCullGroup}): vanilla
 * {@code BlockBreakable.shouldSideBeRendered} drops the face against the same
 * block whatever the state, so a breakable's states join one group - except the
 * glass family, where vanilla's special case is an identity test against
 * {@code Blocks.GLASS} / {@code Blocks.STAINED_GLASS} themselves and a different
 * state keeps the face. Non-breakables never join, and liquids thin by material,
 * not by block. The classification is only meaningful against the genuine
 * vanilla block classes, so the tests run against the real registry.
 */
class SameBlockCullGroupContractTest {

    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    @Test
    void nonGlassBreakablesJoinAGroup() {
        // Ice is the canonical non-glass breakable: two ice variants (still/frosted
        // states of modded kin aside, vanilla ice itself) share internal faces in
        // vanilla even across states, because BlockBreakable compares blocks.
        assertTrue(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.ICE), "ice");
        assertTrue(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.SLIME_BLOCK), "slime");
    }

    @Test
    void glassFamilyDoesNotJoin() {
        // The exception is an identity test in vanilla, not a class test: exactly
        // these two blocks keep their faces across states.
        assertFalse(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.GLASS), "glass");
        assertFalse(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.STAINED_GLASS),
                "stained glass");
    }

    @Test
    void nonBreakablesDoNotJoin() {
        assertFalse(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.STONE), "stone");
        assertFalse(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.WATER),
                "water thins by material group, never by block");
        assertFalse(ForgeBlockFaceData.joinsSameBlockCullGroup(Blocks.LAVA), "lava");
    }
}
