package org.soutalab.facet.shader.transform;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.ShaderType;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.grammar.GLSLParserBaseListener;

/** Returns full light before a known PCF helper can sample outside its usable shadow map. */
final class AdaptiveShadowBoundsTransformer {
    private static final String RESOLUTION = "shadowMapResolution";
    private static final String SHADOW_2X2 = "texture2DShadow2x2";
    private static final String FILTERED_SHADOW = "SampleFilteredShadow";
    private static final String OUTSIDE_BOUNDS =
        "!(shadowPos.x > 1.5 / shadowMapResolution && shadowPos.x < 1.0 - 1.5 / shadowMapResolution"
        + " && shadowPos.y > 1.5 / shadowMapResolution && shadowPos.y < 1.0 - 1.5 / shadowMapResolution"
        + " && shadowPos.z > 0.0 && shadowPos.z < 1.0)";

    private AdaptiveShadowBoundsTransformer() {
    }

    static void transform(Transformer root, ShaderType shaderType) {
        transform(root, shaderType, false, -1);
    }

    static boolean mayInjectRuntimeStats(String source) {
        return source.contains(RESOLUTION) && (source.contains(SHADOW_2X2) || source.contains(FILTERED_SHADOW));
    }

    // The binding is reserved for runtime stats. Both forms currently emit only a bounds check.
    static void transform(Transformer root, ShaderType shaderType, boolean instrumentationEnabled, int instrumentationBinding) {
        if (shaderType != ShaderType.FRAGMENT || !root.hasVariable(RESOLUTION)) {
            return;
        }

        GuardPlan plan = new GuardPlan(instrumentationEnabled);
        root.mutateTree(tree -> ParseTreeWalker.DEFAULT.walk(plan, tree));
        for (Edit edit : plan.edits) {
            root.replaceExpression(edit.source(), edit.replacement(), GLSLParser::function_definition);
            if (ShaderLogger.ENABLE_DEBUG) {
                ShaderLogger.LOGGER.info("[AdaptiveShadowBounds] injected function={}", edit.function());
            }
        }

        if (ShaderLogger.ENABLE_DEBUG) {
            ShaderLogger.LOGGER.info(
                "[AdaptiveShadowBounds] inspected={} injected={} alreadyGuarded={} unsupported={}",
                plan.edits.size() + plan.guarded + plan.unsupported, plan.edits.size(), plan.guarded, plan.unsupported);
        }
    }

    private record Edit(String function, String source, String replacement) {
    }

    /** Collects source edits before replacements can change the parse tree. */
    private static final class GuardPlan extends GLSLParserBaseListener {
        private final boolean instrumentationEnabled;
        private final List<Edit> edits = new ArrayList<>();
        private int guarded;
        private int unsupported;

        private GuardPlan(boolean instrumentationEnabled) {
            this.instrumentationEnabled = instrumentationEnabled;
        }

        @Override
        public void enterFunction_definition(GLSLParser.Function_definitionContext function) {
            GLSLParser.Function_prototypeContext prototype = function.function_prototype();
            String name = prototype.IDENTIFIER().getText();
            boolean sample2x2 = name.equals(SHADOW_2X2);
            if ((!sample2x2 && !name.equals(FILTERED_SHADOW)) || prototype.function_parameters() == null) {
                return;
            }

            var declarations = prototype.function_parameters().parameter_declaration();
            String[] types = new String[declarations.size()];
            int coordinateIndex = sample2x2 ? 1 : 0;
            String coordinate = null;
            for (int i = 0; i < declarations.size(); i++) {
                var parameter = declarations.get(i).parameter_declarator();
                if (parameter == null || parameter.IDENTIFIER() == null) {
                    return;
                }
                var type = parameter.type_specifier();
                if (type == null && declarations.get(i).parameter_type_specifier() != null) {
                    type = declarations.get(i).parameter_type_specifier().type_specifier();
                }
                if (type == null || type.getText().isEmpty()) {
                    return;
                }
                types[i] = type.getText();
                if (i == coordinateIndex) {
                    coordinate = parameter.IDENTIFIER().getText();
                }
            }

            String body = function.compound_statement_no_new_scope().getText();
            if (coordinate != null && checksBounds(body, coordinate)) {
                guarded++;
                return;
            }

            String resultType = prototype.fully_specified_type().getText();
            if (!"shadowPos".equals(coordinate) || !matchesHelper(sample2x2, resultType, types, body)) {
                unsupported++;
                return;
            }

            String source = GlslTransformHelpers.getFormattedShader(function, "");
            int insertion = source.indexOf('{') + 1;
            if (insertion == 0) {
                throw new IllegalStateException("PCF helper has no function body: " + name);
            }
            String leave = sample2x2 ? "return 1.0;" : "return vec3(1.0);";
            String guard = "if (" + OUTSIDE_BOUNDS + ") " + (instrumentationEnabled ? "{" + leave + "}" : leave);
            String replacement = source.substring(0, insertion) + guard + source.substring(insertion);
            edits.add(new Edit(name, source, replacement));
        }
    }

