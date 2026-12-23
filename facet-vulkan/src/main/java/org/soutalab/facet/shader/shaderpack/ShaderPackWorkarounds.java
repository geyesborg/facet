package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shader pack workarounds for specific GLSL versions. These are applied before preprocessing.
 */
public class ShaderPackWorkarounds {

    private record Workaround(int maxVersion, Pattern find, String replace) {
        boolean appliesTo(int glslVersion) {
            return glslVersion <= maxVersion;
        }
    }

    private static final List<Workaround> WORKAROUNDS = List.of(
        // Complementary: Catmull-Rom TAA filter causes "creeping black fog" on OGL 2.1.
        // The match is the directive, not a substring: a longer macro name that
        // merely starts with this one (TAA_MOVEMENT_IMPROVEMENT_FILTER_V2) is a
        // different define and stays enabled, an already commented-out line is
        // left alone, and the spaced spellings the preprocessor accepts
        // ("# define", tab separators, leading indentation) are disabled too
        // instead of slipping the workaround.
        new Workaround(120,
            Pattern.compile("(?m)^[ \\t]*#[ \\t]*define[ \\t]+TAA_MOVEMENT_IMPROVEMENT_FILTER(?![A-Za-z0-9_])"),
            "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER // disabled: OGL 2.1 workaround"
        )
    );

    public static String apply(String source) {
        return apply(source, PackCompilerCapabilities.active().maxGlslVersion());
    }

    static String apply(String source, int glslVersion) {
        for (Workaround w : WORKAROUNDS) {
            if (w.appliesTo(glslVersion)) {
                source = w.find.matcher(source).replaceAll(Matcher.quoteReplacement(w.replace));
            }
        }

        return source;
    }
}
