package org.soutalab.facet.shader.transform;

import org.antlr.v4.runtime.tree.TerminalNode;
import org.soutalab.facet.shader.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class SamplerAliasDeduplicator {

    private record AliasGroup(String canonical, List<String> aliases) {}

    private static final List<AliasGroup> GROUPS = List.of(
        new AliasGroup("tex", List.of("texture", "gtexture")),
        new AliasGroup("depthtex0", List.of("gdepthtex")),
        new AliasGroup("dhDepthTex0", List.of("dhDepthTex")),
        // The legacy render-target sampler names (diagnosis T0-5d, plan section 8.2
        // item 7): the directives layer already resolves these names for target
        // declarations, but a sampler declared under a legacy name reached the
        // executor unresolved and fell to the 1x1 fallback. The canonical names are
        // the colortexN / shadowtexN the plan's attachments carry. "gcolor" is in
        // this list for the programs where CommonTransformer's own gcolor->gtexture
        // rename did not fire (it is conditioned on a call-shaped use); where that
        // rename did fire the variable is already "gtexture" and folds into "tex"
        // above, so the two mechanisms partition by that condition, never fight.
        new AliasGroup("colortex4", List.of("gaux1")),
        new AliasGroup("colortex5", List.of("gaux2")),
        new AliasGroup("colortex6", List.of("gaux3")),
        new AliasGroup("colortex7", List.of("gaux4")),
        new AliasGroup("colortex0", List.of("gcolor")),
        new AliasGroup("colortex1", List.of("gdepth")),
        new AliasGroup("colortex2", List.of("gnormal")),
        new AliasGroup("colortex3", List.of("composite")),
        // The legacy shadow sampler spellings (Complementary audit INT-19):
        // "shadow" is the classic OptiFine-era name for shadowtex0 and
        // "shadowcolor" for shadowcolor0; both canonical targets are real
        // attachments the executor resolves. The hardware-sampler spellings
        // (shadowtex0HW / shadowtex1HW) are deliberately absent from this
        // fold: the fold renames declarations in the GLSL tree, and folding a
        // sampler2DShadow HW declaration onto "shadowtex0" could collide
        // with a same-program shadowtex0 declaration of a different type.
        // The spellings instead resolve at the binding-name seats
        // (PackImageNames.hardwareSamplerTarget), where each spelling keeps
        // its own binding and its own per-binding sampler over the one depth
        // target (ledger R-208). SEPARATE_HARDWARE_SAMPLERS also stays
        // unadvertised (INT-06): resolution is not publication.
        new AliasGroup("shadowtex0", List.of("watershadow", "shadow")),
        new AliasGroup("shadowcolor0", List.of("shadowcolor"))
    );

    /** The GLSL sampler type names, desktop and ES, signed and unsigned. */
    private static final Set<String> SAMPLER_TYPES = Set.of(
            "sampler", "samplerShadow", "samplerExternalOES",
            "sampler1D", "sampler2D", "sampler3D", "samplerCube",
            "sampler1DShadow", "sampler2DShadow", "samplerCubeShadow",
            "sampler1DArray", "sampler2DArray",
            "sampler1DArrayShadow", "sampler2DArrayShadow",
            "sampler2DMS", "sampler2DMSArray",
            "samplerCubeArray", "samplerCubeArrayShadow",
            "samplerBuffer", "sampler2DRect", "sampler2DRectShadow",
            "isampler1D", "isampler2D", "isampler3D", "isamplerCube",
            "isampler1DArray", "isampler2DArray",
            "isampler2DMS", "isampler2DMSArray", "isamplerCubeArray",
            "isamplerBuffer", "isampler2DRect",
            "usampler1D", "usampler2D", "usampler3D", "usamplerCube",
            "usampler1DArray", "usampler2DArray",
            "usampler2DMS", "usampler2DMSArray", "usamplerCubeArray",
            "usamplerBuffer", "usampler2DRect");

    private SamplerAliasDeduplicator() {}

    static void transformGrouped(Map<PatchShaderType, Transformer> trees, Parameters parameters) {
        for (AliasGroup group : GROUPS) {
            applyGroup(trees, group);
        }
    }

    private static void applyGroup(Map<PatchShaderType, Transformer> trees, AliasGroup group) {
        String canonical = group.canonical();
        for (String alias : group.aliases()) {
            for (Transformer t : trees.values()) {
                if (t == null) continue;
                if (!foldable(t, alias, canonical)) continue;
                if (t.findType(canonical) != 0) {
                    t.removeVariable(alias);
                    t.rename(alias, canonical);
                } else {
                    t.rename(alias, canonical);
                }
            }
        }
    }

    /**
     * The fold renames by name across the whole tree, so it may only fire when
     * the alias names exactly one thing in the tree: a global sampler uniform
     * declaration. The first version fired on any declaration of the name, and
     * BSL's lighting code keeps a float local named "shadow": the fold renamed
     * that local onto the sampler2DShadow uniform "shadowtex0", producing
     * assignments to a uniform that shaderc rejects at frame 0 (regression
     * record LOOK-CLUSTER-RELEG-PC-VERDICTS-2026-12-01). The fold is therefore
     * vetoed when the alias — or the canonical target name — is also declared
     * as anything else in the tree (a local variable, a function parameter, or
     * a non-sampler global), because the rename cannot tell those apart.
     * Skipping the fold only leaves the alias spelling to the executor's
     * fallback for that one program; folding into a shadowed name breaks the
     * whole pack's compilation.
     */
    private static boolean foldable(Transformer t, String alias, String canonical) {
        boolean[] flags = new boolean[3];
        // flags[0]: the alias is declared as a global sampler uniform.
        // flags[1]: the alias is also declared as something else.
        // flags[2]: the canonical name is declared as something other than a
        //           global sampler uniform (renaming onto it would capture
        //           that declaration's scope).
        t.mutateTree(tree -> {
            for (GLSLParser.Init_declarator_listContext list :
                    GlslAstHelpers.collectAll(tree, GLSLParser.Init_declarator_listContext.class)) {
                GLSLParser.Single_declarationContext single = list.single_declaration();
                if (single == null) continue;
                List<String> names = declaratorNames(single, list);
                boolean samplerUniform = isGlobalDeclaration(list) && isSamplerUniform(single);
                if (names.contains(alias)) {
                    if (samplerUniform) flags[0] = true;
                    else flags[1] = true;
                }
                if (names.contains(canonical) && !samplerUniform) flags[2] = true;
            }
            for (GLSLParser.Parameter_declarationContext parameter :
                    GlslAstHelpers.collectAll(tree, GLSLParser.Parameter_declarationContext.class)) {
                String name = parameterName(parameter);
                if (alias.equals(name)) flags[1] = true;
                if (canonical.equals(name)) flags[2] = true;
            }
        });
        return flags[0] && !flags[1] && !flags[2];
    }

    private static boolean isGlobalDeclaration(GLSLParser.Init_declarator_listContext list) {
        if (GlslAstHelpers.enclosingOfType(list, GLSLParser.Declaration_statementContext.class) != null) {
            return false;
        }
        return GlslAstHelpers.enclosingOfType(list, GLSLParser.External_declarationContext.class) != null;
    }

    private static boolean isSamplerUniform(GLSLParser.Single_declarationContext single) {
        GLSLParser.Fully_specified_typeContext type = single.fully_specified_type();
        if (type == null || type.type_qualifier() == null) return false;
        boolean uniform = false;
        for (GLSLParser.Single_type_qualifierContext qualifier : type.type_qualifier().single_type_qualifier()) {
            if (qualifier.storage_qualifier() != null
                    && "uniform".equals(qualifier.storage_qualifier().getText())) {
                uniform = true;
                break;
            }
        }
        if (!uniform) return false;
        GLSLParser.Type_specifierContext specifier = type.type_specifier();
        if (specifier == null || specifier.type_specifier_nonarray() == null) return false;
        // Sampler types are keyword tokens (sampler2D, isampler3D,
        // sampler2DShadow, ...), matched exactly against the GLSL sampler
        // type names. A substring test also qualified a pack struct type
        // whose name merely contains the word (uniform samplerSettings
        // shadow;), so the fold renamed that struct instance onto the
        // canonical sampler name - the breakage the foldable() guard
        // exists to prevent - and a struct instance carrying the
        // canonical name failed to veto the fold the same way. A
        // precision qualifier may precede the type token, so scan every
        // child rather than only the first. A sampler spelling missing
        // from the set only vetoes the fold, the safe direction.
        for (int i = 0, n = specifier.type_specifier_nonarray().getChildCount(); i < n; i++) {
            if (specifier.type_specifier_nonarray().getChild(i) instanceof TerminalNode token
                    && SAMPLER_TYPES.contains(token.getText())) {
                return true;
            }
        }
        return false;
    }

    private static List<String> declaratorNames(GLSLParser.Single_declarationContext single,
                                                GLSLParser.Init_declarator_listContext list) {
        List<String> names = new ArrayList<>();
        addDeclaratorName(names, single.typeless_declaration());
        for (GLSLParser.Typeless_declarationContext declarator : list.typeless_declaration()) {
            addDeclaratorName(names, declarator);
        }
        return names;
    }

    private static void addDeclaratorName(List<String> names, GLSLParser.Typeless_declarationContext declarator) {
        if (declarator != null && declarator.IDENTIFIER() != null) {
            names.add(declarator.IDENTIFIER().getText());
        }
    }

    private static String parameterName(GLSLParser.Parameter_declarationContext parameter) {
        GLSLParser.Parameter_declaratorContext declarator = parameter.parameter_declarator();
        if (declarator != null && declarator.IDENTIFIER() != null) {
            return declarator.IDENTIFIER().getText();
        }
        // The parameter_specifier form carries the name without a declarator
        // node; the only IDENTIFIER in its subtree is that name (a named
        // struct type would also match, which only ever vetoes a fold — the
        // safe direction).
        List<TerminalNode> terminals = new ArrayList<>();
        GlslAstHelpers.walk(parameter, TerminalNode.class, terminals);
        for (TerminalNode terminal : terminals) {
            if (terminal.getSymbol().getType() == GLSLLexer.IDENTIFIER) {
                return terminal.getText();
            }
        }
        return null;
    }
}
