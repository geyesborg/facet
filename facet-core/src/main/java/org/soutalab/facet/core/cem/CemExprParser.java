package org.soutalab.facet.core.cem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Recursive-descent / precedence-climbing parser for G5 CEM expressions.
 * Enforces G5 precedence, left-associativity, load-time type checking, bounded AST nodes/depth,
 * literal integer {@code smooth} IDs, and bounded distinct {@code smooth} ID count.
 */
public final class CemExprParser {

    /** Resolves a model variable reference (e.g. {@code this.tx}, {@code head:hat.ry}) at load time. */
    @FunctionalInterface
    public interface VariableResolver {
        CemExpr.ModelVar resolve(String name);
    }

    private final List<CemExprTokenizer.Token> tokens;
    private final VariableResolver variableResolver;
    private final Set<Integer> smoothIds;
    private int pos;
    private int nodeCount;

    private CemExprParser(
            List<CemExprTokenizer.Token> tokens,
            VariableResolver variableResolver,
            Set<Integer> smoothIds) {
        this.tokens = tokens;
        this.variableResolver = variableResolver;
        this.smoothIds = smoothIds;
    }

    /** Parses an expression whose root MUST have type {@link CemExpr.Type#FLOAT}. */
    public static CemExpr parseFloat(String source, VariableResolver resolver) {
        return parseFloat(source, resolver, new HashSet<>());
    }

    /** Parses a float expression while sharing {@code smoothIds} across a whole {@code .jem}. */
    public static CemExpr parseFloat(String source, VariableResolver resolver, Set<Integer> smoothIds) {
        CemExpr expr = parseAny(source, resolver, smoothIds);
        if (expr.type() != CemExpr.Type.FLOAT) {
            throw new CemParseException("CEM expression must evaluate to FLOAT, got " + expr.type()
                    + ": " + source);
        }
        return expr;
    }

    /** Parses an expression whose root MUST have type {@link CemExpr.Type#BOOL}. */
    public static CemExpr parseBool(String source, VariableResolver resolver) {
        CemExpr expr = parseAny(source, resolver, new HashSet<>());
        if (expr.type() != CemExpr.Type.BOOL) {
            throw new CemParseException("Expected BOOL expression, got " + expr.type() + ": " + source);
        }
        return expr;
    }

    private static CemExpr parseAny(String source, VariableResolver resolver, Set<Integer> smoothIds) {
        List<CemExprTokenizer.Token> tokens = CemExprTokenizer.tokenize(source);
        CemExprParser parser = new CemExprParser(tokens, resolver, smoothIds);
        CemExpr expr = parser.parseBinary(1, 0);
        if (parser.peek().kind() != CemExprTokenizer.Kind.EOF) {
            throw new CemParseException("Unexpected token '" + parser.peek().text()
                    + "' at position " + parser.peek().position());
        }
        return expr;
    }

    private CemExprTokenizer.Token peek() {
        return tokens.get(pos);
    }

    private CemExprTokenizer.Token advance() {
        return tokens.get(pos++);
    }

    private <T extends CemExpr> T countNode(T node) {
        nodeCount++;
        if (nodeCount > CemLimits.MAX_EXPR_NODES) {
            throw new CemParseException("Expression exceeds max AST node count " + CemLimits.MAX_EXPR_NODES);
        }
        return node;
    }

    private void checkDepth(int depth) {
        if (depth > CemLimits.MAX_EXPR_DEPTH) {
            throw new CemParseException("Expression exceeds max nesting depth " + CemLimits.MAX_EXPR_DEPTH);
        }
    }

    private CemExpr parseBinary(int minPrec, int depth) {
        checkDepth(depth);
        CemExpr left = parseUnary(depth + 1);
        while (true) {
            CemExprTokenizer.Token tok = peek();
            if (tok.kind() != CemExprTokenizer.Kind.OPERATOR) {
                break;
            }
            int prec = binaryPrecedence(tok.text());
            if (prec < minPrec) {
                break;
            }
            advance();
            // prec + 1 gives left-associativity for equal-precedence operators.
            // A flat operator chain is not nesting, so the right operand keeps
            // this depth; parentheses, calls and unary operators still charge
            // depth, and the node budget bounds total parser recursion.
            CemExpr right = parseBinary(prec + 1, depth);
            left = makeBinary(tok.text(), left, right);
        }
        return left;
    }

