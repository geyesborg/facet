package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * BH25-1 (Complementary audit INT-16): the {@code drynessHalflife} const
 * directive's lambda in {@link PackDirectives#acceptDirectivesFrom} assigned
 * to {@code this.wetnessHalfLife}, so the dryness field (default 200.0f) had
 * no writer anywhere, and a pack declaring both halflives ended with its
 * wetness value silently overwritten by the dryness value. The smoothing
 * consumer (smoothing-mips) reads these fields, so each directive must land
 * on its own field. The tests drive the production path: const text parsed
 * by {@link ConstDirectiveParser}, dispatched through
 * {@link DispatchingDirectiveHolder} into a fresh {@link PackDirectives}.
 */
class PackDirectivesHalflifeContractTest {

    private static final float WETNESS_DEFAULT = 600.0f;
    private static final float DRYNESS_DEFAULT = 200.0f;

    private static PackDirectives accept(String constSource) {
        PackDirectives directives = new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, ShaderProperties.empty());
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        directives.acceptDirectivesFrom(holder);

        for (ConstDirectiveParser.ConstDirective directive : ConstDirectiveParser.findDirectives(constSource)) {
            holder.processDirective(directive);
        }

        return directives;
    }

    @Test
    void drynessHalflifeSetsDrynessAndLeavesWetnessAtDefault() {
        PackDirectives directives = accept("const float drynessHalflife = 42.0;");

        assertEquals(42.0f, directives.getDrynessHalfLife(), 0.0f);
        assertEquals(WETNESS_DEFAULT, directives.getWetnessHalfLife(), 0.0f);
    }

    @Test
    void wetnessHalflifeSetsWetnessAndLeavesDrynessAtDefault() {
        PackDirectives directives = accept("const float wetnessHalflife = 77.0;");

        assertEquals(77.0f, directives.getWetnessHalfLife(), 0.0f);
        assertEquals(DRYNESS_DEFAULT, directives.getDrynessHalfLife(), 0.0f);
    }

    @Test
    void modernHalfLifeSpellingsSetTheirOwnFields() {
        PackDirectives directives = accept("""
                const float wetnessHalfLife = 77.0;
                const float drynessHalfLife = 42.0;
                const float eyeBrightnessHalfLife = 3.5;
                const float centerDepthHalfLife = 2.5;
                """);

        assertEquals(77.0f, directives.getWetnessHalfLife(), 0.0f);
        assertEquals(42.0f, directives.getDrynessHalfLife(), 0.0f);
        assertEquals(3.5f, directives.getEyeBrightnessHalfLife(), 0.0f);
        assertEquals(2.5f, directives.getCenterDepthHalfLife(), 0.0f);
    }

    @Test
    void bothSpellingsDeclaredLastDeclarationWins() {
        PackDirectives directives = accept("""
                const float wetnessHalflife = 77.0;
                const float wetnessHalfLife = 55.0;
                const float drynessHalfLife = 42.0;
                const float drynessHalflife = 33.0;
                """);

        assertEquals(55.0f, directives.getWetnessHalfLife(), 0.0f,
                "the modern spelling declared last wins over the legacy one");
        assertEquals(33.0f, directives.getDrynessHalfLife(), 0.0f,
                "the legacy spelling declared last wins over the modern one");
    }

    @Test
    void bothHalflivesDeclaredKeepTheirOwnValues() {
        PackDirectives directives = accept("""
                const float wetnessHalflife = 77.0;
                const float drynessHalflife = 42.0;
                """);

        assertEquals(77.0f, directives.getWetnessHalfLife(), 0.0f);
        assertEquals(42.0f, directives.getDrynessHalfLife(), 0.0f);
    }
}
