package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * Builtin identifier and function names are recognised by a
 * length-then-first-letter dispatch with an exact-or-ASCII-folded
 * compare, instead of an ASCII lower-case copy/scan feeding up to
 * three string switches. Every builtin must still classify in any
 * case, model variables must still reach the resolver with their
 * original spelling, unknown names must still be refused with the
 * spelling the pack wrote, and a non-ASCII lookalike must still be
 * refused rather than folded onto a builtin.
 */
class CemExprBuiltinDispatchContractTest {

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

    private static String[] spellings(String lower) {
        StringBuilder alternating = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            alternating.append(i % 2 == 0 ? Character.toUpperCase(c) : c);
        }
        return new String[] {
            lower,
            lower.toUpperCase(Locale.ROOT),
            alternating.toString(),
            Character.toUpperCase(lower.charAt(0)) + lower.substring(1),
            lower.substring(0, lower.length() - 1)
                    + Character.toUpperCase(lower.charAt(lower.length() - 1))
        };
    }

    @Test
    void everyBuiltinIdentClassifiesInAnyCase() {
        for (String ident : FLOAT_IDENTS) {
            for (String spelling : spellings(ident)) {
                assertEquals(CemExpr.Type.FLOAT,
                        CemExprParser.parseFloat(spelling, null).type(), spelling);
            }
        }
        for (String ident : BOOL_IDENTS) {
            for (String spelling : spellings(ident)) {
                assertEquals(CemExpr.Type.BOOL,
                        CemExprParser.parseBool(spelling, null).type(), spelling);
            }
        }
    }

    @Test
    void everyBuiltinFunctionClassifiesInAnyCase() {
        for (String call : FLOAT_CALLS) {
            int paren = call.indexOf('(');
            for (String name : spellings(call.substring(0, paren))) {
                String spelling = name + call.substring(paren);
                assertEquals(CemExpr.Type.FLOAT,
                        CemExprParser.parseFloat(spelling, null).type(), spelling);
            }
        }
        for (String call : BOOL_CALLS) {
            int paren = call.indexOf('(');
            for (String name : spellings(call.substring(0, paren))) {
                String spelling = name + call.substring(paren);
                assertEquals(CemExpr.Type.BOOL,
                        CemExprParser.parseBool(spelling, null).type(), spelling);
            }
        }
    }

    @Test
    void dispatchedBuiltinsKeepTheirValues() {
        CemRenderContext ctx = CemRenderContext.builder()
                .limbSwing(3.0f)
                .partialTicks(0.5f)
                .isSneaking(true)
                .build();
        CemState state = new CemState(0, new float[0], new CemSmoother());
        assertEquals(3.0f,
                CemExprParser.parseFloat("LIMB_SWING", null).evalFloat(state, ctx), 1e-5f);
        assertEquals(0.5f,
                CemExprParser.parseFloat("Partial_Ticks", null).evalFloat(state, ctx), 1e-5f);
        assertTrue(CemExprParser.parseBool("IS_SNEAKING", null).evalBool(state, ctx));
        assertEquals((float) Math.PI,
                CemExprParser.parseFloat("PI", null).evalFloat(state, ctx), 1e-5f);
        assertEquals(1.0f,
                CemExprParser.parseFloat("CLAMP(2, 0, 1)", null).evalFloat(state, ctx), 1e-5f);
    }

    @Test
    void modelVariablesStillReachTheResolverUnfolded() {
        AtomicReference<String> seen = new AtomicReference<>();
        CemExpr expr = CemExprParser.parseFloat("Head:Hat.RY", name -> {
            seen.set(name);
            return new CemExpr.ModelVar(0, CemVariableType.RY);
        });
        assertEquals("Head:Hat.RY", seen.get());
        assertTrue(expr instanceof CemExpr.ModelVar);
    }

    @Test
    void unknownAndLookalikeNamesStillRefuse() {
        for (String unknown : new String[] {
                "sine", "truthy", "day_time", "limb", "is", "partial_tick",
                "is_sneakingg", "clampx"}) {
            for (String spelling : spellings(unknown)) {
                assertThrows(CemParseException.class,
                        () -> CemExprParser.parseFloat(spelling, null), spelling);
                assertThrows(CemParseException.class,
                        () -> CemExprParser.parseFloat(spelling + "(1)", null), spelling);
            }
        }
        // A Kelvin sign is not an ASCII k: the folded compare folds
        // ASCII only, so these are refused, never read as the builtin.
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("partial_tic\u212As", null));
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseBool("is_snea\u212Aing", null));
    }

    @Test
    void dispatchReplacesTheLowerCaseCopy() throws IOException {
        // Structural pin, labelled as such: which lookup shape runs
        // is only observable through timing and this scan.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/cem/CemExprParser.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("private CemExpr builtinIdentifier(String name)"),
                "identifiers must dispatch by length and first letter");
        assertTrue(source.contains("private static BuiltinFunction builtinFunction(String name)"),
                "functions must dispatch by length and first letter");
        assertTrue(!source.contains("asciiLower"),
                "the lower-case copy/scan must not come back beside the dispatch");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
