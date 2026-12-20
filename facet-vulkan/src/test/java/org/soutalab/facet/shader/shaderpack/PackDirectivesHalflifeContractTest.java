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
    void halfLifeSecondsConvertTheDecisecondDirectives() {
        // Defaults: 600/200/10/1 deciseconds are 60s/20s/1s/0.1s. The
        // seconds-based smoothers (feeder wetness/eye-brightness, the
        // centre-depth sampler whose own default is 0.1s) consume these
        // forms; the raw values would smooth ten times too slow.
        PackDirectives defaults = accept("");
        assertEquals(60.0f, defaults.wetnessHalfLifeSeconds(), 1e-4f);
        assertEquals(20.0f, defaults.drynessHalfLifeSeconds(), 1e-4f);
        assertEquals(1.0f, defaults.eyeBrightnessHalfLifeSeconds(), 1e-4f);
        assertEquals(0.1f, defaults.centerDepthHalfLifeSeconds(), 1e-4f);

        PackDirectives declared = accept("""
                const float wetnessHalfLife = 77.0;
                const float drynessHalfLife = 42.0;
                const float eyeBrightnessHalfLife = 3.5;
                const float centerDepthHalfLife = 2.5;
                """);
        assertEquals(7.7f, declared.wetnessHalfLifeSeconds(), 1e-4f);
        assertEquals(4.2f, declared.drynessHalfLifeSeconds(), 1e-4f);
        assertEquals(0.35f, declared.eyeBrightnessHalfLifeSeconds(), 1e-4f);
        assertEquals(0.25f, declared.centerDepthHalfLifeSeconds(), 1e-4f);
        // The raw directive values stay as declared.
        assertEquals(77.0f, declared.getWetnessHalfLife(), 0.0f);
        assertEquals(2.5f, declared.getCenterDepthHalfLife(), 0.0f);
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