    private CemExpr parseUnary(int depth) {
        checkDepth(depth);
        CemExprTokenizer.Token tok = peek();
        if (tok.kind() == CemExprTokenizer.Kind.OPERATOR) {
            switch (tok.text()) {
                case "+" -> {
                    advance();
                    CemExpr operand = parseUnary(depth + 1);
                    requireFloat(operand, "unary '+'");
                    return operand;
                }
                case "-" -> {
                    advance();
                    CemExpr operand = parseUnary(depth + 1);
                    requireFloat(operand, "unary '-'");
                    return countNode(new CemExpr.Neg(operand));
                }
                case "!" -> {
                    advance();
                    CemExpr operand = parseUnary(depth + 1);
                    requireBool(operand, "unary '!'");
                    return countNode(new CemExpr.Not(operand));
                }
                default -> throw new CemParseException(
                        "Unexpected unary operator '" + tok.text() + "' at position " + tok.position());
            }
        }
        return parsePrimary(depth + 1);
    }

    private CemExpr parsePrimary(int depth) {
        checkDepth(depth);
        CemExprTokenizer.Token tok = peek();
        return switch (tok.kind()) {
            case NUMBER -> {
                advance();
                // A plain integer of at most nine digits arrives with
                // its value already accumulated by the tokenizer scan;
                // it is always finite, so neither refusal below can
                // apply to it. Every other literal keeps the
                // parseFloat path and both refusals.
                float val = tok.numberValue();
                if (Float.isNaN(val)) {
                    try {
                        val = Float.parseFloat(tok.text());
                    } catch (NumberFormatException e) {
                        throw new CemParseException("Invalid float literal '" + tok.text() + "'", e);
                    }
                    if (!Float.isFinite(val)) {
                        throw new CemParseException("Non-finite float literal '" + tok.text() + "'");
                    }
                }
                yield countNode(new CemExpr.FloatConst(val));
            }
            case LPAREN -> {
                advance();
                CemExpr inner = parseBinary(1, depth + 1);
                if (peek().kind() != CemExprTokenizer.Kind.RPAREN) {
                    throw new CemParseException("Missing closing ')' at position " + peek().position());
                }
                advance();
                yield inner;
            }
            case IDENT -> {
                advance();
                if (peek().kind() == CemExprTokenizer.Kind.LPAREN) {
                    yield parseCall(tok.text(), depth + 1);
                }
                yield resolveIdentifier(tok.text(), tok.position());
            }
            default -> throw new CemParseException(
                    "Unexpected token '" + tok.text() + "' at position " + tok.position());
        };
    }

    private CemExpr parseCall(String name, int depth) {
        advance(); // '('
        List<CemExpr> args = new ArrayList<>();
        if (peek().kind() != CemExprTokenizer.Kind.RPAREN) {
            while (true) {
                args.add(parseBinary(1, depth + 1));
                if (peek().kind() == CemExprTokenizer.Kind.COMMA) {
                    advance();
                } else {
                    break;
                }
            }
        }
        if (peek().kind() != CemExprTokenizer.Kind.RPAREN) {
            throw new CemParseException("Expected ')' after arguments to '" + name
                    + "' at position " + peek().position());
        }
        advance();
        return buildFunction(name, args);
    }

    private CemExpr resolveIdentifier(String name, int position) {
        // Builtin names are recognised in any case, like the animation
        // variable seat (this.TX) and the axis-letter fields: SIN(1),
        // TRUE, PI or LIMB_SWING mean the builtin, not an unknown
        // variable that rejects the whole model. The model-variable
        // resolver below still receives the original spelling, so part
        // ids keep their exact case.
        CemExpr builtin = builtinIdentifier(name);
        if (builtin != null) {
            return builtin;
        }
        if (variableResolver != null) {
            CemExpr.ModelVar mv = variableResolver.resolve(name);
            if (mv != null) {
                return countNode(mv);
            }
        }
        throw new CemParseException("Unknown variable '" + name + "' at position " + position);
    }

