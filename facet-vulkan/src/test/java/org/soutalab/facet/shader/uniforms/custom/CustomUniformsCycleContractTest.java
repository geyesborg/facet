package org.soutalab.facet.shader.uniforms.custom;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A custom variable that never reaches the topological order - a cycle member, a
 * self-reference, a variable broken by an unresolvable dependency, or a dependent
 * of any of those - exports nothing. The contract here: every such variable is
 * named in {@link CustomUniforms#getDroppedVariableNames()} (and in the one
 * warning the constructor logs from that list), while well-formed variables and
 * their dependents keep ordering and exporting exactly as before. Every
 * assertion runs the production {@link CustomUniforms.Builder} path.
 */
class CustomUniformsCycleContractTest {

    private static List<String> exportedNames(CustomUniforms uniforms) {
        return uniforms.getExportedUniforms().stream().map(CachedUniform::getName).toList();
    }

    @Test
    void cycleSelfReferenceAndTheirDependentAreDroppedAndNamed() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "a", "b", false);
        builder.addVariable("float", "b", "a", false);
        builder.addVariable("float", "s", "s", false);
        builder.addVariable("float", "x", "a + 1.0", true);
        builder.addVariable("float", "good", "1.0", true);
        builder.addVariable("float", "goodDep", "good + 1.0", true);

        CustomUniforms uniforms = builder.build();

        assertEquals(List.of("a", "b", "s", "x"), uniforms.getDroppedVariableNames());
        assertEquals(List.of("good", "goodDep"), exportedNames(uniforms));
        uniforms.updateAll();
    }

    @Test
    void brokenDependencyAndItsDependentAreDroppedAndNamed() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // "bad" itself fails to resolve (unknown name) and is warned about there;
        // "dep" resolves against its declared type but can never be ordered.
        builder.addVariable("float", "bad", "noSuchName + 1.0", false);
        builder.addVariable("float", "dep", "bad + 1.0", false);
        builder.addVariable("float", "dep2", "dep + 1.0", true);
        builder.addVariable("float", "good", "2.0", true);

        CustomUniforms uniforms = builder.build();

        assertEquals(List.of("dep", "dep2"), uniforms.getDroppedVariableNames());
        assertEquals(List.of("good"), exportedNames(uniforms));
        uniforms.updateAll();
    }

    @Test
    void wellFormedVariablesDropNothing() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "base", "3.0", false);
        builder.addVariable("float", "derived", "base * 2.0", true);

        CustomUniforms uniforms = builder.build();

        assertEquals(List.of(), uniforms.getDroppedVariableNames());
        assertEquals(List.of("derived"), exportedNames(uniforms));
        uniforms.updateAll();
    }
}
