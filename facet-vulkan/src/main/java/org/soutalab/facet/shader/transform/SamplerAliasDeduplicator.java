package org.soutalab.facet.shader.transform;

import org.soutalab.facet.shader.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.List;
import java.util.Map;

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
        // (shadowtex0HW / shadowtex1HW) are deliberately absent: there is no
        // HW sampler entity behind them and SEPARATE_HARDWARE_SAMPLERS is not
        // engine-supported (INT-06), so folding them would only rename an
        // unresolvable sampler into another unresolvable one.
        new AliasGroup("shadowtex0", List.of("watershadow", "shadow")),
        new AliasGroup("shadowcolor0", List.of("shadowcolor"))
    );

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
                if (t == null || t.findType(alias) == 0) continue;
                if (t.findType(canonical) != 0) {
                    t.removeVariable(alias);
                    t.rename(alias, canonical);
                } else {
                    t.rename(alias, canonical);
                }
            }
        }
    }
}