    private CemExpr buildFunction(String name, List<CemExpr> args) {
        // Function names in any case, as in resolveIdentifier above;
        // error messages keep the spelling the pack wrote.
        BuiltinFunction fn = builtinFunction(name);
        if (fn == null) {
            throw new CemParseException("Unknown G5 function '" + name + "'");
        }
        return switch (fn) {
            case RANDOM -> {
                requireArity(name, args, 0, 1);
                if (args.isEmpty()) {
                    yield countNode(CemExpr.Random.INSTANCE);
                }
                requireFloat(args.get(0), name);
                yield countNode(new CemExpr.SeededRandom(args.get(0)));
            }
            case SIN -> mathCall(CemExpr.MathFn.SIN, name, args, 1, 1);
            case COS -> mathCall(CemExpr.MathFn.COS, name, args, 1, 1);
            case ASIN -> mathCall(CemExpr.MathFn.ASIN, name, args, 1, 1);
            case ACOS -> mathCall(CemExpr.MathFn.ACOS, name, args, 1, 1);
            case TAN -> mathCall(CemExpr.MathFn.TAN, name, args, 1, 1);
            case ATAN -> mathCall(CemExpr.MathFn.ATAN, name, args, 1, 1);
            case ATAN2 -> mathCall(CemExpr.MathFn.ATAN2, name, args, 2, 2);
            case TORAD -> mathCall(CemExpr.MathFn.TORAD, name, args, 1, 1);
            case TODEG -> mathCall(CemExpr.MathFn.TODEG, name, args, 1, 1);
            case MIN -> mathCall(CemExpr.MathFn.MIN, name, args, 2, Integer.MAX_VALUE);
            case MAX -> mathCall(CemExpr.MathFn.MAX, name, args, 2, Integer.MAX_VALUE);
            case CLAMP -> mathCall(CemExpr.MathFn.CLAMP, name, args, 3, 3);
            case ABS -> mathCall(CemExpr.MathFn.ABS, name, args, 1, 1);
            case FLOOR -> mathCall(CemExpr.MathFn.FLOOR, name, args, 1, 1);
            case CEIL -> mathCall(CemExpr.MathFn.CEIL, name, args, 1, 1);
            case EXP -> mathCall(CemExpr.MathFn.EXP, name, args, 1, 1);
            case FRAC -> mathCall(CemExpr.MathFn.FRAC, name, args, 1, 1);
            case LOG -> mathCall(CemExpr.MathFn.LOG, name, args, 1, 1);
            case POW -> mathCall(CemExpr.MathFn.POW, name, args, 2, 2);
            case ROUND -> mathCall(CemExpr.MathFn.ROUND, name, args, 1, 1);
            case SIGNUM -> mathCall(CemExpr.MathFn.SIGNUM, name, args, 1, 1);
            case SQRT -> mathCall(CemExpr.MathFn.SQRT, name, args, 1, 1);
            case FMOD -> mathCall(CemExpr.MathFn.FMOD, name, args, 2, 2);
            case LERP -> mathCall(CemExpr.MathFn.LERP, name, args, 3, 3);
            case IF -> buildIf(args);
            case BETWEEN -> {
                requireArity(name, args, 3, 3);
                for (CemExpr a : args) {
                    requireFloat(a, name);
                }
                yield countNode(new CemExpr.BetweenExpr(args.get(0), args.get(1), args.get(2)));
            }
            case EQUALS -> {
                requireArity(name, args, 3, 3);
                for (CemExpr a : args) {
                    requireFloat(a, name);
                }
                yield countNode(new CemExpr.EqualsExpr(args.get(0), args.get(1), args.get(2)));
            }
            case IN -> {
                requireArity(name, args, 2, Integer.MAX_VALUE);
                for (CemExpr a : args) {
                    requireFloat(a, name);
                }
                yield countNode(new CemExpr.InExpr(args.get(0), args.subList(1, args.size())));
            }
            case SMOOTH -> buildSmooth(args);
        };
    }

    /** A builtin function name, recognised in any case (see builtinFunction). */
    private enum BuiltinFunction {
        RANDOM, SIN, COS, ASIN, ACOS, TAN, ATAN, ATAN2, TORAD, TODEG,
        MIN, MAX, CLAMP, ABS, FLOOR, CEIL, EXP, FRAC, LOG, POW, ROUND,
        SIGNUM, SQRT, FMOD, LERP, IF, BETWEEN, EQUALS, IN, SMOOTH
    }