    private static boolean matchesHelper(boolean sample2x2, String resultType, String[] types, String body) {
        if (sample2x2) {
            return resultType.equals("float") && types.length == 2
                && types[0].equals("sampler2D") && types[1].equals("vec3")
                && body.contains(RESOLUTION)
                && (body.contains("texture") || body.contains("shadow2D") || body.contains("getShadow"));
        }
        return resultType.equals("vec3") && types.length == 3
            && types[0].equals("vec3") && types[1].equals("float") && types[2].equals("float")
            && (body.contains("shadowtex") || body.contains("shadow2D") || body.contains("texture"));
    }

    static boolean checksBounds(String body, String coordinate) {
        // Packs use either a bounds helper, a centered X test, or explicit comparisons on both axes.
        // The authored camelCase helper names and the coordinate
        // as written are searched in place
        // with the intrinsic contains/indexOf first: a naive scalar
        // case-insensitive scan of the whole helper body loses badly
        // to that. Only when no authored spelling hits and the body
        // or coordinate carries an upper-case or non-ASCII character
        // (which could fold into a marker, the Kelvin sign included)
        // does the old lower-cased search run, so every body rules
        // exactly as the lower-cased contains did; an all-lower-case
        // body resolves its lower-case markers with no copy at all.
        if (body.length() > 192) {
            // Long helper bodies keep the intrinsic fold whole: the
            // exact pre-searches below would only add scans ahead
            // of it there.
            return foldedChecksBounds(body, coordinate);
        }
        if (body.contains("shadowBounds") || body.contains("isSampleInShadowMap")) {
            return true;
        }
        boolean centered = false;
        boolean xGreater = false;
        boolean xLess = false;
        boolean yGreater = false;
        boolean yLess = false;
        if (!coordinate.isEmpty()) {
            for (int from = 0; ; ) {
                int at = body.indexOf(coordinate, from);
                if (at < 0) {
                    break;
                }
                int after = at + coordinate.length();
                if (at >= 4 && body.regionMatches(at - 4, "abs(", 0, 4)
                        && after + 3 <= body.length()
                        && body.regionMatches(after, ".x)", 0, 3)) {
                    centered = true;
                }
                if (after + 3 <= body.length() && body.charAt(after) == '.') {
                    char axis = body.charAt(after + 1);
                    char comparison = body.charAt(after + 2);
                    if (axis == 'x' && comparison == '>') {
                        xGreater = true;
                    } else if (axis == 'x' && comparison == '<') {
                        xLess = true;
                    } else if (axis == 'y' && comparison == '>') {
                        yGreater = true;
                    } else if (axis == 'y' && comparison == '<') {
                        yLess = true;
                    }
                }
                from = at + 1;
            }
        } else {
            centered = body.contains("abs(.x)");
            xGreater = body.contains(".x>");
            xLess = body.contains(".x<");
            yGreater = body.contains(".y>");
            yLess = body.contains(".y<");
        }
        if (centered || (xGreater && xLess && yGreater && yLess)) {
            // An exact coordinate hit is only trusted for an ASCII
            // coordinate: ASCII folds the same alone and inside the
            // body, but a non-ASCII coordinate can fold differently
            // in context (a final sigma in "A\u03a3" alone, a
            // non-final one before ".x"), so an exact hit there does
            // not prove the folded search hits. Those rule through
            // the folded search, exactly as before. The ASCII
            // helper-name hits above are safe for the same reason:
            // ASCII letters fold context-free. Checking only on a
            // would-be hit keeps unguarded bodies at the old cost.
            return isAscii(coordinate)
                || foldedChecksBounds(body, coordinate);
        }
        if (!needsFold(body) && !needsFold(coordinate)) {
            return body.contains("shadowbounds")
                    || body.contains("issampleinshadowmap");
        }
        return foldedChecksBounds(body, coordinate);
    }

    /** The lower-cased marker search, exactly as it always ruled. */
    private static boolean foldedChecksBounds(String body, String coordinate) {
        String lowerBody = body.toLowerCase(Locale.ROOT);
        String coord = coordinate.toLowerCase(Locale.ROOT);
        return lowerBody.contains("shadowbounds") || lowerBody.contains("issampleinshadowmap")
            || lowerBody.contains("abs(" + coord + ".x)")
            || (lowerBody.contains(coord + ".x>") && lowerBody.contains(coord + ".x<")
                && lowerBody.contains(coord + ".y>") && lowerBody.contains(coord + ".y<"));
    }

    private static boolean isAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7f) {
                return false;
            }
        }
        return true;
    }

    /** Whether a fold could change this text: upper-case or non-ASCII present. */
    private static boolean needsFold(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'A' && c <= 'Z') || c > 0x7f) {
                return true;
            }
        }
        return false;
    }

}
