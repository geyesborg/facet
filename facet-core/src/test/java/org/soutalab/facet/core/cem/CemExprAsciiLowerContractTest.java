package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Builtin recognition lower-cases identifiers with an ASCII-only scan
 * instead of the locale lower-case. The tokenizer only produces ASCII
 * identifiers, so every spelling must classify exactly as the old
 * locale-lowered switch did: all builtins, render params and functions
 * in any case, unknown names still refused, and the model-variable
 * resolver still receiving the original spelling.
 */
class CemExprAsciiLowerContractTest {

    private static final String[] FLOAT_IDENTS = {
        "pi", "time",
        "limb_swing", "limb_speed", "age", "head_yaw", "head_pitch", "scale",
        "health", "hurt_time", "idle_time", "max_health", "move_forward",
        "move_strafing", "partial_ticks", "pos_x", "pos_y", "pos_z",
        "revenge_time", "swing_progress"
    };

    private static final String[] BOOL_IDENTS = {
        "true", "false",
        "is_alive", "is_burning", "is_child", "is_glowing", "is_hurt",
        "is_in_lava", "is_in_water", "is_invisible", "is_on_ground",
        "is_ridden", "is_riding", "is_sneaking", "is_sprinting", "is_wet"
    };

    private static final String[] FLOAT_CALLS = {
        "random()", "random(1)", "sin(0)", "cos(0)", "asin(0)", "acos(0)",
        "tan(0)", "atan(0)", "atan2(0, 1)", "torad(0)", "todeg(0)",
        "min(0, 1)", "max(0, 1)", "clamp(0, 1, 2)", "abs(0)", "floor(0)",
        "ceil(0)", "exp(0)", "frac(0)", "log(1)", "pow(0, 1)", "round(0)",
        "signum(0)", "sqrt(0)", "fmod(0, 1)", "lerp(0, 1, 2)",
        "if(true, 1, 0)", "smooth(1, 0)"
    };

    private static final String[] BOOL_CALLS = {
        "between(0, 1, 2)", "equals(0, 1, 2)", "in(0, 1)"
    };

    /** Every case variant the old locale lower-case would fold to {@code lower}. */
    private static List<String> caseVariants(String lower) {
        List<String> out = new ArrayList<>();
        out.add(lower);
        out.add(lower.toUpperCase(Locale.ROOT));
        StringBuilder alternating = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            alternating.append(i % 2 == 0 ? Character.toUpperCase(c) : c);
        }
        out.add(alternating.toString());
        // First letter only, and last letter only.
        out.add(Character.toUpperCase(lower.charAt(0)) + lower.substring(1));
        out.add(lower.substring(0, lower.length() - 1)
                + Character.toUpperCase(lower.charAt(lower.length() - 1)));
        return out;
    }

    @Test
    void floatIdentsClassifyInEveryCase() {
        for (String ident : FLOAT_IDENTS) {
            for (String spelling : caseVariants(ident)) {
                assertEquals(CemExpr.Type.FLOAT,
                        CemExprParser.parseFloat(spelling, null).type(), spelling);
            }
        }
    }

    @Test
    void boolIdentsClassifyInEveryCase() {
        for (String ident : BOOL_IDENTS) {
            for (String spelling : caseVariants(ident)) {
                assertEquals(CemExpr.Type.BOOL,
                        CemExprParser.parseBool(spelling, null).type(), spelling);
            }
        }
    }

    @Test
    void functionNamesClassifyInEveryCase() {
        for (String call : FLOAT_CALLS) {
            int paren = call.indexOf('(');
            for (String name : caseVariants(call.substring(0, paren))) {
                String spelling = name + call.substring(paren);
                assertEquals(CemExpr.Type.FLOAT,
                        CemExprParser.parseFloat(spelling, null).type(), spelling);
            }
        }
        for (String call : BOOL_CALLS) {
            int paren = call.indexOf('(');
            for (String name : caseVariants(call.substring(0, paren))) {
                String spelling = name + call.substring(paren);
                assertEquals(CemExpr.Type.BOOL,
                        CemExprParser.parseBool(spelling, null).type(), spelling);
            }
        }
    }

    @Test
    void unknownNamesStillRefusedInEveryCase() {
        for (String unknown : new String[] {"sine", "truthy", "day_time", "limb", "is"}) {
            for (String spelling : caseVariants(unknown)) {
                assertThrows(CemParseException.class,
                        () -> CemExprParser.parseFloat(spelling, null), spelling);
                assertThrows(CemParseException.class,
                        () -> CemExprParser.parseFloat(spelling + "(1)", null), spelling);
            }
        }
    }

    @Test
    void resolverStillReceivesOriginalSpelling() {
        AtomicReference<String> seen = new AtomicReference<>();
        CemExpr expr = CemExprParser.parseFloat("Head:Hat.RY", name -> {
            seen.set(name);
            return new CemExpr.ModelVar(0, CemVariableType.RY);
        });
        assertEquals("Head:Hat.RY", seen.get());
        assertTrue(expr instanceof CemExpr.ModelVar);
    }
}