    /**
     * The builtin identifier `name` means, in any case, or
     * `null` when it is not a builtin (the model-variable
     * resolver then sees the original spelling). Dispatch is on
     * length, then the folded first letter, so a model variable
     * settles in a bucket or two instead of paying an ASCII
     * lower-case copy/scan plus up to three string-switch hash
     * probes (the constants, then the float params, then the bool
     * params). The tokenizer only ever produces ASCII identifiers,
     * and the folded compare folds ASCII only, so a non-ASCII
     * lookalike (a Kelvin sign for `k`, say) is refused
     * exactly as the old ASCII scan refused it.
     */
    private CemExpr builtinIdentifier(String name) {
        return switch (name.length()) {
            case 2 -> {
                yield matches(name, "pi") ? countNode(new CemExpr.FloatConst((float) Math.PI)) : null;
            }
            case 3 -> {
                yield matches(name, "age") ?
                        countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.AGE)) : null;
            }
            case 4 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 't' -> matches(name, "true") ? countNode(new CemExpr.BoolConst(true))
                                : matches(name, "time") ? countNode(CemExpr.Time.INSTANCE)
                                : null;
                    default -> null;
                };
            }
            case 5 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'f' -> matches(name, "false") ? countNode(new CemExpr.BoolConst(false))
                                : null;
                    case 'p' -> matches(name, "pos_x") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.POS_X))
                                : matches(name, "pos_y") ?
                                        countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.POS_Y))
                                : matches(name, "pos_z") ?
                                        countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.POS_Z))
                                : null;
                    case 's' -> matches(name, "scale") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.SCALE))
                                : null;
                    default -> null;
                };
            }
            case 6 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'h' -> matches(name, "health") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.HEALTH))
                                : null;
                    case 'i' -> matches(name, "is_wet") ?
                            countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_WET))
                                : null;
                    default -> null;
                };
            }
            case 7 -> {
                yield matches(name, "is_hurt") ?
                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_HURT)) : null;
            }
            case 8 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'h' -> matches(name, "head_yaw") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.HEAD_YAW))
                                : null;
                    case 'i' -> matches(name, "is_alive") ?
                            countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_ALIVE))
                                : matches(name, "is_child") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_CHILD))
                                : null;
                    default -> null;
                };
            }
            case 9 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'h' -> matches(name, "hurt_time") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.HURT_TIME))
                                : null;
                    case 'i' -> matches(name, "idle_time") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.IDLE_TIME))
                                : matches(name, "is_ridden") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_RIDDEN))
                                : matches(name, "is_riding") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_RIDING))
                                : null;
                    default -> null;
                };
            }
            case 10 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'h' -> matches(name, "head_pitch") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.HEAD_PITCH))
                                : null;
                    case 'i' -> matches(name, "is_burning") ?
                            countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_BURNING))
                                : matches(name, "is_glowing") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_GLOWING))
                                : matches(name, "is_in_lava") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_IN_LAVA))
                                : null;
                    case 'l' -> matches(name, "limb_swing") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.LIMB_SWING))
                                : matches(name, "limb_speed") ?
                                        countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.LIMB_SPEED))
                                : null;
                    case 'm' -> matches(name, "max_health") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.MAX_HEALTH))
                                : null;
                    default -> null;
                };
            }
            case 11 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'i' -> matches(name, "is_in_water") ?
                            countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_IN_WATER))
                                : matches(name, "is_sneaking") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_SNEAKING))
                                : null;
                    default -> null;
                };
            }
            case 12 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'i' -> matches(name, "is_invisible") ?
                            countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_INVISIBLE))
                                : matches(name, "is_on_ground") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_ON_GROUND))
                                : matches(name, "is_sprinting") ?
                                        countNode(new CemExpr.RenderBool(CemRenderContext.BoolParam.IS_SPRINTING))
                                : null;
                    case 'm' -> matches(name, "move_forward") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.MOVE_FORWARD))
                                : null;
                    case 'r' -> matches(name, "revenge_time") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.REVENGE_TIME))
                                : null;
                    default -> null;
                };
            }
            case 13 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'm' -> matches(name, "move_strafing") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.MOVE_STRAFING))
                                : null;
                    case 'p' -> matches(name, "partial_ticks") ?
                            countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.PARTIAL_TICKS))
                                : null;
                    default -> null;
                };
            }
            case 14 -> {
                yield matches(name, "swing_progress") ?
                        countNode(new CemExpr.RenderFloat(CemRenderContext.FloatParam.SWING_PROGRESS)) : null;
            }
            default -> null;
        };
    }

    /** The builtin function `name` means, in any case, or `null`. */
    private static BuiltinFunction builtinFunction(String name) {
        return switch (name.length()) {
            case 2 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'i' -> matches(name, "if") ? BuiltinFunction.IF
                                : matches(name, "in") ? BuiltinFunction.IN
                                : null;
                    default -> null;
                };
            }
            case 3 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'a' -> matches(name, "abs") ? BuiltinFunction.ABS
                                : null;
                    case 'c' -> matches(name, "cos") ? BuiltinFunction.COS
                                : null;
                    case 'e' -> matches(name, "exp") ? BuiltinFunction.EXP
                                : null;
                    case 'l' -> matches(name, "log") ? BuiltinFunction.LOG
                                : null;
                    case 'm' -> matches(name, "min") ? BuiltinFunction.MIN
                                : matches(name, "max") ? BuiltinFunction.MAX
                                : null;
                    case 'p' -> matches(name, "pow") ? BuiltinFunction.POW
                                : null;
                    case 's' -> matches(name, "sin") ? BuiltinFunction.SIN
                                : null;
                    case 't' -> matches(name, "tan") ? BuiltinFunction.TAN
                                : null;
                    default -> null;
                };
            }
            case 4 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'a' -> matches(name, "asin") ? BuiltinFunction.ASIN
                                : matches(name, "acos") ? BuiltinFunction.ACOS
                                : matches(name, "atan") ? BuiltinFunction.ATAN
                                : null;
                    case 'c' -> matches(name, "ceil") ? BuiltinFunction.CEIL
                                : null;
                    case 'f' -> matches(name, "frac") ? BuiltinFunction.FRAC
                                : matches(name, "fmod") ? BuiltinFunction.FMOD
                                : null;
                    case 'l' -> matches(name, "lerp") ? BuiltinFunction.LERP
                                : null;
                    case 's' -> matches(name, "sqrt") ? BuiltinFunction.SQRT
                                : null;
                    default -> null;
                };
            }
            case 5 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'a' -> matches(name, "atan2") ? BuiltinFunction.ATAN2
                                : null;
                    case 'c' -> matches(name, "clamp") ? BuiltinFunction.CLAMP
                                : null;
                    case 'f' -> matches(name, "floor") ? BuiltinFunction.FLOOR
                                : null;
                    case 'r' -> matches(name, "round") ? BuiltinFunction.ROUND
                                : null;
                    case 't' -> matches(name, "torad") ? BuiltinFunction.TORAD
                                : matches(name, "todeg") ? BuiltinFunction.TODEG
                                : null;
                    default -> null;
                };
            }
            case 6 -> {
                yield switch (foldAscii(name.charAt(0))) {
                    case 'e' -> matches(name, "equals") ? BuiltinFunction.EQUALS
                                : null;
                    case 'r' -> matches(name, "random") ? BuiltinFunction.RANDOM
                                : null;
                    case 's' -> matches(name, "signum") ? BuiltinFunction.SIGNUM
                                : matches(name, "smooth") ? BuiltinFunction.SMOOTH
                                : null;
                    default -> null;
                };
            }
            case 7 -> {
                yield matches(name, "between") ? BuiltinFunction.BETWEEN : null;
            }
            default -> null;
        };
    }

    /**
     * Whether `name` is the lower-case builtin `lower`,
     * in any case. Callers dispatch on length first, so the two
     * have the same length; the exact compare settles the common
     * lower-case pack spelling with the intrinsic, and the folded
     * compare only runs for a spelling that differs somewhere.
     */
    private static boolean matches(String name, String lower) {
        return name.equals(lower) || foldedEquals(name, lower);
    }

    /** ASCII-folded equality; `name` and `lower` have the same length. */
    private static boolean foldedEquals(String name, String lower) {
        for (int i = 0; i < lower.length(); i++) {
            if (foldAscii(name.charAt(i)) != lower.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static char foldAscii(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    private CemExpr mathCall(CemExpr.MathFn fn, String name, List<CemExpr> args, int min, int max) {
        requireArity(name, args, min, max);
        for (CemExpr a : args) {
            requireFloat(a, name);
        }
        return countNode(new CemExpr.MathCall(fn, args));
    }

    private CemExpr buildIf(List<CemExpr> args) {
        if (args.size() < 3 || (args.size() & 1) == 0) {
            throw new CemParseException("if() requires an odd number of arguments >= 3, got " + args.size());
        }
        int last = args.size() - 1;
        for (int i = 0; i < last; i += 2) {
            requireBool(args.get(i), "if() condition");
            requireFloat(args.get(i + 1), "if() branch value");
        }
        requireFloat(args.get(last), "if() else value");
        return countNode(new CemExpr.IfExpr(args));
    }

    private CemExpr buildSmooth(List<CemExpr> args) {
        requireArity("smooth", args, 2, 4);
        for (CemExpr a : args) {
            requireFloat(a, "smooth");
        }
        int id = extractLiteralInt(args.get(0));
        smoothIds.add(id);
        if (smoothIds.size() > CemLimits.MAX_SMOOTH_ENTRIES) {
            throw new CemParseException(
                    "smooth() distinct ID count exceeds max " + CemLimits.MAX_SMOOTH_ENTRIES);
        }
        CemExpr up = args.size() >= 3 ? args.get(2) : null;
        CemExpr down = args.size() == 4 ? args.get(3) : null;
        return countNode(new CemExpr.SmoothExpr(id, args.get(1), up, down));
    }

    private static int extractLiteralInt(CemExpr expr) {
        float val;
        if (expr instanceof CemExpr.FloatConst fc) {
            val = fc.value();
        } else if (expr instanceof CemExpr.Neg neg && neg.operand() instanceof CemExpr.FloatConst fc) {
            val = -fc.value();
        } else {
            throw new CemParseException("smooth() ID must be a literal integer constant");
        }
        if (!Float.isFinite(val) || Math.rint(val) != val
                || val < Integer.MIN_VALUE || val > Integer.MAX_VALUE) {
            throw new CemParseException("smooth() ID must be a literal integer constant, got " + val);
        }
        return (int) val;
    }

    private CemExpr makeBinary(String op, CemExpr left, CemExpr right) {
        return switch (op) {
            case "+" -> binaryFloat(CemExpr.FloatOp.ADD, op, left, right);
            case "-" -> binaryFloat(CemExpr.FloatOp.SUB, op, left, right);
            case "*" -> binaryFloat(CemExpr.FloatOp.MUL, op, left, right);
            case "/" -> binaryFloat(CemExpr.FloatOp.DIV, op, left, right);
            case "%" -> binaryFloat(CemExpr.FloatOp.MOD, op, left, right);
            case "==" -> compare(CemExpr.CompareOp.EQ, op, left, right);
            case "!=" -> compare(CemExpr.CompareOp.NEQ, op, left, right);
            case ">" -> compare(CemExpr.CompareOp.GT, op, left, right);
            case ">=" -> compare(CemExpr.CompareOp.GTE, op, left, right);
            case "<" -> compare(CemExpr.CompareOp.LT, op, left, right);
            case "<=" -> compare(CemExpr.CompareOp.LTE, op, left, right);
            case "&&" -> logic(CemExpr.LogicOp.AND, op, left, right);
            case "||" -> logic(CemExpr.LogicOp.OR, op, left, right);
            default -> throw new CemParseException("Unsupported binary operator '" + op + "'");
        };
    }

    private CemExpr binaryFloat(CemExpr.FloatOp op, String sym, CemExpr left, CemExpr right) {
        requireFloat(left, sym);
        requireFloat(right, sym);
        return countNode(new CemExpr.BinaryFloat(op, left, right));
    }

    private CemExpr compare(CemExpr.CompareOp op, String sym, CemExpr left, CemExpr right) {
        requireFloat(left, sym);
        requireFloat(right, sym);
        return countNode(new CemExpr.Compare(op, left, right));
    }

    private CemExpr logic(CemExpr.LogicOp op, String sym, CemExpr left, CemExpr right) {
        requireBool(left, sym);
        requireBool(right, sym);
        return countNode(new CemExpr.Logic(op, left, right));
    }

    private static int binaryPrecedence(String op) {
        return switch (op) {
            case "||" -> 2;
            case "&&" -> 3;
            case "==", "!=" -> 7;
            case ">", ">=", "<", "<=" -> 8;
            case "+", "-" -> 10;
            case "*", "/", "%" -> 11;
            default -> -1;
        };
    }

    private static void requireArity(String name, List<CemExpr> args, int min, int max) {
        if (args.size() < min || args.size() > max) {
            throw new CemParseException("Function '" + name + "' expects "
                    + (min == max ? min : (min + ".." + max)) + " arguments, got " + args.size());
        }
    }

    private static void requireFloat(CemExpr expr, String context) {
        if (expr.type() != CemExpr.Type.FLOAT) {
            throw new CemParseException("Type mismatch in " + context + ": expected FLOAT, got " + expr.type());
        }
    }

    private static void requireBool(CemExpr expr, String context) {
        if (expr.type() != CemExpr.Type.BOOL) {
            throw new CemParseException("Type mismatch in " + context + ": expected BOOL, got " + expr.type());
        }
    }
}
