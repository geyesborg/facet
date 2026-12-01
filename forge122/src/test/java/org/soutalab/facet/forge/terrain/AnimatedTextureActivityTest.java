package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The maintenance contract of {@link AnimatedTextureActivity}, the residency ledger
 * behind the visible-only animation gate. The defect this pins (XA-COMPARE-VERDICTS
 * section 2): the gate's per-sprite activity flags are consume-once and were fed only
 * as a side effect of building, so a terrain sprite - the nether portal is the exhibit -
 * animated during the initial load window and froze once building settled. The ledger
 * replaces that accident with residency: a texture is active exactly while a section
 * sampling it is registered, and registration does not decay - the per-tick re-marking
 * reads the same set on the hundredth tick as on the first.
 */
class AnimatedTextureActivityTest {

    private static final long SECTION_A = 101L;
    private static final long SECTION_B = 202L;
    private static final int PORTAL = 7;
    private static final int LAVA = 9;
    private static final int WATER = 11;

    private static List<Integer> activeSet(AnimatedTextureActivity activity) {
        List<Integer> out = new ArrayList<>();
        activity.forEachActive(out::add);
        return out;
    }

    @Test
    void registeredSpriteStaysActiveInSteadyState() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL, LAVA});
        // Steady state: no rebuilds, no removals - the set the per-tick marking reads
        // must be the same on every pass, indefinitely. (The pre-fix feed failed exactly
        // here: nothing re-marked the portal once its chunk stopped rebuilding.)
        for (int tick = 0; tick < 200; tick++) {
            assertTrue(activity.isActive(PORTAL), "portal dropped out at pass " + tick);
            assertEquals(List.of(PORTAL, LAVA), activeSet(activity));
        }
        assertEquals(2, activity.activeCount());
        assertEquals(1, activity.sectionCount());
    }

    @Test
    void sharedTextureSurvivesOneSectionLeaving() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL});
        activity.setSection(SECTION_B, new int[]{PORTAL, WATER});
        activity.removeSection(SECTION_A);
        assertTrue(activity.isActive(PORTAL), "still sampled by the surviving section");
        assertTrue(activity.isActive(WATER));
        assertEquals(2, activity.activeCount());
    }

    @Test
    void lastSectionLeavingRetiresTheTexture() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL});
        activity.removeSection(SECTION_A);
        assertFalse(activity.isActive(PORTAL));
        assertEquals(0, activity.activeCount());
        assertEquals(0, activity.sectionCount());
    }

    @Test
    void rebuildReplacesTheSectionsSet() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL, LAVA});
        activity.setSection(SECTION_A, new int[]{WATER});
        assertFalse(activity.isActive(PORTAL));
        assertFalse(activity.isActive(LAVA));
        assertTrue(activity.isActive(WATER));
        assertEquals(1, activity.activeCount());
        assertEquals(1, activity.sectionCount(), "a rebuild replaces, it does not add a section");
    }

    @Test
    void emptyRegistrationRetiresTheSection() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL});
        activity.setSection(SECTION_A, new int[0]);
        assertFalse(activity.isActive(PORTAL));
        assertEquals(0, activity.sectionCount());
    }

    @Test
    void clearDropsEverything() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL});
        activity.setSection(SECTION_B, new int[]{LAVA});
        activity.clear();
        assertEquals(0, activity.activeCount());
        assertEquals(0, activity.sectionCount());
        assertFalse(activity.isActive(PORTAL));
        assertFalse(activity.isActive(LAVA));
    }

    @Test
    void unknownSectionRemovalIsIgnored() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION_A, new int[]{PORTAL});
        activity.removeSection(SECTION_B);
        assertTrue(activity.isActive(PORTAL));
        assertEquals(1, activity.activeCount());
    }

    @Test
    void callerArrayMutationDoesNotLeakIntoTheLedger() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        int[] handed = {PORTAL};
        activity.setSection(SECTION_A, handed);
        handed[0] = LAVA;
        assertTrue(activity.isActive(PORTAL), "the ledger keeps its own copy");
        assertFalse(activity.isActive(LAVA));
    }

    @Test
    void countedSetSectionStoresOnlyTheLivePrefixOfTheScratch() {
        // earlyS7: the driver hands its reusable scratch with a count; only the
        // counted prefix is the section's set, and the ledger's single copy is
        // insulated from later scratch reuse.
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        int[] scratch = {PORTAL, LAVA, WATER};
        activity.setSection(SECTION_A, scratch, 2);
        assertTrue(activity.isActive(PORTAL));
        assertTrue(activity.isActive(LAVA));
        assertFalse(activity.isActive(WATER), "entries past the count are not the set");
        scratch[0] = WATER;
        assertTrue(activity.isActive(PORTAL), "the ledger keeps its own copy");
        assertFalse(activity.isActive(WATER));
        activity.setSection(SECTION_A, scratch, 0);
        assertEquals(0, activity.sectionCount(), "a zero count retires the entry");
        assertFalse(activity.isActive(PORTAL));
    }

    @Test
    void largeTextureIndicesAreTracked() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        int big = 5000;
        activity.setSection(SECTION_A, new int[]{big});
        assertTrue(activity.isActive(big));
        activity.removeSection(SECTION_A);
        assertFalse(activity.isActive(big));
        assertEquals(0, activity.activeCount());
    }
}
