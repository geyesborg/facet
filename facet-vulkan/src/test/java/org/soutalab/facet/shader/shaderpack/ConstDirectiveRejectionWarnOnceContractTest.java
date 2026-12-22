package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Every program source is fed through one {@link DispatchingDirectiveHolder},
 * so a malformed or wrong-typed const declaration repeated across programs
 * logged an error per source. The rejection is bounded to once per key,
 * mirroring the comment-directive warn-once beside it; distinct keys still
 * each get their one error.
 */
class ConstDirectiveRejectionWarnOnceContractTest {

    @Test
    void constRejectionWarnsOncePerKey() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();

        assertTrue(holder.constRejectionWarnOnce("colortex0Clear"));
        assertFalse(holder.constRejectionWarnOnce("colortex0Clear"));
        assertTrue(holder.constRejectionWarnOnce("colortex1Clear"));
        assertFalse(holder.constRejectionWarnOnce("colortex1Clear"));
    }

    @Test
    void malformedConstValuesStillDropAndValidOnesLand() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        boolean[] landed = {false};
        holder.acceptConstBooleanDirective("colortex0Clear", value -> landed[0] = value);

        for (String source : new String[] {
                "const bool colortex0Clear = maybe;",
                "const bool colortex0Clear = maybe;",
                "const int colortex0Clear = 1;"}) {
            ConstDirectiveParser.findDirectives(source).forEach(holder::processDirective);
        }
        assertFalse(landed[0]);

        ConstDirectiveParser.findDirectives("const bool colortex0Clear = true;")
                .forEach(holder::processDirective);
        assertTrue(landed[0]);
    }
}
