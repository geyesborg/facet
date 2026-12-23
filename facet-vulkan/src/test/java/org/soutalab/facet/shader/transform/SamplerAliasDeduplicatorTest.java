package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerAliasDeduplicatorTest {

    private static String transformFragment(String glsl) {
        Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.FRAGMENT,
                new Transformer(ShaderParser.parseShader(glsl).full()));
        // The Parameters argument is unused by the alias deduplicator.
        SamplerAliasDeduplicator.transformGrouped(trees, null);
        StringBuilder out = new StringBuilder();
        trees.get(PatchShaderType.FRAGMENT).mutateTree(tree ->
                out.append(GlslTransformHelpers.getFormattedShader(tree, "")));
        return out.toString();
    }

    @Test
    void legacyShadowSamplerSpellingsFoldToTheirCanonicalAttachments() {
        // Complementary audit INT-19: "shadow" is the classic spelling of
        // shadowtex0 and "shadowcolor" of shadowcolor0. Both canonical names
        // are real attachments, so the declarations fold onto them.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                uniform sampler2D shadowcolor;
                void main() {
                    vec4 a = texture2D(shadow, vec2(0.5));
                    vec4 b = texture2D(shadowcolor, vec2(0.5));
                    gl_FragColor = a + b;
                }
                """);
        assertTrue(formatted.contains("shadowtex0"), formatted);
        assertTrue(formatted.contains("shadowcolor0"), formatted);
        assertFalse(formatted.contains("sampler2D shadow;"), formatted);
        assertFalse(formatted.contains("sampler2D shadowcolor;"), formatted);
    }

    @Test
    void hardwareSamplerSpellingsAreNotFolded() {
        // The HW spellings stay untouched at this layer: the fold renames
        // GLSL declarations and could collide with a same-program shadowtex0
        // declaration of another type. The spellings resolve later, at the
        // binding-name seats (PackImageNames.hardwareSamplerTarget, ledger
        // R-208), where each keeps its own binding and sampler.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadowtex0HW;
                void main() {
                    gl_FragColor = texture2D(shadowtex0HW, vec2(0.5));
                }
                """);
        assertTrue(formatted.contains("shadowtex0HW"), formatted);
    }

    @Test
    void localVariableSharingTheAliasNameIsNotFolded() {
        // The INT-19 regression (LOOK-CLUSTER-RELEG-PC-VERDICTS-2026-12-01):
        // BSL's lighting code keeps a float local named "shadow" while the
        // canonical sampler2DShadow "shadowtex0" is declared. The fold used
        // to fire on the local's declaration alone and rename it onto the
        // uniform, producing assignments to a uniform that shaderc rejects.
        // With no sampler uniform declared under the alias, nothing folds
        // and the local keeps its name and its assignments.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2DShadow shadowtex0;
                float getShadow(vec2 uv) {
                    float shadow = texture2D(shadowtex0, uv).r;
                    shadow = shadow * 0.5;
                    return shadow;
                }
                void main() {
                    gl_FragColor = vec4(getShadow(vec2(0.5)));
                }
                """);
        assertTrue(formatted.contains("float shadow"), formatted);
        assertFalse(formatted.contains("float shadowtex0"), formatted);
        assertTrue(formatted.contains("shadow = shadow"), formatted);
    }

    @Test
    void samplerAliasShadowedByALocalVariableIsNotFolded() {
        // Both declarations exist: a global sampler under the alias and a
        // same-named local. GLSL scoping keeps them apart, but the rename
        // works by name across the tree and cannot, so the fold is vetoed
        // and both declarations keep their names.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                float shade(float x) {
                    float shadow = x * 0.5;
                    return shadow;
                }
                void main() {
                    vec4 a = texture2D(shadow, vec2(0.5));
                    gl_FragColor = a * shade(0.5);
                }
                """);
        assertTrue(formatted.contains("sampler2D shadow;"), formatted);
        assertTrue(formatted.contains("float shadow"), formatted);
        assertFalse(formatted.contains("shadowtex0"), formatted);
    }

    @Test
    void samplerAliasShadowedByAParameterIsNotFolded() {
        // A function parameter carrying the alias name vetoes the fold for
        // the same reason: renaming the sampler's uses would capture the
        // parameter inside its function.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                float shade(float shadow) {
                    return shadow * 0.5;
                }
                void main() {
                    vec4 a = texture2D(shadow, vec2(0.5));
                    gl_FragColor = a * shade(0.5);
                }
                """);
        assertTrue(formatted.contains("sampler2D shadow;"), formatted);
        assertFalse(formatted.contains("shadowtex0"), formatted);
    }

    @Test
    void samplerAliasWhoseCanonicalNameIsShadowedByALocalIsNotFolded() {
        // The mirror image: the canonical name is taken by a local, so
        // renaming the alias onto it would bind the sampler's uses to the
        // local inside its scope.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                void main() {
                    vec4 shadowtex0 = texture2D(shadow, vec2(0.5));
                    gl_FragColor = shadowtex0;
                }
                """);
        assertTrue(formatted.contains("sampler2D shadow;"), formatted);
        assertTrue(formatted.contains("vec4 shadowtex0 = texture2D(shadow,"), formatted);
    }

    @Test
    void samplerAliasStillFoldsWhenOtherNamesAreUnrelated() {
        // Positive control for the veto: a local with an unrelated name
        // does not block the fold of a sampler uniform declared under the
        // alias.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                void main() {
                    float shade = 0.5;
                    gl_FragColor = texture2D(shadow, vec2(shade));
                }
                """);
        assertTrue(formatted.contains("shadowtex0"), formatted);
        assertFalse(formatted.contains("sampler2D shadow;"), formatted);
    }

    @Test
    void structTypeWhoseNameContainsSamplerIsNotFolded() {
        // The sampler test was a substring match on the type token, so a
        // pack struct type named e.g. samplerSettings qualified as a
        // sampler uniform: uniform samplerSettings shadow; folded the
        // struct instance onto shadowtex0, the breakage the guard exists
        // to prevent. Only the exact GLSL sampler type names qualify.
        String formatted = transformFragment("""
                #version 120
                struct samplerSettings {
                    float strength;
                };
                uniform samplerSettings shadow;
                void main() {
                    gl_FragColor = vec4(shadow.strength);
                }
                """);
        assertTrue(formatted.contains("samplerSettings shadow;"), formatted);
        assertTrue(formatted.contains("shadow.strength"), formatted);
        assertFalse(formatted.contains("shadowtex0"), formatted);
    }

    @Test
    void structInstanceCarryingTheCanonicalNameVetoesTheFold() {
        // The mirror image: a struct instance named shadowtex0 was read
        // as a sampler uniform by the same substring test, so it did not
        // veto the fold and renaming shadow onto shadowtex0 captured it.
        String formatted = transformFragment("""
                #version 120
                struct samplerSettings {
                    float strength;
                };
                uniform samplerSettings shadowtex0;
                uniform sampler2D shadow;
                void main() {
                    gl_FragColor = texture2D(shadow, vec2(shadowtex0.strength));
                }
                """);
        assertTrue(formatted.contains("sampler2D shadow;"), formatted);
        assertTrue(formatted.contains("samplerSettings shadowtex0;"), formatted);
    }

    @Test
    void signedAndUnsignedSamplerSpellingsStillFold() {
        // Positive control for the exact-name set: the i/u sampler
        // spellings are real sampler types and keep folding.
        String formatted = transformFragment("""
                #version 330
                uniform isampler2D gdepth;
                uniform usampler2D gnormal;
                void main() {
                    ivec4 a = texelFetch(gdepth, ivec2(0), 0);
                    uvec4 b = texelFetch(gnormal, ivec2(0), 0);
                    gl_FragColor = vec4(float(a.r) + float(b.r));
                }
                """);
        assertTrue(formatted.contains("isampler2D colortex1;"), formatted);
        assertTrue(formatted.contains("usampler2D colortex2;"), formatted);
        assertFalse(formatted.contains("gdepth;"), formatted);
        assertFalse(formatted.contains("gnormal;"), formatted);
    }
}
