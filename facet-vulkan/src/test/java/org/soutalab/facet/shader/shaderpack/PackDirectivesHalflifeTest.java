package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PackDirectivesHalflifeTest {

    private static PackDirectives directivesWith(DispatchingDirectiveHolder holder) {
        PackDirectives directives = new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, ShaderProperties.empty());
        directives.acceptDirectivesFrom(holder);
        return directives;
    }

    @Test
    void drynessHalflifeLandsOnTheDrynessField() {
        // INT-16: the drynessHalflife directive assigned into wetnessHalfLife,
        // so a pack's dryness rate silently overwrote its wetness rate and
        // the dryness field kept its default (200) forever.
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        PackDirectives directives = directivesWith(holder);

        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.FLOAT, "drynessHalflife", "300.0"));

        assertEquals(300.0f, directives.getDrynessHalfLife());
        assertEquals(600.0f, directives.getWetnessHalfLife());
    }

    @Test
    void wetnessHalflifeStillLandsOnTheWetnessField() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        PackDirectives directives = directivesWith(holder);

        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.FLOAT, "wetnessHalflife", "700.0"));

        assertEquals(700.0f, directives.getWetnessHalfLife());
        assertEquals(200.0f, directives.getDrynessHalfLife());
    }
}
