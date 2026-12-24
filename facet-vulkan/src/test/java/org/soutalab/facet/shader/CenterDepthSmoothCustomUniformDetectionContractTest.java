package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Detection contract for {@code centerDepthSmooth} consumption that happens
 * only through a custom uniform definition in shaders.properties
 * (shadow0132 audit section 2.2 item 3): such a pack names the built-in in
 * no GLSL source and no descriptor binding, so
 * {@code FacetPackCompiler.detectCenterDepthSmoothUsage} also scans the
 * custom uniform definitions through
 * {@link CustomUniforms.Builder#referencesIdentifier(String)}. These tests
 * execute that production scan directly.
 */
class CenterDepthSmoothCustomUniformDetectionContractTest {

    @Test
    void directReferenceInUniformDefinitionIsDetected() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "focusDepth", "centerDepthSmooth", true);
        assertTrue(builder.referencesIdentifier("centerDepthSmooth"));
    }

    @Test
    void referenceNestedInExpressionIsDetected() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "focusDepth",
                "mix(0.25, 1.0, centerDepthSmooth * centerDepthSmooth)", true);
        assertTrue(builder.referencesIdentifier("centerDepthSmooth"));
    }

    @Test
    void referenceInNonUniformVariableIsDetected() {
        // A plain variable (not exported as a uniform) still evaluates every
        // frame, and an exported uniform may be defined in terms of it; the
        // defining expression of the variable itself is the reference.
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "rawFocus", "centerDepthSmooth", false);
        builder.addVariable("float", "focusDepth", "rawFocus * 0.5", true);
        assertTrue(builder.referencesIdentifier("centerDepthSmooth"));
    }

    @Test
    void noReferenceIsNotDetected() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "focusDepth", "frameTimeCounter * 0.001", true);
        builder.addVariable("vec3", "tint", "vec3(1.0, 0.5, 0.25)", true);
        assertFalse(builder.referencesIdentifier("centerDepthSmooth"));
    }

    @Test
    void nearMissIdentifierIsNotDetected() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "centerDepthSmoothExtra", "0.75", false);
        builder.addVariable("float", "focusDepth", "centerDepthSmoothExtra", true);
        assertFalse(builder.referencesIdentifier("centerDepthSmooth"));
    }

    @Test
    void emptyBuilderIsNotDetected() {
        assertFalse(new CustomUniforms.Builder().referencesIdentifier("centerDepthSmooth"));
    }
}
