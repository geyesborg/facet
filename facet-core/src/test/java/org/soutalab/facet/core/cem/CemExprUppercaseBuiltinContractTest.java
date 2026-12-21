package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Expression builtin names are recognised in any case, like the
 * animation variable seat ({@code this.TX}) and the axis-letter
 * fields: {@code SIN(1)}, {@code TRUE}, {@code PI} or
 * {@code LIMB_SWING} mean the builtin, not an unknown
 * variable/function that rejects the whole model. Model-variable
 * references keep their exact spelling for the resolver, so part
 * ids are unchanged.
 */
class CemExprUppercaseBuiltinContractTest {

    private static final float EPS = 1e-5f;

    @Test
    void uppercaseFunctionsAndConstantsApply() {
        CemRenderContext ctx = CemRenderContext.builder().build();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        // CEM trig is degree-based, so SIN(90) is 1.
        assertEquals(1.0f,
                CemExprParser.parseFloat("SIN(90)", null).evalFloat(state, ctx), EPS);
        assertEquals((float) Math.PI,
                CemExprParser.parseFloat("PI", null).evalFloat(state, ctx), EPS);
        assertEquals(1.0f,
                CemExprParser.parseFloat("IF(TRUE, 1, 0)", null).evalFloat(state, ctx), EPS);
        assertEquals(0.0f,
                CemExprParser.parseFloat("If(False, 1, 0)", null).evalFloat(state, ctx), EPS);
    }

    @Test
    void uppercaseRenderParamsApply() {
        CemRenderContext ctx = CemRenderContext.builder()
                .limbSwing(3.0f)
                .isChild(true)
                .build();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        assertEquals(3.0f,
                CemExprParser.parseFloat("LIMB_SWING", null).evalFloat(state, ctx), EPS);
        assertTrue(CemExprParser.parseBool("IS_CHILD", null).evalBool(state, ctx));
        assertFalse(CemExprParser.parseBool("Is_Alive && FALSE", null).evalBool(state, ctx));
    }

    @Test
    void lowercaseSpellingsAreUnchanged() {
        CemRenderContext ctx = CemRenderContext.builder().limbSwing(3.0f).build();
        CemState state = new CemState(0, new float[0], new CemSmoother());

        assertEquals(3.0f,
                CemExprParser.parseFloat("limb_swing + sin(0)", null).evalFloat(state, ctx), EPS);
        assertTrue(CemExprParser.parseBool("true", null).evalBool(state, ctx));
    }

    @Test
    void unknownNamesStillThrow() {
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("SINE(1)", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("TRUTHY", null));
        assertThrows(CemParseException.class, () -> CemExprParser.parseFloat("DAY_TIME", null));
    }
}
