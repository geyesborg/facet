package org.soutalab.facet.shader.uniforms.custom;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The stareval parser is iterative, so a custom uniform nested tens of
 * thousands of levels deep (e.g. that many unary minuses on one
 * {@code shaders.properties} line) parses fine - but resolution, evaluation
 * and {@code listVariables} recurse over the tree, so it used to escape pack
 * compile as {@link StackOverflowError}, an {@code Error} the per-variable
 * drop never sees. The contract: an over-deep declaration is refused at
 * parse time and dropped like every other unresolvable uniform, its
 * siblings still export, and moderately nested expressions are unchanged.
 * Every assertion runs the production {@link CustomUniforms.Builder} path.
 */
class CustomUniformsExpressionDepthContractTest {

    private static List<String> exportedNames(CustomUniforms uniforms) {
        return uniforms.getExportedUniforms().stream().map(CachedUniform::getName).toList();
    }

    @Test
    void overDeepUniformIsDroppedAndSiblingStillExports() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "deep", "-".repeat(50_000) + "1.0", true);
        builder.addVariable("float", "deepCall", "abs(".repeat(50_000) + "1.0" + ")".repeat(50_000), true);
        builder.addVariable("float", "good", "2.0", true);

        CustomUniforms uniforms = builder.build();

        assertEquals(List.of("good"), exportedNames(uniforms));
        uniforms.updateAll();
    }

    @Test
    void moderatelyNestedExpressionStillResolves() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "nested", "-".repeat(32) + "1.0", true);
        builder.addVariable("float", "chain", "1.0" + " + 1.0".repeat(32), true);

        CustomUniforms uniforms = builder.build();

        assertEquals(List.of("nested", "chain"), exportedNames(uniforms));
        assertEquals(List.of(), uniforms.getDroppedVariableNames());
        uniforms.updateAll();
    }
}
